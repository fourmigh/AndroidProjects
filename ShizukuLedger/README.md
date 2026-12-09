# ShizukuLedger

纯 Shizuku 的 Android 自动记账实验工程。它和 `ShotOCR` 的区别是：

- 不使用无障碍服务；
- 不使用截图 OCR；
- 不使用本地大模型；
- 直接通过 Shizuku 以 shell 身份执行 `uiautomator dump`，读取支付宝/微信当前页面的节点文本；
- 用规则解析金额、优惠、原价、商户、时间、付款方式，然后拉起确认页。

## 当前功能

- 即时自动记账：支付宝/微信在前台时轮询页面，命中支付成功页或账单详情页后弹出确认；
- 支持的应用可配置：主界面「支持的应用」进入选择页，读取手机应用列表并勾选，默认支付宝/微信；
- 账本记录与分类管理：复用 `ShotOCR` 的 `accounting`、`database`、`classification` 模块；
- 批量识别暂未接入，后续可以复用同一套节点文本和规则解析扩展。

## 前置条件

- 手机已安装 Shizuku，并已启动、授权；
- 授予通知权限；
- 在本 App 内再授权一次 Shizuku（Shizuku 的授权是按 App 区分的）。

## 构建与安装

```powershell
cd F:\Github\AndroidProjects\ShizukuLedger
.\gradlew.bat :app:assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## 共享模块

`settings.gradle.kts` 通过 `projectDir` 引用工作区里已有的模块，不复制账本代码：

- `../ShotOCR/accounting`
- `../ShotOCR/database`
- `../ShotOCR/classification`
- `../ShotOCR/prefs`
- `../ShotOCR/translate-ui`
- `../ShizukuKit/shizuku`
- `../ShizukuKit/shizuku-automation`
- `../OnDeviceTranslate/api`
- `../OnDeviceTranslateHub/api`
- `../AppPicker/app-picker`

新工程自己只包含 `app`（`shizuku-automation` 已并入 `ShizukuKit`）。

## 诊断

自动记账日志写在应用私有目录：

```text
/data/data/org.caojun.shizukuledger/files/auto_diag.log
```

导出：

```powershell
adb exec-out run-as org.caojun.shizukuledger cat files/auto_diag.log > F:\Temp\opencode\shizukuledger_diag.log
```

重点看：

- `stage=auto_start`：服务启动；
- `stage=auto_page`：命中账单页面，后面 `text=` 是节点文本；
- `stage=auto_rule`：规则解析结果；
- `stage=auto_confirm_posted`：已拉起确认页；
- `stage=auto_rule_failed`：页面命中但规则没提取到完整字段。

## 说明

- `ShotOCR` 工程保持原样，本工程不修改它的业务代码；
- 本工程不会上传页面内容，所有解析都在本机完成；
- 支付宝详情页首屏可能没有订单号，规则解析会留空，确认页可手动补。
