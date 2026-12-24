package com.glyphkit.android

import android.content.Context
import com.glyphkit.device.Pairing
import com.glyphkit.device.PairingStore
import com.glyphkit.engine.playback.PlaybackSettings
import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.api.Ids

/** Kept in the app's private storage and, as backups are off, only there. */
class AppStore(context: Context) : PairingStore {
    private val preferences = context.getSharedPreferences("glyphkit", Context.MODE_PRIVATE)

    override val deviceId: String = preferences.getString("deviceId", null) ?: Ids.shortId().also { preferences.edit().putString("deviceId", it).apply() }

    override var pairing: Pairing?
        get() = read("pairing")
        set(value) = write("pairing", value?.let { GlyphJson.encodeToString(it) })

    var settings: PlaybackSettings
        get() = read("settings") ?: PlaybackSettings()
        set(value) = write("settings", GlyphJson.encodeToString(value))

    private inline fun <reified T> read(key: String): T? = preferences.getString(key, null)?.let { runCatching { GlyphJson.decodeFromString<T>(it) }.getOrNull() }
    private fun write(key: String, value: String?) = preferences.edit().putString(key, value).apply()
}
