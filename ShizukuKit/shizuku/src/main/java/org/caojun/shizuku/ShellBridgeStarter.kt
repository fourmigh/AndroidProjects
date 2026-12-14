package org.caojun.shizuku

import android.content.Context
import android.util.Log
import org.caojun.shizuku.adb.AdbClient
import org.caojun.shizuku.adb.AdbKey
import org.caojun.shizuku.adb.AdbMdns
import org.caojun.shizuku.adb.AdbPairing
import org.caojun.shizuku.adb.AdbPairingRequiredException

/**
 * 在 App 内通过“无线调试”启动 shell 桥。
 *
 * 和 Shizuku 的做法一致：ADB 客户端把宿主的 APK 交给设备上的 shell 执行
 * `app_process`，由 shell 进程启动 [org.caojun.shizuku.server.ShellBridgeServer]，
 * 再把 binder 推回宿主。
 *
 * 所有方法都会阻塞网络，必须在后台线程调用。
 */
internal object ShellBridgeStarter {

    private const val TAG = "ShellBridge"

    private const val CONNECT_SERVICE = "_adb-tls-connect._tcp"
    private const val PAIRING_SERVICE = "_adb-tls-pairing._tcp"

    private const val DISCOVERY_TIMEOUT_MS = 8_000L
    private const val PAIRING_DISCOVERY_TIMEOUT_MS = 15_000L
    private const val PAIRING_WAIT_MS = 180_000L
    private const val BINDER_TIMEOUT_MS = 10_000L

    private const val SERVER_CLASS = "org.caojun.shizuku.server.ShellBridgeServer"
    private const val SERVER_LOG = "/data/local/tmp/shellbridge.log"

    sealed class Result {
        /** 已有 binder，或本次启动成功。 */
        data object Started : Result()

        /** 设备还没和本 App 配对，需要用户输入配对码。 */
        data class NeedsPairing(val message: String) : Result()

        data class Failed(val message: String) : Result()
    }

    /**
     * 配对码来源。实现方负责把输入框显示在系统配对页面之上，
     * 让系统页面保持在前台（离开后配对端口会关闭）。
     */
    interface PairingCodeProvider {
        /** 后台线程调用；返回配对码，null 表示用户取消或超时。 */
        fun requestCode(): String?
    }

    fun isReady(): Boolean = ShellBridgeHolder.current() != null

    /**
     * @param pairCode 为 null 时按“已配对”流程连接；否则先用配对码完成配对再启动。
     * @param progress 进度回调，在调用线程执行，UI 侧需要自行切回主线程。
     */
    fun start(context: Context, pairCode: String?, progress: (String) -> Unit): Result {
        ShellBridgeDebugLog.init(context)
        ShellBridgeDebugLog.log("start(pairCode=${pairCode != null})")
        if (isReady()) return Result.Started

        val key = loadKey(context) ?: return Result.Failed("生成 ADB 密钥失败。")
        val mdns = AdbMdns(context)

        if (pairCode.isNullOrBlank()) {
            progress("正在查找无线调试端口…")
            val endpoint = mdns.await(CONNECT_SERVICE, DISCOVERY_TIMEOUT_MS)
            ShellBridgeDebugLog.log("connect endpoint=$endpoint")
            if (endpoint == null) {
                return Result.Failed(
                    "没有发现无线调试端口。\n请在系统设置的开发者选项里打开“无线调试”，并保持 Wi-Fi 连接。"
                )
            }
            progress("正在连接 ${endpoint.host}:${endpoint.port}…")
            return when (val outcome = connectAndStart(endpoint, context, key, progress)) {
                is ConnectOutcome.Ready -> Result.Started
                is ConnectOutcome.PairingRequired -> Result.NeedsPairing(outcome.message)
                is ConnectOutcome.Failed -> Result.Failed(outcome.message)
            }
        }

        progress("正在查找配对端口…")
        val pairing = mdns.await(PAIRING_SERVICE, PAIRING_DISCOVERY_TIMEOUT_MS, verifyPort = false)
            ?: return Result.Failed(
                "没有发现配对端口。\n请在“无线调试”里点“使用配对码配对设备”，保持那个弹窗不要关闭，然后重试。"
            )

        progress("正在与 ${pairing.host}:${pairing.port} 配对…")
        val failure = runCatching { AdbPairing.pair(pairing.host, pairing.port, pairCode.trim(), key) }
            .exceptionOrNull()
        if (failure != null) {
            Log.w(TAG, "pairing failed", failure)
            return Result.Failed("配对失败：${describe(failure)}")
        }
        progress("配对成功，正在连接…")
        return connectAfterPairing(mdns, context, key, progress)
    }

