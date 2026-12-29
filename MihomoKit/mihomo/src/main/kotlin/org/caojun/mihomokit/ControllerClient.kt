package org.caojun.mihomokit

import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom

/** 生成仅监听 loopback 的随机端口与随机密钥。 */
object ControllerInfoFactory {
    fun ephemeral(): ControllerInfo {
        val port = ServerSocket(0).use { it.localPort }
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val secret = bytes.joinToString("") { "%02x".format(it) }
        return ControllerInfo(port = port, secret = secret)
    }
}

/**
 * mihomo external-controller（loopback HTTP）的极简客户端。
 * 第一阶段用于 rule-provider 热更新；后续失败提示的 logs/connections 也走这里。
 */
class ControllerClient(private val info: ControllerInfo) {

    fun updateRuleProvider(name: String): Result<Unit> =
        request("PUT", "/providers/rules/${encodePath(name)}").map { }

    fun getVersion(): Result<String> =
        request("GET", "/version").map { body ->
            Regex("\"version\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
                ?: error("unexpected /version response")
        }

    private fun request(method: String, path: String): Result<String> {
        var connection: HttpURLConnection? = null
        return runCatching {
            val url = URL("${info.baseUrl}$path")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 3000
                readTimeout = 3000
                useCaches = false
                if (info.secret.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer ${info.secret}")
                }
                if (method == "PUT") {
                    // 发送空请求体，避免部分实现不接受没有 Content-Length 的 PUT
                    doOutput = true
                    outputStream.use { }
                }
            }
            val code = connection!!.responseCode
            val stream = if (code in 200..299) connection!!.inputStream else connection!!.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                error("HTTP $code ${body.take(200)}")
            }
            body
        }.also {
            connection?.disconnect()
        }
    }

    private fun encodePath(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
