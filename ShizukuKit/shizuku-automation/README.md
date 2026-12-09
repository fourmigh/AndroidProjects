# shizuku-automation（UI 自动化）

`org.caojun.shizuku.automation`

以 shell 身份执行固定的 UI 自动化动作。内部通过 AIDL UserService 在 Shizuku 进程里运行，
**只接受固定方法，不接受任意命令字符串**。

## API

| 方法 | 说明 |
|---|---|
| `withSession { session -> ... }` | 绑定一次 UserService，`session` 内复用所有动作，结束自动解绑 |
| `session.dumpUi()` | `uiautomator dump`，返回 XML 文本；失败返回 `null` |
| `session.screenshot()` | `screencap -p`，返回 `Bitmap`；失败返回 `null` |
| `session.tap(x, y)` | `input tap` |
| `session.swipe(x1, y1, x2, y2, durationMs)` | `input swipe` |
| `session.pressBack()` | `input keyevent 4` |
| `session.foregroundPackage()` | 解析 `dumpsys window`，返回当前焦点窗口包名；取不到返回 `null` |

所有方法都是 `suspend`，内部切到 `Dispatchers.IO`。

## 用法

```kotlin
val automation = ShizukuUiAutomation(context)

val xml = automation.withSession { session ->
    session.dumpUi()
}

automation.withSession { session ->
    val pkg = session.foregroundPackage()
    if (pkg == "com.example.app") {
        session.tap(540, 1200)
    }
    session.pressBack()
}
```

批量流程要在一个 `withSession` 里完成，避免反复绑定。

## AIDL

`IShizukuAutomation.aidl`：

```aidl
int dumpUi(in ParcelFileDescriptor pfd);
int screenshot(in ParcelFileDescriptor pfd);
int tap(int x, int y);
int swipe(int x1, int y1, int x2, int y2, int durationMs);
int pressBack();
String getForegroundPackage();
```

`dumpUi` / `screenshot` 通过 `ParcelFileDescriptor` 直接写入宿主的缓存文件，
不经 Binder 传大块数据。

## 运行细节

- `dumpUi` 的临时文件写在 `/data/local/tmp/shizuku_ui_<nano>.xml`，用完即删。
- 单条命令超时 20 秒，超时会销毁子进程并返回失败。
- `foregroundPackage()` 走 `dumpsys window | grep ...`，只解析 `mCurrentFocus` / `mFocusedApp`。
- 所有动作都依赖 Shizuku 已运行且宿主已获授权。

## 注意

- 不同 ROM 的 `uiautomator dump` 输出结构可能不同，解析逻辑应放在宿主侧，本模块只负责取原始 XML。
- `foregroundPackage()` 是启发式解析，厂商定制 `dumpsys` 输出可能取不到，调用方要能接受 `null`。
- 使用方需要保留 UserService 类：

  ```proguard
  -keep class org.caojun.shizuku.automation.ShizukuAutomationService { *; }
  -keep class org.caojun.shizuku.automation.IShizukuAutomation$Stub { *; }
  -keep interface org.caojun.shizuku.automation.IShizukuAutomation { *; }
  ```

  （模块的 `consumer-rules.pro` 已经包含，开启 R8 的宿主会自动继承。）
