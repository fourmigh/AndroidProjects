# ShizukuKit

工作区通用的 shell 提权层，从 `ShotOCR` 里抽出来的独立库工程。
宿主（ShotOCR、AutoOcrTask、ShizukuLedger、QuickSettings 等）通过 `projectDir` 引用这里的模块，
不复制代码、不依赖 ShotOCR 本身。

## 模块

| 模块 | 包名 | 作用 |
|---|---|---|
| `shizuku` | `org.caojun.shizuku` | Shizuku 状态/权限抽象、Rikka 实现、`ShizukuLauncher`、UserService 绑定宿主 |
| `shizuku-automation` | `org.caojun.shizuku.automation` | 以 shell 身份执行固定的 UI 自动化：dump、截图、tap、swipe、返回、前台包名 |
| `shizuku-return` | `org.caojun.shizuku.autoreturn` | `ShizukuReturnHost`：启动 Shizuku 后自动返回、通知兜底、权限请求标志 |
| `waiting-overlay` | `org.caojun.shizuku.waitingoverlay` | 可选：轻量等待悬浮窗，满足 Android 15+ 后台启动 Activity 豁免 |

每个模块的详细用法见各自目录下的 `README.md`。

## 设计边界

- 本库**不提供任意 shell 命令执行接口**。真正以 shell/root 身份运行什么，由宿主的 UserService 决定。
- `shizuku` 只负责“状态查询 + 权限申请 + 绑定 UserService”，不碰业务。
- `shizuku-automation` 只暴露固定动作（dump / screenshot / tap / swipe / back / foreground），
  不接受命令字符串，避免把提权能力放大成通用 shell。
- 本工程没有 `app` 模块，不参与 `/install`，只作为被引用库构建。
- `waiting-overlay` 是可选模块：只有需要 Android 15+ 自动返回的宿主才引用；
  已有自己悬浮窗的宿主（ShotOCR / AutoOcrTask）实现 `WaitingOverlay` 接口即可，不必引它。

## 构建

```powershell
cd F:\Github\AndroidProjects\ShizukuKit
.\gradlew.bat assembleDebug
```

单独验证某个模块：

```powershell
.\gradlew.bat :shizuku:assembleDebug
.\gradlew.bat :shizuku-automation:assembleDebug
.\gradlew.bat :shizuku-return:assembleDebug
```

## 接入方式

宿主 `settings.gradle.kts` 用 `projectDir` 引用：

```kotlin
include(":shizuku")
project(":shizuku").projectDir = file("../ShizukuKit/shizuku")
include(":shizuku-automation")
project(":shizuku-automation").projectDir = file("../ShizukuKit/shizuku-automation")
include(":shizuku-return")
project(":shizuku-return").projectDir = file("../ShizukuKit/shizuku-return")
include(":waiting-overlay")
project(":waiting-overlay").projectDir = file("../ShizukuKit/waiting-overlay")
```

宿主 `app/build.gradle.kts`：

```kotlin
implementation(project(":shizuku"))
implementation(project(":shizuku-automation")) // 按需
implementation(project(":shizuku-return"))     // 按需
```

> 注意：被引用模块的 `build.gradle.kts` 使用**宿主工程**的 version catalog，
> 宿主 `gradle/libs.versions.toml` 必须提供以下 alias：
> `shizuku-api`、`shizuku-provider`、`kotlinx-coroutines-android`、`androidx-core-ktx`、`junit`。
> ShotOCR / AutoOcrTask / ShizukuLedger / QuickSettings / KuaishouCheckIn 已具备。

## 版本

与工作区其他工程对齐：

| 项 | 版本 |
|---|---|
| AGP | 9.4.1 |
| compileSdk | 37 |
| minSdk | 26 |
| Shizuku API | 13.1.5 |

## 使用方

- `ShotOCR`：批量截图、截图监听；自动返回用 `ShizukuReturnHost` + `FloatingButtonController`
- `AutoOcrTask`：录屏取元素、自动任务；自动返回同上
- `ShizukuLedger`：自动记账页监视；自动返回用 `ShizukuReturnHost` + `waiting-overlay`
- `QuickSettings`：一次性授权 `WRITE_SECURE_SETTINGS`，实现无线调试一键开关；
  自动返回用 `ShizukuReturnHost` + `waiting-overlay`

## 许可

本库仅限本工作区自用。
