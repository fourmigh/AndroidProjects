# ComposeWidgets

工作区级的 Compose 控件库：**一个控件一个模块**，配色集中维护。
所有 Compose 工程的通用控件都应放在这里复用，不要在业务工程里重复实现。

## 控件清单

| 模块（Gradle 路径） | 主要 API | 能力 | 使用方 |
|---|---|---|---|
| `theme/`（`:widgets-theme`） | `WidgetTheme`、`WidgetColors`、`LocalWidgetColors`、`widgetColorsFromMaterial()` | 控件公共配色；默认从宿主 `MaterialTheme` 推导，也可显式传入 | WebFilm、PlayerKit |
| `segmented/common/`（`:widgets-segmented-common`） | `SegmentedLabel` | 两个分段控件共用的默认选项文本 | 内部使用 |
| `segmented/material3/`（`:widgets-segmented-material3`） | `SegmentedControl<T>` | Material3 分段按钮风格，固定等宽，可选选中图标 | ShotOCR、AutoOcrTask |
| `segmented/widgettheme/`（`:widgets-segmented-widgettheme`） | `SegmentedControl<T>` | 胶囊分段选择器，选中项主色填充、颜色过渡动画，宽度均分 | WebFilm、PlayerKit |
| `bottom-nav/`（`:widgets-bottom-nav`） | `BottomNavBar<T>`、`BottomNavItem<T>`、`BottomNavDefaults.ContentHeight` | 图标 + 文字底部导航；选中胶囊指示器；自动处理系统导航栏 insets；背景可传半透明色；默认高 64dp | WebFilm |
| `multi-progress/`（`:widgets-multi-progress`） | `MultiProgressBar`、`ProgressLayer` | 任意层数叠加的进度条；底层轨道 + N 层进度，颜色由调用方传入 | PlayerKit |

新增控件后请同步更新上表。

## 在宿主工程中复用

只在宿主工程的构建脚本里引用，不需要把整个 `ComposeWidgets` 拉进来。

`settings.gradle.kts`（按需 include，未用到的模块不要加）：

```kotlin
include(":widgets-theme")
project(":widgets-theme").projectDir = file("../ComposeWidgets/theme")
include(":widgets-segmented-common")
project(":widgets-segmented-common").projectDir = file("../ComposeWidgets/segmented/common")
include(":widgets-segmented-material3")
project(":widgets-segmented-material3").projectDir = file("../ComposeWidgets/segmented/material3")
include(":widgets-segmented-widgettheme")
project(":widgets-segmented-widgettheme").projectDir = file("../ComposeWidgets/segmented/widgettheme")
include(":widgets-bottom-nav")
project(":widgets-bottom-nav").projectDir = file("../ComposeWidgets/bottom-nav")
include(":widgets-multi-progress")
project(":widgets-multi-progress").projectDir = file("../ComposeWidgets/multi-progress")
```

模块的 `build.gradle.kts`：

```kotlin
dependencies {
    implementation(project(":widgets-theme"))
    implementation(project(":widgets-segmented-material3"))   // 或 :widgets-segmented-widgettheme
    implementation(project(":widgets-bottom-nav"))
    implementation(project(":widgets-multi-progress"))
}
```

宿主根主题包一层 `WidgetTheme`，所有控件就共用同一套配色：

```kotlin
MaterialTheme(colorScheme = appColors) {
    WidgetTheme {
        content()
    }
}
```

## 配色

`WidgetTheme` 默认从宿主的 `MaterialTheme` 取色：

| `WidgetColors` 字段 | 默认来源 |
|---|---|
| `accent` / `onAccent` | `primary` / `onPrimary` |
| `container` / `onContainer` | `surfaceVariant` / `onSurfaceVariant` |
| `muted` | `outline` |
| `bar` | `surface`（82% 不透明） |
| `barSelected` / `barUnselected` / `barIndicator` | `primary` / `onSurfaceVariant` / `surfaceVariant` |

