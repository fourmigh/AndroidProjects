# AppPicker

工作区级的“应用选择器”模块：读取手机上可启动的应用，提供一个带搜索、多选、保存的 Compose 页面。

## 功能

- 列出用户安装的、有启动入口的应用；
- 显示应用名 + 包名；
- 搜索过滤；
- Checkbox 多选；
- 保存到 SharedPreferences；
- 自带 `AppPickerActivity`，宿主直接 `startActivityForResult` 调用。

## 模块 API

```kotlin
// 读取应用列表
val apps = InstalledAppRepository(context).loadLaunchableApps()

// 保存/读取选中集合
val store = SelectedAppsStore(context, "my_apps")
val selected = store.load(default = setOf("com.tencent.mm"))
store.save(selected)

// 打开选择页
val intent = AppPickerActivity.newIntent(context, selected)
launcher.launch(intent)

// 读取结果
val selected = result.data
    ?.getStringArrayExtra(AppPickerActivity.EXTRA_SELECTED)
    ?.toSet()
```

## 权限

模块 manifest 声明：

```xml
<uses-permission android:name="android.permission.QUERY_ALL_PACKAGES" />
```

Android 11+ 要列全应用需要这个权限；自用 sideload 没问题，上架 Google Play 需说明用途。

## 构建

```powershell
cd F:\Github\AndroidProjects\AppPicker
.\gradlew.bat :app-picker:assembleDebug
```

宿主工程通过 `projectDir` 引用：

```kotlin
include(":app-picker")
project(":app-picker").projectDir = file("../AppPicker/app-picker")
```

## 说明

- 只显示有 Launcher 入口的用户应用；
- 默认选中集合由宿主传入，模块不硬编码任何业务应用；
- 字符串资源在模块内，宿主不需要重复定义。
