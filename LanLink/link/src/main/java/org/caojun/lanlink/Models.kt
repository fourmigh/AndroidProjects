package org.caojun.lanlink

import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor

/** 通道层错误原因。 */
enum class LanLinkReason {
    UNREACHABLE,
    CONNECTION_CLOSED,
    TIMEOUT,
    NOT_PAIRED,
    PAIRING_CLOSED,
    AUTH_FAILED,
    BAD_VERSION,
    BAD_REQUEST,
    REJECTED,
    NO_ROUTE,
    HANDLER_ERROR,
    PAYLOAD_TOO_LARGE,
    AUTHENTICATION_FAILED,
    INTERNAL,
}

/** 通道层异常；[code] 与 macOS 版 LanLink 的线协议错误码一致。 */
class LanLinkException(
    val reason: LanLinkReason,
    message: String? = null,
) : Exception(message ?: reason.name) {

    val code: Int
        get() = when (reason) {
            LanLinkReason.NOT_PAIRED -> 1
            LanLinkReason.PAIRING_CLOSED -> 2
            LanLinkReason.AUTH_FAILED -> 3
            LanLinkReason.BAD_VERSION -> 4
            LanLinkReason.BAD_REQUEST -> 5
            LanLinkReason.TIMEOUT -> 6
            LanLinkReason.REJECTED -> 7
            LanLinkReason.NO_ROUTE -> 8
            LanLinkReason.HANDLER_ERROR -> 9
            LanLinkReason.PAYLOAD_TOO_LARGE -> 10
            LanLinkReason.AUTHENTICATION_FAILED -> 11
            else -> 12
        }

    companion object {
        fun fromCode(code: Int, message: String): LanLinkException = when (code) {
            1 -> LanLinkException(LanLinkReason.NOT_PAIRED, message.ifBlank { "对方设备未配对" })
            2 -> LanLinkException(LanLinkReason.PAIRING_CLOSED, message.ifBlank { "对方未开启配对" })
            3 -> LanLinkException(LanLinkReason.AUTH_FAILED, message.ifBlank { "身份校验失败" })
            4 -> LanLinkException(LanLinkReason.BAD_VERSION, message.ifBlank { "协议版本不一致" })
            5 -> LanLinkException(LanLinkReason.BAD_REQUEST, message.ifBlank { "请求格式不正确" })
            6 -> LanLinkException(LanLinkReason.TIMEOUT, message.ifBlank { "连接超时" })
            7 -> LanLinkException(LanLinkReason.REJECTED, message.ifBlank { "配对已被拒绝" })
            8 -> LanLinkException(LanLinkReason.NO_ROUTE, message.ifBlank { "对方没有注册路由" })
            9 -> LanLinkException(LanLinkReason.HANDLER_ERROR, message.ifBlank { "对方处理失败" })
            10 -> LanLinkException(LanLinkReason.PAYLOAD_TOO_LARGE, message)
            11 -> LanLinkException(LanLinkReason.AUTHENTICATION_FAILED, message.ifBlank { "加密校验失败" })
            else -> LanLinkException(LanLinkReason.INTERNAL, message)
        }
    }
}

/** 已配对设备：保存对方的长期公钥，用来双向认证。 */
class TrustedDevice(
    val deviceId: String,
    val deviceName: String,
    val publicKey: ByteArray,
    val pairedAt: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is TrustedDevice && deviceId == other.deviceId &&
            deviceName == other.deviceName && publicKey.contentEquals(other.publicKey) &&
            pairedAt == other.pairedAt

    override fun hashCode(): Int {
        var result = deviceId.hashCode()
        result = 31 * result + deviceName.hashCode()
        result = 31 * result + publicKey.contentHashCode()
        result = 31 * result + pairedAt.hashCode()
        return result
    }
}

/** 局域网里发现或手动添加的对端设备。 */
data class LinkPeer(
    val deviceId: String = "",
    val deviceName: String,
    val host: String,
    val port: Int,
)

/** 服务端收到的业务请求：内容对通道模块是不透明字节。 */
class LinkRequest(
    val peerDeviceId: String,
    val peerDeviceName: String,
    val route: String,
    val payload: ByteArray,
)

/** 一次待确认的配对请求（服务端）。 */
class PendingPairing internal constructor(
    val id: String,
    val deviceId: String,
    val deviceName: String,
    val host: String,
    val sas: String,
    private val onResolved: () -> Unit,
    private val approveAction: () -> Unit,
    private val rejectAction: () -> Unit,
) {
    private val lock = Any()
    private var resolved = false

    fun approve() = resolve(approveAction)
    fun reject() = resolve(rejectAction)

    private fun resolve(action: () -> Unit) {
        synchronized(lock) {
            if (resolved) return
            resolved = true
        }
        action()
        onResolved()
    }
}

/** 客户端发起的配对会话：收到 SAS 后由界面调用 approve / reject / cancel。 */
class PairingSession internal constructor(
    val peerName: String,
    val peerHost: String,
    val peerPort: Int,
    internal val gate: CompletableFuture<GateOutcome>,
) {
    /** 用户确认两端数字一致：允许配对。 */
    fun approve() {
        gate.complete(GateOutcome.LOCAL_APPROVE)
    }

    /** 用户拒绝或取消配对。 */
    fun reject() {
        gate.complete(GateOutcome.LOCAL_REJECT)
    }

    fun cancel() = reject()
}

internal sealed class GateOutcome {
    object LOCAL_APPROVE : GateOutcome()
    object LOCAL_REJECT : GateOutcome()
    object REMOTE_ACCEPT : GateOutcome()
    class RemoteReject(val reason: String) : GateOutcome()
    object TIMEOUT : GateOutcome()
    object CLOSED : GateOutcome()
}

/** 服务端回调（默认在 [Executor] 上回调，WebFilm 传主线程 Executor）。 */
interface ServerListener {
    fun onStarted(port: Int) {}
    fun onStopped(error: String? = null) {}
    fun onPendingPairing(pairing: PendingPairing) {}
    fun onPaired(device: TrustedDevice) {}
    fun onPairingFinished(pairing: PendingPairing) {}
}

/** 持久加密会话的关闭回调（在客户端构造时传入的 Executor 上执行）。 */
interface SessionListener {
    /** 对端关闭或连接异常断开；本端主动 [LanLinkSession.close] 时不会回调。 */
    fun onClosed(error: LanLinkException?)
}

/** 客户端配对回调。 */
interface PairingListener {
    fun onSas(session: PairingSession, sas: String)
    fun onPaired(session: PairingSession, device: TrustedDevice)
    fun onRejected(session: PairingSession, reason: String)
    fun onFailed(session: PairingSession, error: LanLinkException)
}

/** 默认直接在当前线程执行回调；Android 界面层应传主线程 Executor。 */
internal typealias CallbackExecutor = Executor
