package org.caojun.yitang.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import org.caojun.yitang.BuildConfig
import org.caojun.yitang.domain.LatLng
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * lite 版一次性定位封装：使用 Android 系统 [LocationManager]，不依赖高德定位 SDK。
 *
 * 系统返回 WGS-84 坐标，先转成高德使用的 GCJ-02，再用高德 Web 服务逆地理编码补全地址与城市码
 * （与 full 版 [Fix] 字段保持一致，调用方无差别）。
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
     * 连续调用会各自请求，互不影响。
     */
    fun locateOnce(onResult: (Fix?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val finished = booleanArrayOf(false)

        fun finish(result: Fix?) {
            if (finished[0]) return
            finished[0] = true
            if (Looper.myLooper() == Looper.getMainLooper()) {
                onResult(result)
            } else {
                main.post { onResult(result) }
            }
        }

        if (!hasLocationPermission()) {
            finish(null)
            return
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (manager == null) {
            finish(null)
            return
        }

        // 先看有没有足够新的最近已知位置，有就直接用，避免等待
        val lastKnown = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        ).mapNotNull { provider ->
            if (!runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)) {
                null
            } else {
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }
        }.maxByOrNull { it.elapsedRealtimeNanos }

        val nowNanos = SystemClock.elapsedRealtimeNanos()
        if (lastKnown != null && nowNanos - lastKnown.elapsedRealtimeNanos <= LAST_KNOWN_MAX_AGE_NANOS) {
            resolveFix(lastKnown, main, ::finish)
            return
        }

        val provider = when {
            runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
                LocationManager.NETWORK_PROVIDER
            runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) ->
                LocationManager.GPS_PROVIDER
            lastKnown != null -> {
                resolveFix(lastKnown, main, ::finish)
                return
            }
            else -> {
                finish(null)
                return
            }
        }

        var activeListener: LocationListener? = null
        val timeoutRunnable = Runnable {
            activeListener?.let { runCatching { manager.removeUpdates(it) } }
            if (lastKnown != null) {
                resolveFix(lastKnown, main, ::finish)
            } else {
                finish(null)
            }
        }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                runCatching { manager.removeUpdates(this) }
                main.removeCallbacks(timeoutRunnable)
                resolveFix(location, main, ::finish)
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

            override fun onProviderEnabled(provider: String) {}

            override fun onProviderDisabled(provider: String) {}
        }
        activeListener = listener

        runCatching {
            @Suppress("DEPRECATION")
            manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            main.postDelayed(timeoutRunnable, LOCATE_TIMEOUT_MS)
        }.onFailure {
            main.removeCallbacks(timeoutRunnable)
            if (lastKnown != null) {
                resolveFix(lastKnown, main, ::finish)
            } else {
                finish(null)
            }
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    /** 系统 WGS-84 → 高德 GCJ-02，并在后台线程调逆地理 Web API 补地址/城市码。 */
    private fun resolveFix(location: Location, main: Handler, finish: (Fix?) -> Unit) {
        val gcj = wgs84ToGcj02(LatLng(location.longitude, location.latitude))
        Thread {
            var address = ""
            var cityName = ""
            var cityCode = ""
            val key = BuildConfig.AMAP_WEB_KEY
            if (key.isNotEmpty()) {
                val body = runCatching {
                    val url = "https://restapi.amap.com/v3/geocode/regeo" +
                        "?location=${gcj.lng},${gcj.lat}" +
                        "&key=${URLEncoder.encode(key, "UTF-8")}" +
                        "&extensions=base"
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 8_000
                    conn.readTimeout = 8_000
                    conn.requestMethod = "GET"
                    try {
                        conn.inputStream.bufferedReader().use { it.readText() }
                    } finally {
                        conn.disconnect()
                    }
                }.getOrNull()
                if (body != null) {
                    runCatching {
                        val json = JSONObject(body)
                        if (json.optString("status") == "1") {
                            val regeocode = json.optJSONObject("regeocode")
                            address = regeocode.stringOrEmpty("formatted_address")
                            val component = regeocode?.optJSONObject("addressComponent")
                            if (component != null) {
                                cityName = component.stringOrEmpty("city")
                                    .ifEmpty { component.stringOrEmpty("province") }
                                cityCode = component.stringOrEmpty("citycode")
                            }
                        }
                    }
                }
            }
            main.post {
                finish(
                    Fix(
                        location = gcj,
                        address = address,
                        cityName = cityName,
                        cityCode = cityCode,
                    )
                )
            }
        }.start()
    }
}

private fun JSONObject?.stringOrEmpty(key: String): String = this?.opt(key) as? String ?: ""

private fun wgs84ToGcj02(point: LatLng): LatLng {
    if (outOfChina(point.lng, point.lat)) return point
    val a = 6378245.0
    val ee = 0.00669342162296594323
    val dLat = transformLat(point.lng - 105.0, point.lat - 35.0)
    val dLng = transformLng(point.lng - 105.0, point.lat - 35.0)
    val radLat = point.lat / 180.0 * PI
    var magic = sin(radLat)
    magic = 1 - ee * magic * magic
    val sqrtMagic = sqrt(magic)
    val mgLat = point.lat + (dLat * 180.0) / ((a * (1 - ee)) / (magic * sqrtMagic) * PI)
    val mgLng = point.lng + (dLng * 180.0) / (a / sqrtMagic * cos(radLat) * PI)
    return LatLng(mgLng, mgLat)
}

private fun outOfChina(lng: Double, lat: Double): Boolean =
    lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271

private fun transformLat(x: Double, y: Double): Double {
    var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
    ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
    ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
    ret += (160.0 * sin(y / 12.0 * PI) + 320 * sin(y * PI / 30.0)) * 2.0 / 3.0
    return ret
}

private fun transformLng(x: Double, y: Double): Double {
    var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
    ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
    ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
    ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
    return ret
}

private const val LAST_KNOWN_MAX_AGE_NANOS = 120_000_000_000L
private const val LOCATE_TIMEOUT_MS = 12_000L