也可以显式传入自定义 `WidgetColors`。**控件只读 `LocalWidgetColors`，不单独写颜色。**

## SegmentedControl

两个模块提供同名、同签名的 `SegmentedControl<T>`，按宿主风格选择其一：

```kotlin
// Material3 风格（:widgets-segmented-material3）
import org.caojun.widgets.segmented.material3.SegmentedControl

// WidgetTheme 胶囊风格（:widgets-segmented-widgettheme）
import org.caojun.widgets.segmented.widgettheme.SegmentedControl

SegmentedControl(
    options = listOf(PlayerType.WEB, PlayerType.MEDIA3, PlayerType.EXTERNAL),
    selected = selected,
    onSelected = { selected = it },
    label = {
        Text(
            when (it) {
                PlayerType.WEB -> "App 内"
                PlayerType.MEDIA3 -> "Media3"
                PlayerType.EXTERNAL -> "外部播放器"
            }
        )
    },
)
```

- 核心参数一致：`options`、`selected`、`onSelected`、`modifier`、`label`；
- Material3 版额外支持 `showIcon`、`colors`；
- WidgetTheme 版额外支持 `onLongSelected`，外观是胶囊容器 + 选中项主色填充，跟随 `WidgetTheme` 的配色。

## BottomNavBar

```kotlin
BottomNavBar(
    items = listOf(
        BottomNavItem(Home, "首页", painterResource(R.drawable.ic_home)),
        BottomNavItem(Mine, "我的", painterResource(R.drawable.ic_person)),
    ),
    selected = selected,
    onSelected = { selected = it },
    containerColor = surface.copy(alpha = 0.82f),
)
```

- 图标 + 文字，选中项有胶囊指示器；
- 自动处理系统导航栏 insets；
- 背景色可传半透明色；
- 默认高度 `BottomNavDefaults.ContentHeight`（64dp）。

## MultiProgressBar

```kotlin
MultiProgressBar(
    layers = listOf(
        ProgressLayer(downloadFraction, downloadColor),
        ProgressLayer(watchFraction, MaterialTheme.colorScheme.primary),
    ),
    trackColor = MaterialTheme.colorScheme.surfaceVariant,
    height = 3.dp,
)
```

- 底层固定是 `trackColor`，表示总长度；
- `layers` 按顺序叠加，后面的层画在上面；
- 支持任意层数，不只是两种进度；
- 每层 `fraction` 自动限制在 `0f..1f`；
- 颜色全部由调用方传入，控件本身不硬编码。

观看历史里的用法：浅色层是下载进度，实色层是观看进度。

## 新增控件

1. 在 `ComposeWidgets/` 下新建同级目录（目录名即模块名，如 `switch/` ↔ `:widgets-switch`）。
2. 包名统一为 `org.caojun.widgets.<模块名>`。
3. 复制现有模块的 `build.gradle.kts` 作为模板，至少依赖 `:widgets-theme`：

   ```kotlin
   plugins {
       alias(libs.plugins.android.library)
       alias(libs.plugins.kotlin.compose)
   }

   android {
       namespace = "org.caojun.widgets.switch"
       // compileSdk / minSdk / javaVersion 均取自 libs.versions
   }

   dependencies {
       implementation(project(":widgets-theme"))
       implementation(platform(libs.compose.bom))
       // 其余共用依赖参考 segmented 模块
   }
   ```

4. 在 `ComposeWidgets/settings.gradle.kts` 注册模块。
5. 颜色一律取自 `LocalWidgetColors`，尺寸/动画参数通过函数参数暴露，不要在控件里写死业务颜色。
6. 更新本 README 的「控件清单」和对应的用法小节。
7. 通知使用方（当前为 WebFilm、PlayerKit）：在宿主工程 `settings.gradle.kts` 里 include 新模块即可使用。

## 构建

```powershell
cd ComposeWidgets
.\gradlew.bat :widgets-segmented:assembleDebug
```
