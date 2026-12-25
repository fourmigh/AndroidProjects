#!/usr/bin/env python3
"""AndroidProjects 的 /ship 仓库检查：按改动路径运行受影响模块的 Gradle 单元测试。

由 opencode-toolkit 的 tools/ship.py 调用（也可单独运行做预览）：
    python3 .ship/check.py <改动文件...>

约定（环境变量）：
    SHIP_DRY_RUN=1        只打印计划运行的 Gradle 命令，不真正执行
    SHIP_FILES_FILE       包含改动文件 JSON 数组的临时文件（优先于命令行参数）

行为：
    - 改到某个模块下的文件：运行该模块的单测（`:模块:test`；Kotlin Multiplatform 用 `:模块:allTests`）
      - 模块没有 src/test 时打印提示并跳过
    - 改到工程级 Gradle 配置（settings/build/libs.versions.toml 等）：运行该工程所有有单测的模块
    - 共享模块（如 ShotOCR/accounting、ShizukuKit/*）被多个工程通过 projectDir 引用时，
      优先在该模块所属工程里运行一次，避免重复
    - Windows 用 gradlew.bat（cmd /c），macOS/Linux 用 bash ./gradlew；JDK 自动查找 Android Studio JBR
"""
from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple

REPO_ROOT = Path(__file__).resolve().parent.parent
DRY_RUN = os.environ.get("SHIP_DRY_RUN") == "1"
IS_WINDOWS = os.name == "nt"

GRADLE_CONFIG_FILES = {
    "settings.gradle.kts", "settings.gradle",
    "build.gradle.kts", "build.gradle",
    "gradle.properties",
}
GRADLE_CONFIG_DIRS = ("gradle/",)


# ---------------------------------------------------------------------------
# 输入
# ---------------------------------------------------------------------------

def load_changed_files() -> List[str]:
    files_file = os.environ.get("SHIP_FILES_FILE")
    if files_file and Path(files_file).is_file():
        data = json.loads(Path(files_file).read_text(encoding="utf-8"))
        return [str(f).replace("\\", "/") for f in data]
    return [a.replace("\\", "/") for a in sys.argv[1:]]


# ---------------------------------------------------------------------------
# 发现工程与模块映射（解析 settings.gradle.kts）
# ---------------------------------------------------------------------------

def discover_projects() -> Dict[str, Path]:
    projects: Dict[str, Path] = {}
    for child in sorted(REPO_ROOT.iterdir()):
        if child.is_dir() and ((child / "gradlew").is_file() or (child / "gradlew.bat").is_file()):
            projects[child.name] = child
    return projects


def parse_settings(project: Path) -> Dict[str, Path]:
    """返回 {模块名(不含冒号): 模块目录(已 resolve)}。支持静态 include、projectDir 覆写和 listOf().forEach 循环。"""
    settings = project / "settings.gradle.kts"
    if not settings.is_file():
        settings = project / "settings.gradle"
    if not settings.is_file():
        return {}

    text = settings.read_text(encoding="utf-8", errors="replace")
    modules: Dict[str, Path] = {}

    # 1) 静态 include(":app")，跳过循环里的 include(":$name")
    for m in re.finditer(r'include\(([^)]*)\)', text):
        for raw in re.findall(r'"(:?[^"]+)"', m.group(1)):
            if "$" in raw:
                continue
            name = raw.lstrip(":")
            if name:
                modules.setdefault(name, (project / name).resolve())

    # 2) listOf("a", "b").forEach { name -> include(":$name"); project(":$name").projectDir = file("../X/$name") }
    for m in re.finditer(r'listOf\((.*?)\)\s*\.forEach\s*\{\s*name\s*->(.*?)\}', text, re.S):
        names = re.findall(r'"([^"]+)"', m.group(1))
        body = m.group(2)
        pm = re.search(r'projectDir\s*=\s*file\("([^"]*\$name[^"]*)"\)', body)
        if pm:
            template = pm.group(1)
            for name in names:
                rel = template.replace("$name", name)
                modules[name] = (project / rel).resolve()

    # 3) 显式 project(":x").projectDir = file("...") 覆写（最后生效）
    for m in re.finditer(r'project\(":?([^"]+)"\)\s*\.projectDir\s*=\s*file\("([^"]+)"\)', text):
        name, rel = m.group(1), m.group(2)
        if "$" in name or "$" in rel:
            continue
        modules[name] = (project / rel).resolve()

    return modules


