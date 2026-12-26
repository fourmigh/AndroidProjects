# shizuku（核心层）

`org.caojun.shizuku`

Shizuku 的状态查询、权限申请和 UserService 绑定。模块的 `AndroidManifest.xml` 已声明
`rikka.shizuku.ShizukuProvider`，宿主无需重复声明。

## 类

| 类 | 说明 |
|---|---|
| `ShizukuState` | 四种状态的枚举：未安装 / 未运行 / 未授权 / 就绪 |
| `ShizukuLauncher` | 状态查询、打开 Shizuku、打开下载页、请求权限 |
| `ShizukuGateway` | 状态/权限抽象接口，便于单测注入假实现 |
| `RikkaShizukuGateway` | 基于 `dev.rikka.shizuku:api` 的实现 |
| `ShizukuUserServiceHost` | 绑定 UserService 的抽象接口 |
| `RikkaShizukuUserServiceHost` | 基于 `Shizuku.bindUserService` 的实现，自动解绑 |

## 状态与入口

宿主 UI 的「未安装 / 未运行 / 未授权」分支直接用 `ShizukuLauncher`：

```kotlin
when (ShizukuLauncher.state(context)) {
    ShizukuState.NOT_INSTALLED -> ShizukuLauncher.openDownloadPage(context)
    ShizukuState.NOT_RUNNING -> ShizukuLauncher.openApp(context)
    ShizukuState.PERMISSION_DENIED -> ShizukuLauncher.requestPermission(context, REQUEST_CODE)
    ShizukuState.READY -> Unit
}
```

`openApp()` 优先 `getLaunchIntentForPackage`，失败退到应用详情页；`shizuku` 模块的 manifest
已经声明了 Shizuku 包和 https 浏览器的 `<queries>`，宿主不用重复声明。

## 状态与权限

```kotlin
val gateway: ShizukuGateway = RikkaShizukuGateway(context)

if (!gateway.isInstalled()) {
    // 未安装 Shizuku
} else if (!gateway.isRunning()) {
    // 已安装但未启动（需要用户打开 Shizuku 并激活）
} else if (!gateway.isPermissionGranted()) {
    gateway.requestPermission(REQUEST_CODE)
}
```

权限结果与 binder 状态监听：

```kotlin
val removePermissionListener = gateway.addPermissionResultListener { code, granted ->
    if (code == REQUEST_CODE && granted) {
        // 已授权
    }
}

val removeDeadListener = gateway.addBinderDeadListener {
    // Shizuku 进程退出
}

val removeReceivedListener = gateway.addBinderReceivedListenerSticky {
    // Shizuku binder 可用（Sticky：注册时若已可用会立即回调）
}
```

`addXxxListener` 都返回“移除监听”的函数，页面销毁时调用。

## 绑定 UserService

```kotlin
val host: ShizukuUserServiceHost = RikkaShizukuUserServiceHost(context)

val result = host.withService(MyUserService::class.java) { binder ->
    val api = IMyService.Stub.asInterface(binder)
    api.doSomething()
}
```

`withService` 是 `suspend` 函数，绑定成功后执行 `block`，离开时自动解绑；失败或超时返回 `null`。

## UserService 实现约定

1. 在宿主 `app` 模块里实现 AIDL 接口：

   ```kotlin
   class MyUserService : IMyService.Stub() {
       override fun doSomething(): Int { ... }
   }
   ```

2. 也可写成一个 `android.app.Service`，在 `onBind` 返回 stub（需要 `Context` 时用这种写法，
   例如读 `Settings.Global`）。
3. Shizuku 通过 `ComponentName(appPackageName, serviceClass.name)` 反射创建实例，
   **类名不能被 R8 重命名**，使用方在 `consumer-rules.pro` / `proguard-rules.pro` 里保留：

   ```proguard
   -keep class com.example.MyUserService { *; }
   -keep class com.example.IMyService$Stub { *; }
   -keep interface com.example.IMyService { *; }
   ```

4. UserService 以 shell（或 root）身份运行，命令/调用的权限边界由实现自己控制。

## 注意

- `RikkaShizukuUserServiceHost` 使用 `daemon(false)`：Shizuku 进程退出后 UserService 一并退出。
- 绑定有几百毫秒开销，批量操作应在一个 session 内复用，不要每个动作绑定一次。
- 本模块不执行任何 shell 命令；需要提权执行时，在宿主的 UserService 里实现。
