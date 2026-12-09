# shizuku-return（启动 Shizuku 后自动返回）

`org.caojun.shizuku.autoreturn`

解决“App 里点『去启动 Shizuku』，用户激活后要手动切回来”的问题：
监听 Shizuku binder 恢复，在那一刻把宿主带回前台。

## 推荐用法：ShizukuReturnHost

宿主只需要提供目标 Activity、通知配置和可选的等待悬浮窗：

```kotlin
object ShizukuReturn {

    private var host: ShizukuReturnHost? = null

    fun init(context: Context) {
        if (host != null) return
        val app = context.applicationContext
        host = ShizukuReturnHost(
            context = app,
            targetActivity = MainActivity::class.java,
            notification = ShizukuReturnDefaults.notification(app),
            waitingOverlay = ShizukuWaitingOverlay(app), // 可选
        ).also { it.init() }
    }

    fun launchShizuku(): ShizukuLaunchResult =
        host?.launchShizuku() ?: ShizukuLaunchResult.FAILED
    fun onAppResumed() { host?.onAppResumed() }
    fun consumePermissionRequest(): Boolean =
        host?.consumePermissionRequest() ?: false
}
```

Activity 里：

```kotlin
override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    ShizukuReturn.init(this)
}

override fun onResume() {
    super.onResume()
    ShizukuReturn.onAppResumed()
    if (ShizukuReturn.consumePermissionRequest()) {
        // 自动返回后请求 Shizuku 权限
    }
}
```

按钮点击：

```kotlin
when (ShizukuReturn.launchShizuku()) {
    ShizukuLaunchResult.NEEDS_OVERLAY_PERMISSION ->
        overlayLauncher.launch(ShizukuWaitingOverlay.permissionIntent(context))
    ShizukuLaunchResult.LAUNCHED, ShizukuLaunchResult.FAILED -> Unit
}
```

> 悬浮窗权限是启动 Shizuku 的前置条件。`launchShizuku()` 在缺少权限时不会启动 Shizuku，
> 而是返回 `NEEDS_OVERLAY_PERMISSION`，宿主先跳授权页；授权回调里再调用一次即可自动继续。

`ShizukuReturnHost` 负责：

- 注册 `ActivityLifecycleCallbacks` 跟踪目标 Activity 是否在前台；
- `launchShizuku()` 内部完成 `markLaunched` → 打开 Shizuku → 失败取消 + 下载页；
- 已运行时直接打开应用，不进入等待（避免等不到 binder 事件）；
- binder 恢复后拉起宿主，失败时发通知兜底；
- `consumePermissionRequest()` 供宿主在返回后自动请求权限。

## 前台判断

`ShizukuReturnHost.init()` 会给 `Application` 注册
`ActivityLifecycleCallbacks`，只比较 `targetActivity`：

```kotlin
onActivityResumed(activity) { if (targetActivity.isInstance(activity)) foreground = true }
onActivityPaused(activity)  { if (targetActivity.isInstance(activity)) foreground = false }
```

宿主不需要再维护 `isResumed`。多个宿主各注册自己的回调，互不冲突；
同一个 App 内多个 host 实例也各自独立。

## WaitingOverlay

```kotlin
interface WaitingOverlay {
    /** 是否已具备悬浮窗权限；没有权限时宿主应先引导授权。 */
    fun isReady(): Boolean

    fun show(): Boolean
    fun hide()
}
```

- 传 `null`：不显示悬浮窗，自动返回依赖通知兜底；
- 传 `ShizukuWaitingOverlay`（`waiting-overlay` 模块）：需要 `SYSTEM_ALERT_WINDOW` 权限；
- 已有自己的悬浮窗（如 ShotOCR 的 `FloatingButtonController`）时，实现这个接口传进来即可。

`ShizukuReturnHost.launchShizuku()` 会先检查 `isReady()`。没有权限时返回
`NEEDS_OVERLAY_PERMISSION`，不会启动 Shizuku，避免出现“跳过去激活了但回不来”的情况。

## 底层实现：ShizukuReturnHandler

`ShizukuReturnHost` 是对 `ShizukuReturnHandler` 的封装。需要更细粒度控制时可以直接用：

```kotlin
val handler = ShizukuReturnHandler(
    context = app,
    gateway = RikkaShizukuGateway(app),
    config = ShizukuReturnConfig(
        targetIntent = Intent(app, MainActivity::class.java),
        isTargetForeground = { ... },
        showWaitingOverlay = { ... },
        hideWaitingOverlay = { ... },
        notification = ...,
        onReturned = { ... },
    ),
)
handler.markLaunched()
```

## 权限与限制

- 兜底通知需要 `POST_NOTIFICATIONS`（Android 13+ 运行时权限）。
- Android 10+ 后台启动 Activity 受限；`SYSTEM_ALERT_WINDOW` + 可见悬浮窗是官方豁免路径。
  拿不到悬浮窗权限时，退回通知兜底。
- `allowFullScreenIntent` 需要 `USE_FULL_SCREEN_INTENT`（Android 14+ 还要用户在设置里允许），
  不可用时自动降级为普通高优先级通知。
- `markLaunched` / `launchShizuku` / `onAppResumed` 应在主线程调用。

## 测试

`PendingLaunchTrackerTest` 覆盖“未标记 / 超时 / 正常消费”三种情况，不依赖 Android 运行环境。