# ---------------------------------------------------------------------------
# 改动路径 -> 模块 / 测试任务
# ---------------------------------------------------------------------------

def _is_relative_to(path: Path, base: Path) -> bool:
    try:
        path.relative_to(base)
        return True
    except ValueError:
        return False


def has_tests(module_dir: Path) -> bool:
    return (module_dir / "src" / "test").is_dir()


def test_task(module_name: str, module_dir: Path) -> str:
    build_text = ""
    for bf in ("build.gradle.kts", "build.gradle"):
        f = module_dir / bf
        if f.is_file():
            build_text += f.read_text(encoding="utf-8", errors="replace")
    if "multiplatform" in build_text:
        return f":{module_name}:allTests"
    return f":{module_name}:test"


def is_project_gradle_config(rel_to_project: str) -> bool:
    if rel_to_project in GRADLE_CONFIG_FILES:
        return True
    return any(rel_to_project.startswith(prefix) for prefix in GRADLE_CONFIG_DIRS)


def build_plan(changed_files: List[str]) -> Tuple[Dict[str, Set[str]], List[str]]:
    """返回 ({工程名: {Gradle 任务, ...}}, 提示信息列表)。"""
    projects = discover_projects()
    module_table: Dict[str, List[Tuple[str, Path]]] = {}
    for pname, pdir in projects.items():
        module_table[pname] = sorted(parse_settings(pdir).items(), key=lambda kv: len(str(kv[1])), reverse=True)

    plans: Dict[str, Set[str]] = {}
    notes: List[str] = []
    chosen_dirs: Set[Path] = set()   # 同一个模块目录只跑一次
    warned_dirs: Set[Path] = set()

    for rel in changed_files:
        rel_norm = rel.replace("\\", "/")
        if rel_norm.startswith("./"):
            rel_norm = rel_norm[2:]
        abs_path = (REPO_ROOT / rel_norm).resolve()

        # 找出包含该文件的模块（按最长目录前缀）
        candidates: List[Tuple[str, Path, str, Path]] = []
        for pname, pdir in projects.items():
            for mname, mdir in module_table[pname]:
                if _is_relative_to(abs_path, mdir):
                    candidates.append((pname, pdir, mname, mdir))
        if candidates:
            max_len = max(len(str(c[3])) for c in candidates)
            longest = [c for c in candidates if len(str(c[3])) == max_len]
            # 优先模块目录所属的工程（例如 ShotOCR/accounting 优先在 ShotOCR 里跑，而不是引用它的 AutoLedger）
            owning = [c for c in longest if _is_relative_to(c[3], c[1])]
            pname, pdir, mname, mdir = (owning or longest)[0]

            if mdir in chosen_dirs:
                continue
            if not has_tests(mdir):
                if mdir not in warned_dirs:
                    warned_dirs.add(mdir)
                    try:
                        shown = mdir.relative_to(REPO_ROOT).as_posix()
                    except ValueError:
                        shown = str(mdir)
                    notes.append(f"跳过 :{mname}（{shown} 没有 src/test）")
                continue
            chosen_dirs.add(mdir)
            plans.setdefault(pname, set()).add(test_task(mname, mdir))
            continue

        # 不在任何模块目录下：看是否是工程级 Gradle 配置改动
        parts = rel_norm.split("/")
        if len(parts) >= 2 and parts[0] in projects:
            pname = parts[0]
            pdir = projects[pname]
            rel_to_project = "/".join(parts[1:])
            if is_project_gradle_config(rel_to_project):
                added = 0
                for mname, mdir in module_table[pname]:
                    if has_tests(mdir):
                        plans.setdefault(pname, set()).add(test_task(mname, mdir))
                        added += 1
                if added:
                    notes.append(f"工程级 Gradle 配置改动（{rel_norm}）：运行 {pname} 的全部有单测模块")
                else:
                    notes.append(f"工程级 Gradle 配置改动（{rel_norm}）：{pname} 没有可运行的模块单测")

    for pname in plans:
        plans[pname] = set(sorted(plans[pname]))
    return plans, notes


