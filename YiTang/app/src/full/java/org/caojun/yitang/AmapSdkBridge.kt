package org.caojun.yitang

import android.content.Context
import android.content.pm.PackageManager
import com.amap.api.location.AMapLocationClient
import com.amap.api.maps.MapsInitializer
import com.amap.api.services.core.ServiceSettings

/** full 版本：调用高德 Android SDK 的隐私合规接口。 */
internal fun applyAmapSdkPrivacy(context: Context) {
    // 地图
    MapsInitializer.updatePrivacyShow(context, true, true)
    MapsInitializer.updatePrivacyAgree(context, true)
    // 搜索（POI / 输入提示 / 逆地理）
    ServiceSettings.updatePrivacyShow(context, true, true)
    ServiceSettings.updatePrivacyAgree(context, true)
    // 定位（当前位置作为起点）
    AMapLocationClient.updatePrivacyShow(context, true, true)
    AMapLocationClient.updatePrivacyAgree(context, true)
}

/** full 版本：读取 Android 平台 Key（从 local.properties 注入 manifest meta-data）。 */
internal fun readAmapAndroidKey(context: Context): String = runCatching {
    context.packageManager.getApplicationInfo(
        context.packageName, PackageManager.GET_META_DATA
    ).metaData?.getString("com.amap.api.v2.apikey") ?: ""
}.getOrDefault("")
