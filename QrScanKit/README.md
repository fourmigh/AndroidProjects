# QrScanKit

工作区级的轻量二维码扫码库（Android Library），基于内嵌的 ZXing（`com.journeyapps:zxing-android-embedded`），不依赖 Google Play 服务，供 Nudgelane 及其它 Android 工程复用。

## 目录结构

```
QrScanKit/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml
└── qrscan/                         # Android Library（:qrscan）
    ├── build.gradle.kts
    ├── consumer-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml # CAMERA 权限与相机 uses-feature
        │   ├── kotlin/org/caojun/qrscan/QrScan.kt
        │   └── res/                # 默认扫码提示文案（中/英）
        └── test/                   # QrResultNormalizer 单测
```

## 在宿主工程中引用

`settings.gradle.kts`（宿主 version catalog 需提供本模块使用的 `libs` 别名）：

```kotlin
include(":qrscan")
project(":qrscan").projectDir = file("../QrScanKit/qrscan")
```

`app/build.gradle.kts`：

```kotlin
implementation(project(":qrscan"))
```

模块清单会自动合并 `CAMERA` 权限与 `android.hardware.camera`（`required=false`）特性，宿主清单无需重复声明。

## 使用

```kotlin
@Composable
fun Example() {
    val scanner = rememberQrScanLauncher { contents ->
        // 取消或结果为空时为 null；否则为首尾去空白的文本
        if (contents != null) handleScanned(contents)
    }
    Button(onClick = { scanner.launch() }) { Text("Scan") }
}
```

API：

| 名称 | 说明 |
|---|---|
| `rememberQrScanLauncher(prompt: String? = null, onResult: (String?) -> Unit): QrScanLauncher` | Compose 环境中记住扫码启动器；`prompt` 为空时使用模块自带文案（`qrscan_prompt`，中/英） |
| `QrScanLauncher.launch(prompt: String? = null, orientationLocked: Boolean = true)` | 打开扫码页；相机权限由扫码页自行向系统申请 |
| `QrResultNormalizer.normalize(raw: String?): String?` | 去除首尾空白与换行，空白结果归一化为 `null` |

扫码页由 zxing-android-embedded 的 `CaptureActivity` 提供，仅识别二维码（`ScanOptions.QR_CODE`），关闭提示音与扫码图片保存。

## 自测

```bash
cd AndroidProjects/QrScanKit
./gradlew :qrscan:testDebugUnitTest
```

## 依赖与许可

- `com.journeyapps:zxing-android-embedded:4.3.0`（Apache-2.0，内含 ZXing core，Apache-2.0）。
- 本模块自身以 GPL-3.0-or-later 授权，与 Nudgelane 一致。
