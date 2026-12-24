package org.caojun.yitang.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import org.caojun.yitang.domain.LatLng

/**
 * 一次性定位封装。
 *
 * 高德定位 SDK 是回调式且必须在主线程创建，这里把「创建 → 单次定位 → 停止 → 销毁」
 * 包成一次调用，UI 侧只关心结果。
 *
 * 调用前必须完成隐私合规（[AMapLocationClient.updatePrivacyShow] /
 * [AMapLocationClient.updatePrivacyAgree]），否则会失败。
 */
class AmapLocationProvider(private val context: Context) {

    data class Fix(
        val location: LatLng,
        val address: String,
        val cityName: String = "",
        val cityCode: String = "",
    )

    /**
     * 单次定位。[onResult] 在主线程回调，失败传 null。
     * 连续调用会各自创建客户端，互不影响。
     */
    fun locateOnce(onResult: (Fix?) -> Unit) {
        val client = try {
            AMapLocationClient(context.applicationContext)
        } catch (e: Exception) {
            onResult(null)
            return
        }

        val finished = booleanArrayOf(false)

        fun finish(result: Fix?) {
            if (finished[0]) return
            finished[0] = true
            runCatching { client.stopLocation() }
            // onDestroy 立刻在回调里调有概率崩，推到下一个主线程消息
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { client.onDestroy() }
            }, 200)
            onResult(result)
        }

        runCatching {
            client.setLocationOption(
                AMapLocationClientOption().apply {
                    locationMode = AMapLocationClientOption.AMapLocationMode.Hight_Accuracy
                    isOnceLocation = true
                    isOnceLocationLatest = true
                    isNeedAddress = true
                    httpTimeOut = 10_000L
                }
            )
            client.setLocationListener { loc ->
                if (loc != null && loc.errorCode == 0) {
                    finish(
                        Fix(
                            location = LatLng(loc.longitude, loc.latitude),
                            address = loc.address.orEmpty(),
                            cityName = loc.city.orEmpty(),
                            cityCode = loc.cityCode.orEmpty(),
                        )
                    )
                } else {
                    finish(null)
                }
            }
            client.startLocation()
        }.onFailure { finish(null) }

        // 兜底超时，避免定位服务不回调时永远转圈
        Handler(Looper.getMainLooper()).postDelayed({ finish(null) }, 12_000)
    }
}
