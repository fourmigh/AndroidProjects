package org.caojun.quicksettings.shizuku

import android.util.Log

/**
 * 以 shell 身份运行的 Shizuku UserService。
 *
 * 只做一件事：给本应用授予 `WRITE_SECURE_SETTINGS`。
 * 不接收任意命令字符串，包名会先做格式校验。
 */
class ShizukuShellService : IShizukuShell.Stub() {

    override fun grantWriteSecureSettings(packageName: String): Int {
        if (!PACKAGE_NAME.matches(packageName)) {
            Log.w(TAG, "invalid package name: $packageName")
            return EXIT_INVALID
        }
        return runCatching {
            val process = ProcessBuilder(
                "sh", "-c",
                "pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exit = process.waitFor()
            Log.d(TAG, "pm grant exit=$exit output=${output.trim()}")
            exit
        }.onFailure {
            Log.w(TAG, "pm grant failed", it)
        }.getOrDefault(EXIT_ERROR)
    }

    companion object {
        private const val TAG = "ShizukuShellService"
        private const val EXIT_INVALID = -2
        private const val EXIT_ERROR = -1
        private val PACKAGE_NAME = Regex("""[A-Za-z0-9._]+""")
    }
}
