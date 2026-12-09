package org.caojun.quicksettings.settings

import android.content.Intent
import android.provider.Settings

/**
 * 内置的常用设置项索引。
 *
 * 全部使用公开的 `Settings.ACTION_*`；系统没实现对应页面时，
 * [SettingsNavigator.openEntry] 会退化为“在系统设置中搜索标题”。
 * “无线调试”没有公开 action，单独用 [SettingsNavigator.openWirelessDebugging] 处理。
 */
object SettingsCatalog {

    private fun action(value: String): () -> Intent = { Intent(value) }

    val entries: List<SettingEntry> = listOf(
        // 网络
        SettingEntry(
            id = "wifi",
            title = "WLAN",
            subtitle = "Wi-Fi 开关、已保存网络",
            group = "网络",
            keywords = "wifi 无线 网络 热点",
            intent = action(Settings.ACTION_WIFI_SETTINGS),
        ),
        SettingEntry(
            id = "mobile_network",
            title = "移动网络",
            subtitle = "数据开关、SIM 卡、漫游",
            group = "网络",
            keywords = "流量 数据 sim 双卡 5g",
            intent = action(Settings.ACTION_WIRELESS_SETTINGS),
        ),
        SettingEntry(
            id = "data_usage",
            title = "流量使用情况",
            subtitle = "各应用数据用量",
            group = "网络",
            keywords = "流量 用量 统计",
            intent = action("android.settings.DATA_USAGE_SETTINGS"),
        ),
        SettingEntry(
            id = "hotspot",
            title = "热点与共享",
            subtitle = "个人热点、USB / 蓝牙共享",
            group = "网络",
            keywords = "热点 共享 蓝牙 tether",
            intent = action("android.settings.TETHER_SETTINGS"),
        ),
        SettingEntry(
            id = "bluetooth",
            title = "蓝牙",
            subtitle = "配对设备、音频编码",
            group = "网络",
            keywords = "蓝牙 耳机 配对",
            intent = action(Settings.ACTION_BLUETOOTH_SETTINGS),
        ),
        SettingEntry(
            id = "nfc",
            title = "NFC",
            subtitle = "NFC 开关、默认支付应用",
            group = "网络",
            keywords = "nfc 支付 刷卡",
            intent = action(Settings.ACTION_NFC_SETTINGS),
        ),
        SettingEntry(
            id = "airplane",
            title = "飞行模式",
            subtitle = "飞行模式相关设置",
            group = "网络",
            keywords = "飞行 离线",
            intent = action(Settings.ACTION_AIRPLANE_MODE_SETTINGS),
        ),
        SettingEntry(
            id = "vpn",
            title = "VPN",
            subtitle = "VPN 连接与配置",
            group = "网络",
            keywords = "vpn 代理",
            intent = action(Settings.ACTION_VPN_SETTINGS),
        ),

        // 显示
        SettingEntry(
            id = "display",
            title = "显示",
            subtitle = "亮度、深色主题、字体大小、刷新率",
            group = "显示",
            keywords = "屏幕 亮度 深色 暗色 夜间 字体 刷新率 息屏",
            intent = action(Settings.ACTION_DISPLAY_SETTINGS),
        ),
        SettingEntry(
            id = "dark_theme",
            title = "深色主题",
            subtitle = "在“显示”里切换深色模式",
            group = "显示",
            keywords = "暗色 夜间 黑色",
            intent = action(Settings.ACTION_DISPLAY_SETTINGS),
        ),
        SettingEntry(
            id = "font_size",
            title = "字体大小与显示大小",
            subtitle = "在“显示”里调整",
            group = "显示",
            keywords = "字号 缩放 dpi",
            intent = action(Settings.ACTION_DISPLAY_SETTINGS),
        ),
        SettingEntry(
            id = "screen_timeout",
            title = "屏幕超时",
            subtitle = "自动锁屏时间",
            group = "显示",
            keywords = "息屏 锁屏 超时",
            intent = action(Settings.ACTION_DISPLAY_SETTINGS),
        ),

        // 声音
        SettingEntry(
            id = "sound",
            title = "声音与振动",
            subtitle = "铃声、媒体音量、触感反馈",
            group = "声音",
            keywords = "音量 铃声 振动 静音",
            intent = action(Settings.ACTION_SOUND_SETTINGS),
        ),
        SettingEntry(
            id = "zen_mode",
            title = "勿扰模式",
            subtitle = "优先打扰、自动规则",
            group = "声音",
            keywords = "勿扰 免打扰 dnd",
            intent = action(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS),
        ),
        SettingEntry(
            id = "notification",
            title = "通知",
            subtitle = "通知历史、气泡、锁屏通知",
            group = "声音",
            keywords = "通知 消息 横幅",
            intent = action("android.settings.NOTIFICATION_SETTINGS"),
        ),
        SettingEntry(
            id = "notification_access",
            title = "通知使用权",
            subtitle = "允许应用读取通知",
            group = "声音",
            keywords = "通知使用权 listener 无障碍",
            intent = action(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
        ),

        // 电池
        SettingEntry(
            id = "battery",
            title = "电池",
            subtitle = "耗电排行、省电模式、电池健康",
            group = "电池",
            keywords = "电量 耗电 省电",
            intent = action(Settings.ACTION_BATTERY_SAVER_SETTINGS),
        ),
        SettingEntry(
            id = "battery_optimization",
            title = "电池优化",
            subtitle = "哪些应用可以不受限制",
            group = "电池",
            keywords = "后台 限制 优化 保活",
            intent = action(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        ),

        // 应用
        SettingEntry(
            id = "apps",
            title = "应用列表",
            subtitle = "查看、禁用、卸载应用",
            group = "应用",
            keywords = "应用 管理 安装 卸载",
            intent = action(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
        ),
        SettingEntry(
            id = "default_apps",
            title = "默认应用",
            subtitle = "默认浏览器、电话、桌面等",
            group = "应用",
            keywords = "默认 打开方式 关联",
            intent = action(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        ),
        SettingEntry(
            id = "usage_access",
            title = "使用情况访问",
            subtitle = "允许应用读取使用记录",
            group = "应用",
            keywords = "使用情况 权限 统计",
            intent = action(Settings.ACTION_USAGE_ACCESS_SETTINGS),
        ),
        SettingEntry(
            id = "overlay",
            title = "悬浮窗权限",
            subtitle = "哪些应用可以显示在其他应用上层",
            group = "应用",
            keywords = "悬浮窗 叠加 权限",
            intent = action(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
        ),
        SettingEntry(
            id = "write_settings",
            title = "修改系统设置",
            subtitle = "允许应用修改系统设置",
            group = "应用",
            keywords = "修改 系统设置 权限",
            intent = action(Settings.ACTION_MANAGE_WRITE_SETTINGS),
        ),

        // 系统
        SettingEntry(
            id = "language",
            title = "语言与输入法",
            subtitle = "系统语言、输入法、文字转语音",
            group = "系统",
            keywords = "语言 中文 输入法 键盘",
            intent = action(Settings.ACTION_LOCALE_SETTINGS),
        ),
        SettingEntry(
            id = "date_time",
            title = "日期与时间",
            subtitle = "自动时间、时区、24 小时制",
            group = "系统",
            keywords = "时间 日期 时区",
            intent = action(Settings.ACTION_DATE_SETTINGS),
        ),
        SettingEntry(
            id = "storage",
            title = "存储",
            subtitle = "内部存储、清理空间",
            group = "系统",
            keywords = "存储 空间 清理 内存",
            intent = action(Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        ),
        SettingEntry(
            id = "security",
            title = "安全",
            subtitle = "锁屏、指纹、密码、加密",
            group = "系统",
            keywords = "安全 锁屏 指纹 密码",
            intent = action(Settings.ACTION_SECURITY_SETTINGS),
        ),
        SettingEntry(
            id = "location",
            title = "位置信息",
            subtitle = "定位开关、权限、最近访问",
            group = "系统",
            keywords = "定位 gps 位置",
            intent = action(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        ),
        SettingEntry(
            id = "accessibility",
            title = "无障碍",
            subtitle = "无障碍服务、放大、字幕",
            group = "系统",
            keywords = "无障碍 辅助 服务",
            intent = action(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        ),
        SettingEntry(
            id = "accounts",
            title = "账户",
            subtitle = "已登录的账户与同步",
            group = "系统",
            keywords = "账户 同步 账号",
            intent = action(Settings.ACTION_SYNC_SETTINGS),
        ),
        SettingEntry(
            id = "privacy",
            title = "隐私与备份",
            subtitle = "权限管理、备份、恢复出厂",
            group = "系统",
            keywords = "隐私 备份 重置",
            intent = action(Settings.ACTION_PRIVACY_SETTINGS),
        ),
        SettingEntry(
            id = "about",
            title = "关于手机",
            subtitle = "型号、版本号、系统更新",
            group = "系统",
            keywords = "关于 版本 更新 型号",
            intent = action(Settings.ACTION_DEVICE_INFO_SETTINGS),
        ),

        // 开发者
        SettingEntry(
            id = "developer",
            title = "开发者选项",
            subtitle = "USB 调试、动画缩放、后台进程限制",
            group = "开发者",
            keywords = "开发者 调试 usb",
            intent = action(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        ),
        SettingEntry(
            id = "usb_debug",
            title = "USB 调试",
            subtitle = "在“开发者选项”里",
            group = "开发者",
            keywords = "usb 调试 adb",
            intent = action(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        ),
        SettingEntry(
            id = "animation_scale",
            title = "动画缩放",
            subtitle = "窗口、过渡、Animator 时长",
            group = "开发者",
            keywords = "动画 缩放 速度",
            intent = action(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        ),
        SettingEntry(
            id = "layout_bounds",
            title = "显示布局边界",
            subtitle = "在“开发者选项”里",
            group = "开发者",
            keywords = "布局 边界 ui",
            intent = action(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        ),
    )

    val groups: List<String> = entries.map { it.group }.distinct()

    fun search(query: String): List<SettingEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return entries
        return entries.filter { entry ->
            entry.title.lowercase().contains(q) ||
                entry.subtitle.lowercase().contains(q) ||
                entry.group.lowercase().contains(q) ||
                entry.keywords.lowercase().contains(q)
        }
    }

    fun inGroup(group: String): List<SettingEntry> = entries.filter { it.group == group }
}