    /**
     * 完整流程：先尝试已配对连接；需要配对时等待用户打开系统配对页面，
     * 再通过 [provider] 在悬浮窗里输入配对码。
     */
    fun startWithPairing(
        context: Context,
        provider: PairingCodeProvider,
        progress: (String) -> Unit,
    ): Result {
        ShellBridgeDebugLog.init(context)
        ShellBridgeDebugLog.log("startWithPairing enter, ready=${isReady()}")
        if (isReady()) return Result.Started

        val key = loadKey(context) ?: return Result.Failed("生成 ADB 密钥失败。")
        val mdns = AdbMdns(context)

        progress("正在查找无线调试端口…")
        val connect = mdns.await(CONNECT_SERVICE, DISCOVERY_TIMEOUT_MS)
        ShellBridgeDebugLog.log("connect endpoint=$connect")
        if (connect != null) {
            progress("正在连接 ${connect.host}:${connect.port}…")
            when (val outcome = connectAndStart(connect, context, key, progress)) {
                is ConnectOutcome.Ready -> return Result.Started
                is ConnectOutcome.Failed -> return Result.Failed(outcome.message)
                is ConnectOutcome.PairingRequired -> Unit
            }
        }

        progress("请在系统的“无线调试”里点“使用配对码配对设备”…")
        val pairing = mdns.await(PAIRING_SERVICE, PAIRING_WAIT_MS, verifyPort = false)
        ShellBridgeDebugLog.log("pairing endpoint=$pairing")
        if (pairing == null) {
            return Result.Failed(
                "没有发现配对端口。\n请打开“无线调试 → 使用配对码配对设备”，保持弹窗打开后重试。"
            )
        }

        progress("已找到配对端口，请输入配对码…")
        val code = provider.requestCode()
        ShellBridgeDebugLog.log("pairing code provided=${code != null}")
        if (code == null) return Result.Failed("已取消配对。")

        val failure = runCatching { AdbPairing.pair(pairing.host, pairing.port, code.trim(), key) }
            .exceptionOrNull()
        if (failure != null) {
            ShellBridgeDebugLog.log("pairing failed: ${describe(failure)}")
            return Result.Failed("配对失败：${describe(failure)}")
        }
        ShellBridgeDebugLog.log("pairing success")
        progress("配对成功，正在连接…")
        return connectAfterPairing(mdns, context, key, progress)
    }

    private fun loadKey(context: Context): AdbKey? =
        runCatching { AdbKey.loadOrCreate(context) }.onFailure {
            Log.w(TAG, "load adb key failed", it)
        }.getOrNull()

    private fun connectAfterPairing(
        mdns: AdbMdns,
        context: Context,
        key: AdbKey,
        progress: (String) -> Unit,
    ): Result {
        // 刚配对完 adbd 可能还没把公钥写进授权列表，重试几次。
        var lastMessage = "配对后连接失败。"
        repeat(3) { attempt ->
            if (attempt > 0) {
                progress("重试连接（${attempt + 1}/3）…")
                runCatching { Thread.sleep(1_000L) }
            }
            val endpoint = mdns.await(CONNECT_SERVICE, DISCOVERY_TIMEOUT_MS)
            if (endpoint == null) {
                lastMessage = "配对成功，但没有发现无线调试端口。"
                return@repeat
            }
            when (val outcome = connectAndStart(endpoint, context, key, progress)) {
                is ConnectOutcome.Ready -> return Result.Started
                is ConnectOutcome.PairingRequired -> lastMessage = "配对后设备仍要求重新授权，请重新输入配对码。"
                is ConnectOutcome.Failed -> lastMessage = outcome.message
            }
        }
        return Result.Failed(lastMessage)
    }