# ---------------------------------------------------------------------------
# JDK 与 Gradle 执行
# ---------------------------------------------------------------------------

def find_java_home() -> Optional[Path]:
    candidates: List[Path] = []
    env_home = os.environ.get("JAVA_HOME")
    if env_home:
        candidates.append(Path(env_home))

    if sys.platform == "darwin":
        candidates.append(Path("/Applications/Android Studio.app/Contents/jbr/Contents/Home"))
    elif IS_WINDOWS:
        for var in ("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA"):
            base = os.environ.get(var)
            if base:
                candidates.append(Path(base) / "Android" / "Android Studio" / "jbr")
                candidates.append(Path(base) / "Programs" / "Android Studio" / "jbr")
    else:
        candidates += [Path("/opt/android-studio/jbr"), Path("/usr/lib/jvm/default-java")]

    java_on_path = shutil.which("java")
    if java_on_path:
        candidates.append(Path(java_on_path).resolve().parent.parent)

    java_exe = "bin/java.exe" if IS_WINDOWS else "bin/java"
    for candidate in candidates:
        if (candidate / java_exe).exists():
            return candidate
    return None


def gradle_command(project_dir: Path, tasks: List[str]) -> List[str]:
    if IS_WINDOWS:
        return ["cmd", "/c", "gradlew.bat", *tasks]
    return ["bash", "./gradlew", *tasks]


def run_project_tests(project_name: str, project_dir: Path, tasks: List[str], java_home: Path) -> int:
    env = os.environ.copy()
    env["JAVA_HOME"] = str(java_home)
    java_bin = str(java_home / "bin")
    env["PATH"] = java_bin + os.pathsep + env.get("PATH", "")

    cmd = gradle_command(project_dir, tasks)
    print(f"[check] 运行 {project_name}: {' '.join(cmd)}", flush=True)
    try:
        proc = subprocess.run(cmd, cwd=str(project_dir), env=env)
        return proc.returncode
    except OSError as exc:
        print(f"[check] 无法执行 Gradle：{exc}", file=sys.stderr)
        return 1


def main() -> int:
    changed = load_changed_files()
    plans, notes = build_plan(changed)

    print(f"[check] 改动文件 {len(changed)} 个")
    for note in notes:
        print(f"[check] {note}")

    if not plans:
        print("[check] 没有需要运行的模块单测，跳过。")
        return 0

    total_tasks = sum(len(tasks) for tasks in plans.values())
    print(f"[check] 受影响模块单测 {total_tasks} 个，涉及 {len(plans)} 个工程：")
    for pname in sorted(plans):
        for task in sorted(plans[pname]):
            print(f"  - {pname}: {task}")

    if DRY_RUN:
        print("[check] dry-run：不实际运行 Gradle。")
        return 0

    java_home = find_java_home()
    if java_home is None:
        print(
            "[check] 找不到可用的 JDK：请设置 JAVA_HOME，或安装 Android Studio（自带 JBR）。",
            file=sys.stderr,
        )
        return 1
    print(f"[check] JAVA_HOME={java_home}")

    failed: List[Tuple[str, int]] = []
    for pname in sorted(plans):
        tasks = sorted(plans[pname])
        code = run_project_tests(pname, discover_projects()[pname], tasks, java_home)
        if code != 0:
            failed.append((pname, code))
            print(f"[check] {pname} 单测失败（exit {code}），停止后续工程。", file=sys.stderr)
            break

    if failed:
        return 1
    print("[check] 全部受影响模块单测通过。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
