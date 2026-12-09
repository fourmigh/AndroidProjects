# waiting-overlay（等待悬浮窗）

`org.caojun.shizuku.waitingoverlay`

给 `shizuku-return` 用的轻量等待悬浮窗：用户点「启动 Shizuku」后显示一个 10dp 的小圆点，
满足 Android 15+ 后台启动 Activity 的「可见悬浮窗」豁免；自动返回后隐藏。

## 用法

```kotlin
val overlay = ShizukuWaitingOverlay(context)

val host = ShizukuReturnHost(
    context = app,
    targetActivity = MainActivity::class.java,
    notification = ShizukuReturnDefaults.notification(app),
    waitingOverlay = overlay,
)
```

宿主不需要直接调 `show()/hide()`，`ShizukuReturnHost` 会在 `markLaunched()` 和返回时处理。

## 权限

模块 manifest 已声明：

```xml
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
```

但这是特殊权限，必须由用户在系统设置里手动授予。`ShizukuWaitingOverlay.isReady()` 会检查
`Settings.canDrawOverlays(context)`；没有权限时 `ShizukuReturnHost.launchShizuku()` 会返回
`NEEDS_OVERLAY_PERMISSION`，宿主应先把用户带到授权页，再重新调用。

判断与跳转可以直接用模块提供的辅助方法：

```kotlin
if (!ShizukuWaitingOverlay.isPermissionGranted(context)) {
    startActivity(ShizukuWaitingOverlay.permissionIntent(context))
}
```

用 `rememberLauncherForActivityResult(StartActivityForResult())` 包起来，授权返回后再次调用
`launchShizuku()`，就能实现「点一次 → 授权 → 自动继续启动 Shizuku」。

## 行为

- `show()`：权限已开时绑定 `WaitingOverlayService`，Service 在 `onCreate` 里添加悬浮点。
- `hide()`：解绑并停止 Service。
- 使用 `TYPE_APPLICATION_OVERLAY`，不可触摸、不可聚焦，不影响用户操作。
- 小圆点位置固定在右上角，尺寸随屏幕密度缩放。

## 注意

- 悬浮窗只在「等待 Shizuku 启动」期间存在，不会常驻。
- 没有悬浮窗权限时不会报错，只是自动返回可能被系统拦截，需要依赖通知。
- 如果宿主已经有自己的悬浮窗实现（例如 ShotOCR 的 `FloatingButtonController`），
  实现 `WaitingOverlay` 接口传进去即可，不必引这个模块。
