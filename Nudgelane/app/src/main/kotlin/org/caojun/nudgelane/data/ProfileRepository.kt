package org.caojun.nudgelane.data

import org.caojun.nudgelane.core.outline.OutlineKey
import org.json.JSONObject

/** 只保存一条当前 Outline 配置。 */
class ProfileRepository(private val secureStore: SecureStore) {

    fun load(): OutlineKey? {
        val raw = secureStore.getString(KEY) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val host = json.getString("host")
            val port = json.getInt("port")
            val name = json.optString("name")
            val hasName = if (json.has("has_name")) {
                json.getBoolean("has_name")
            } else {
                name.isNotBlank() && name != "$host:$port"
            }
            OutlineKey(
                host = host,
                port = port,
                method = json.getString("method"),
                password = json.getString("password"),
                name = name,
                hasName = hasName,
            )
        }.getOrNull()
    }

    fun save(key: OutlineKey) {
        val json = JSONObject()
            .put("host", key.host)
            .put("port", key.port)
            .put("method", key.method)
            .put("password", key.password)
            .put("name", key.name)
            .put("has_name", key.hasName)
        secureStore.putString(KEY, json.toString())
    }

    fun clear() {
        secureStore.remove(KEY)
    }

    private companion object {
        const val KEY = "profile_v1"
    }
}
