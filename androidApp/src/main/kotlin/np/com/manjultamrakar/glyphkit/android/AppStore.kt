package np.com.manjultamrakar.glyphkit.android

import android.content.Context
import np.com.manjultamrakar.glyphkit.device.Pairing
import np.com.manjultamrakar.glyphkit.device.PairingStore
import np.com.manjultamrakar.glyphkit.engine.playback.PlaybackSettings
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.Ids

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
