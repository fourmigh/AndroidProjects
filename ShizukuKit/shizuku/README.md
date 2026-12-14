# shizuku（核心层）

`org.caojun.shizuku`

自研的 shell 权限桥。**不再依赖 Rikka Shizuku App**，也不再依赖 `dev.rikka.shizuku:*`。
它保留原有类名与接口，宿主无需改动调用点。

## 原理

```
宿主 App (u0_aXXX)
  ├─ RikkaShizukuUserServiceHost
  │     └─ 等待 ShellBridgeHolder 里的 binder
  └─ ShellBridgeProvider  ← IContentProvider.call("sendBinder") ← shell 进程
                                                                │
shell 进程 (UID 2000, app_process)                               │
  ├─ ShellBridgeServer.main                                      │
  ├─ ShellBridgeService (IShellBridge.Stub)                      │
  └─ UserServiceLoader → 反射实例化宿主 APK 里的 UserService ────┘
```

1. 用 adb 以 shell 身份启动 `app_process`，加载宿主 APK 里的 `ShellBridgeServer`。
2. 服务端通过反射调用 `IActivityManager.getContentProviderExternal` 拿到宿主导出的
   `ShellBridgeProvider` 远程代理，再用 `IContentProvider.call("sendBinder")`
   把 `IShellBridge` 的 binder 投递过去。
   （不能直接用 `ContentResolver.call`：它要求调用方是已注册的 app 进程，
   且会校验 opPackageName 与 UID 一致；`app_process` 两者都不满足。）
3. 宿主绑定 UserService 时，服务端用 `Class.forName` 实例化宿主 APK 里的类并返回其 binder。
4. `UserService` 运行在 shell 进程里，因此拥有 UID 2000 的权限。

## 类

| 类 | 说明 |
|---|---|
| `ShizukuState` | 四种状态：未安装 / 未运行 / 未授权 / 就绪（语义保留，阶段 A 不出现“未安装”） |
| `ShizukuLauncher` | 状态查询入口 |
| `ShizukuGateway` | 状态/权限抽象接口，便于单测注入假实现 |
| `RikkaShizukuGateway` | 基于自研 shell 桥的实现（类名保留以兼容宿主） |
| `ShizukuUserServiceHost` | 绑定 UserService 的抽象接口 |
| `RikkaShizukuUserServiceHost` | 基于自研 shell 桥的实现（类名保留以兼容宿主） |
| `ShellBridgeProvider` | 接收 shell 进程推来的 binder；只接受 shell/root |
| `ShellBridgeHolder` | 宿主侧 binder 缓存与死亡监听 |
| `server.ShellBridgeServer` | `app_process` 入口 |
| `server.ShellBridgeService` | 服务端 AIDL 实现，校验调用方 UID |
| `server.UserServiceLoader` | 反射实例化 UserService |

## 阶段 A：手动 adb 启动

### 1. 安装宿主 App

正常安装 debug APK，例如：

```powershell
adb install -r AutoOcrTask\app\build\outputs\apk\debug\app-debug.apk
```

### 2. 推送并执行启动脚本

```powershell
adb push ShizukuKit\scripts\start-shellbridge.sh /data/local/tmp/
adb shell sh /data/local/tmp/start-shellbridge.sh org.caojun.autoocrtask
```

脚本会：

- 用 `pm path` 找到宿主 APK；
- 用 `cmd package list packages -U` 找到宿主 UID；
- 以 `CLASSPATH=<base.apk>` 启动 `org.caojun.shizuku.server.ShellBridgeServer`。

### 3. 查看日志

```powershell
adb shell cat /data/local/tmp/shellbridge.log
```

正常应看到：

```
[ShellBridge] server starting uid=2000 authority=org.caojun.autoocrtask.shizuku
[ShellBridge] push start -> org.caojun.autoocrtask.shizuku
[ShellBridge] got provider: android.content.IContentProvider$Stub$Proxy
[ShellBridge] push call returned reply=true
binder pushed to org.caojun.autoocrtask.shizuku (reply=true)
binder delivered after 1 attempt(s)
```

同时 Logcat 里应有 `ShellBridge: shell bridge binder received`。

### 4. 在 App 里跑一次自动化

打开 AutoOcrTask 的录屏/自动化功能，触发：

```kotlin
ShizukuUiAutomation(context).withSession { session ->
    session.tap(x, y)
}
```

成功即表示整条链路打通。

## 安全边界

- `ShellBridgeProvider` 的 `call()` 校验 `Binder.getCallingUid()` 必须是 shell(2000) 或 root(0)。
- `ShellBridgeService` 校验调用方 UID：启动脚本传入 `hostUid` 时严格比对；
  未传入时以第一次调用的 UID 为准，后续不一致直接 `SecurityException`。
- 服务端只暴露 `bindUserService(className)`，不提供任意命令执行接口；
  具体能做什么仍由宿主自己的 UserService 决定。

## 已知限制（阶段 A）

- 需要电脑执行一次 adb 启动；App 内无线调试启动在阶段 B。
- 服务端进程退出后需要重新执行启动脚本。
- 宿主 APK 更新后，`base.apk` 路径变化，必须重启服务端。
- `ShizukuLauncher.openApp()` / `openDownloadPage()` 阶段 A 直接返回 `false`，
  宿主 UI 的“安装/打开 Shizuku”分支暂时无动作，阶段 C 统一改文案。

## 绑定 UserService

```kotlin
val host: ShizukuUserServiceHost = RikkaShizukuUserServiceHost(context)

val result = host.withService(MyUserService::class.java) { binder ->
    val api = IMyService.Stub.asInterface(binder)
    api.doSomething()
}
```

`UserService` 推荐直接继承 AIDL Stub（不依赖 Context）：

```kotlin
class MyUserService : IMyService.Stub() {
    override fun doSomething(): Int { ... }
}
```

类名不能被 R8 重命名，宿主需保留：

```proguard
-keep class com.example.MyUserService { *; }
-keep class com.example.IMyService$Stub { *; }
-keep interface com.example.IMyService { *; }
```
