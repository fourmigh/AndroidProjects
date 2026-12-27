package org.caojun.lanlink

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyPair
import java.security.interfaces.ECPublicKey
import java.util.UUID

/** 通道状态的持久化位置（宿主可传 SharedPreferences 或文件）。 */
interface LanLinkStorage {
    fun readState(): String?
    fun writeState(json: String)
}

/** Android 默认用应用私有的 SharedPreferences 保存身份和已配对设备。 */
class PrefsLanLinkStorage(context: Context, prefsName: String = "lanlink") : LanLinkStorage {
    private val prefs = context.applicationContext
        .getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun readState(): String? = prefs.getString(KEY_STATE, null)

    override fun writeState(json: String) {
        prefs.edit().putString(KEY_STATE, json).commit()
    }

    private companion object {
        const val KEY_STATE = "state"
    }
}

/** 文件存储：单元测试或非 Android JVM 环境使用。 */
class FileLanLinkStorage(private val file: File) : LanLinkStorage {
    override fun readState(): String? = runCatching {
        if (file.exists()) file.readText(Charsets.UTF_8) else null
    }.getOrNull()

    override fun writeState(json: String) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json, Charsets.UTF_8)
        }
    }
}

/**
 * 本机设备身份、长期密钥和已配对设备列表。
 * 首次创建时生成长期 ECDH P-256 密钥对；配对只保存对方的长期公钥（公钥固定）。
 */
class LanLinkStore(
    private val storage: LanLinkStorage,
    defaultDeviceName: String,
) {
    private val lock = Any()
    private val deviceId: String
    private var name: String
    private val keyPair: KeyPair
    private val trusted: MutableList<TrustedDevice> = mutableListOf()

    init {
        var loaded = false
        var id = ""
        var loadedName = ""
        var loadedKey: KeyPair? = null
        val loadedTrusted = mutableListOf<TrustedDevice>()
        val raw = storage.readState()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val json = JSONObject(raw)
                val savedId = json.optString("deviceId")
                val savedName = json.optString("deviceName")
                val privateBytes = LinkCrypto.unbase64(json.optString("privateKey"))
                val publicBytes = LinkCrypto.unbase64(json.optString("publicKey"))
                val restored = LinkCrypto.restoreKeyPair(privateBytes, publicBytes)
                val array = json.optJSONArray("trusted") ?: JSONArray()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val pub = LinkCrypto.unbase64(item.optString("publicKey"))
                    loadedTrusted.add(
                        TrustedDevice(
                            deviceId = item.optString("deviceId"),
                            deviceName = item.optString("deviceName"),
                            publicKey = pub,
                            pairedAt = item.optLong("pairedAt", 0L),
                        )
                    )
                }
                id = savedId
                loadedName = savedName
                loadedKey = restored
                loaded = id.isNotBlank()
            }
        }
        if (loaded && loadedKey != null) {
            deviceId = id
            name = loadedName
            keyPair = loadedKey
            trusted.addAll(loadedTrusted)
        } else {
            val generated = LinkCrypto.generateKeyPair()
            deviceId = UUID.randomUUID().toString().lowercase()
            name = defaultDeviceName
            keyPair = generated
            persistLocked()
        }
    }

    val id: String
        get() = deviceId

    var deviceName: String
        get() = synchronized(lock) { name }
        set(value) {
            synchronized(lock) {
                val trimmed = value.trim()
                if (trimmed.isEmpty() || trimmed == name) return
                name = trimmed.take(60)
                persistLocked()
            }
        }

    internal val identity: LinkIdentity
        get() = synchronized(lock) { LinkIdentity(deviceId, name, keyPair) }

    val trustedDevices: List<TrustedDevice>
        get() = synchronized(lock) { trusted.toList() }

    fun trustedDevice(deviceId: String): TrustedDevice? =
        synchronized(lock) { trusted.firstOrNull { it.deviceId == deviceId } }

    /** 只有 deviceId 与长期公钥同时匹配才算已配对。 */
    fun isTrusted(deviceId: String, publicKey: ByteArray): Boolean {
        val device = trustedDevice(deviceId) ?: return false
        return LinkCrypto.constantTimeEquals(device.publicKey, publicKey)
    }

    fun addTrusted(deviceId: String, deviceName: String, publicKey: ByteArray): TrustedDevice =
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val displayName = deviceName.ifBlank { "未知设备" }.take(60)
            val device = TrustedDevice(deviceId, displayName, publicKey, now)
            trusted.removeAll { it.deviceId == deviceId }
            trusted.add(0, device)
            persistLocked()
            device
        }

    fun removeTrusted(deviceId: String) = synchronized(lock) {
        val before = trusted.size
        trusted.removeAll { it.deviceId == deviceId }
        if (trusted.size != before) persistLocked()
    }

    private fun persistLocked() {
        val array = JSONArray()
        trusted.forEach { device ->
            array.put(
                JSONObject().apply {
                    put("deviceId", device.deviceId)
                    put("deviceName", device.deviceName)
                    put("publicKey", LinkCrypto.base64(device.publicKey))
                    put("pairedAt", device.pairedAt)
                }
            )
        }
        val json = JSONObject().apply {
            put("deviceId", deviceId)
            put("deviceName", name)
            put("privateKey", LinkCrypto.base64(keyPair.private.encoded))
            put("publicKey", LinkCrypto.base64(LinkCrypto.publicRaw(keyPair.public as ECPublicKey)))
            put("trusted", array)
        }
        storage.writeState(json.toString())
    }
}