    private sealed class ConnectOutcome {
        data object Ready : ConnectOutcome()
        data class PairingRequired(val message: String) : ConnectOutcome()
        data class Failed(val message: String) : ConnectOutcome()
    }

    /**
     * 保持打开的 ADB 连接。
     *
     * Android 16 的 adbd 在 shell 命令结束时会把后台子进程一起杀掉（setsid/nohup 也逃不掉），
     * 所以让 `app_process` 作为前台命令运行，并保留这条 shell 连接。
     */
    @Volatile
    private var persistentClient: AdbClient? = null

    private fun connectAndStart(
        endpoint: AdbMdns.Endpoint,
        context: Context,
        key: AdbKey,
        progress: (String) -> Unit,
    ): ConnectOutcome {
        val client = AdbClient(endpoint.host, endpoint.port, key)
        var keepOpen = false
        try {
            val connectFailure = runCatching { client.connect() }.exceptionOrNull()
            if (connectFailure != null) {
                ShellBridgeDebugLog.log("connect ${endpoint.host}:${endpoint.port} failed: ${describe(connectFailure)}")
                return if (connectFailure is AdbPairingRequiredException) {
                    ConnectOutcome.PairingRequired(
                        "这个 App 还没有和手机配对。\n请打开“无线调试 → 使用配对码配对设备”。"
                    )
                } else {
                    ConnectOutcome.Failed("连接无线调试失败：${describe(connectFailure)}")
                }
            }
            ShellBridgeDebugLog.log("connected to ${endpoint.host}:${endpoint.port}")

            progress("正在启动 shell 桥…")
            val command = buildStartCommand(context)
            ShellBridgeDebugLog.log("start command: $command")
            val startFailure = runCatching { client.openShell(command) }.exceptionOrNull()
            if (startFailure != null) {
                ShellBridgeDebugLog.log("start command failed: ${describe(startFailure)}")
                return ConnectOutcome.Failed("执行启动命令失败：${describe(startFailure)}")
            }

            progress("等待 shell 桥就绪…")
            if (waitForBinder(BINDER_TIMEOUT_MS)) {
                ShellBridgeDebugLog.log("binder received")
                persistentClient?.let { runCatching { it.close() } }
                persistentClient = client
                keepOpen = true
                return ConnectOutcome.Ready
            }

            val log = runCatching { client.execute("tail -n 30 $SERVER_LOG") }
                .getOrNull()
                ?.trim()
                .orEmpty()
            ShellBridgeDebugLog.log("binder not received, server log:\n$log")
            return ConnectOutcome.Failed(
                buildString {
                    append("shell 桥没有在 ")
                    append(BINDER_TIMEOUT_MS / 1000)
                    append(" 秒内就绪。")
                    if (log.isNotEmpty()) {
                        append("\n\n服务端日志：\n")
                        append(log)
                    }
                }
            )
        } finally {
            if (!keepOpen) client.close()
        }
    }

    private fun waitForBinder(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isReady()) return true
            runCatching { Thread.sleep(100L) }.onFailure {
                Thread.currentThread().interrupt()
                return isReady()
            }
        }
        return isReady()
    }

    /**
     * 交给 shell 的命令。
     *
     * Android 16 的 adbd 在 shell 命令结束时会把后台子进程一起杀掉（setsid/nohup 也逃不掉），
     * 所以这里让 `app_process` 作为前台命令运行，由 [AdbClient.openShell] 保留 shell 连接。
     */
    private fun buildStartCommand(context: Context): String {
        val info = context.applicationInfo
        val apk = info.sourceDir
        val authority = context.packageName + ".shizuku"
        val uid = info.uid
        val pkg = context.packageName

        return "env CLASSPATH=${quote(apk)} app_process /system/bin $SERVER_CLASS " +
            "${quote(authority)} ${quote(uid.toString())} ${quote(pkg)} >$SERVER_LOG 2>&1"
    }

    /** 单引号包裹，内部单引号按 POSIX 规则转义。 */
    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun describe(error: Throwable): String {
        val message = error.message
        val name = error.javaClass.simpleName
        return if (message.isNullOrBlank()) name else "$name: $message"
    }
}
