package io.github.wahdanz.loypixel.data

import android.content.Context
import android.content.SharedPreferences
import io.github.wahdanz.loypixel.protocol.PanelState
import io.github.wahdanz.loypixel.protocol.Slots
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File

/** App settings, kept on the phone only (no backup; nothing here is ever sent anywhere). */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("loy_pixel", Context.MODE_PRIVATE)

    enum class Theme { SYSTEM, DARK, LIGHT }

    private val _theme = MutableStateFlow(runCatching { Theme.valueOf(sp.getString("theme", "SYSTEM")!!) }.getOrDefault(Theme.SYSTEM))
    val theme: StateFlow<Theme> = _theme
    fun setTheme(t: Theme) {
        sp.edit().putString("theme", t.name).apply()
        _theme.value = t
    }

    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    var lastAddress: String?
        get() = sp.getString("last_address", null)
        set(v) = sp.edit().putString("last_address", v).apply()

    var lastName: String?
        get() = sp.getString("last_name", null)
        set(v) = sp.edit().putString("last_name", v).apply()

    var autoReconnect: Boolean
        get() = sp.getBoolean("auto_reconnect", true)
        set(v) = sp.edit().putBoolean("auto_reconnect", v).apply()

    /** Minutes in the background before the app disconnects gracefully (safety rule 5). */
    var backgroundDisconnectMin: Int
        get() = sp.getInt("bg_disconnect_min", 2)
        set(v) = sp.edit().putInt("bg_disconnect_min", v).apply()

    /** Opt-in update checks (off by default): the only thing in the app that uses the network. */
    var updateChecks: Boolean
        get() = sp.getBoolean("update_checks", false)
        set(v) = sp.edit().putBoolean("update_checks", v).apply()

    var lastUpdateCheckMs: Long
        get() = sp.getLong("last_update_check_ms", 0L)
        set(v) = sp.edit().putLong("last_update_check_ms", v).apply()

    private val _favorites = MutableStateFlow(sp.getStringSet("favorites", emptySet())!!.toSet())
    val favorites: StateFlow<Set<String>> = _favorites
    fun toggleFavorite(id: String) {
        val next = _favorites.value.let { if (id in it) it - id else it + id }
        sp.edit().putStringSet("favorites", next).apply()
        _favorites.value = next
    }

    /** Slot bookkeeping per panel: survives app restarts so uploads keep ping-ponging correctly. */
    fun panelState(address: String): PanelState {
        val raw = sp.getString("panel_$address", null) ?: return PanelState()
        return runCatching {
            val j = JSONObject(raw)
            PanelState(
                activeSlot = j.optInt("activeSlot", 1).takeIf { it in Slots.LIVE } ?: 1,
                tempAlertActive = j.optBoolean("tempAlertActive"),
                inModalMode = j.optBoolean("inModalMode"),
                powerOn = j.optBoolean("powerOn", true),
            )
        }.getOrDefault(PanelState())
    }

    fun savePanelState(address: String, s: PanelState) {
        val j = JSONObject().put("activeSlot", s.activeSlot).put("tempAlertActive", s.tempAlertActive)
            .put("inModalMode", s.inModalMode).put("powerOn", s.powerOn)
        sp.edit().putString("panel_$address", j.toString()).apply()
    }
}

/** A GIF in the built-in pack (labels from loy_pixel/catalog.py, packed at build time). */
data class GifItem(val file: String, val label: String, val emoji: String, val category: String, val blurb: String)

class Catalog(private val context: Context) {
    val categories: List<Pair<String, String>>
    val gifs: List<GifItem>

    init {
        val j = JSONObject(context.assets.open("catalog.json").bufferedReader().readText())
        val cats = j.getJSONArray("categories")
        categories = (0 until cats.length()).map { cats.getJSONObject(it).let { c -> c.getString("id") to c.getString("label") } }
        val arr = j.getJSONArray("gifs")
        gifs = (0 until arr.length()).map {
            val g = arr.getJSONObject(it)
            val file = g.getString("file")
            GifItem(file, g.optString("label").ifBlank { prettyName(file) }, g.optString("emoji"), g.optString("category", "fun"), g.optString("blurb"))
        }
    }

    fun bytes(file: String): ByteArray = context.assets.open("gifs/$file").use { it.readBytes() }

    companion object {
        /** Same fallback as pretty_name() in catalog.py. */
        fun prettyName(file: String): String =
            file.replace(Regex("\\.gif$", RegexOption.IGNORE_CASE), "").replace(Regex("^\\d+_"), "").replace(Regex("^mode_"), "")
                .replace('_', ' ').replace('-', ' ').trim().split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
                .ifBlank { file }
    }
}

/** Saved items in app-private storage (files/library): GIF bytes + a small JSON label. Never shared. */
class LocalLibrary(context: Context) {
    data class Item(val id: String, val label: String, val kind: String, val file: File)

    private val dir = File(context.filesDir, "library").apply { mkdirs() }
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Item>> = _items

    private fun load(): List<Item> = dir.listFiles { f -> f.name.endsWith(".gif") }.orEmpty().map { f ->
        val id = f.name.removeSuffix(".gif")
        val meta = File(dir, "$id.json").takeIf { it.exists() }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        Item(id, meta?.optString("label") ?: id, meta?.optString("kind") ?: "image", f)
    }.sortedByDescending { it.file.lastModified() }

    fun save(gif: ByteArray, label: String, kind: String, id: String? = null): Item {
        val itemId = id ?: "item_${System.currentTimeMillis()}"
        val f = File(dir, "$itemId.gif")
        f.writeBytes(gif)
        File(dir, "$itemId.json").writeText(JSONObject().put("label", label.take(60)).put("kind", kind).toString())
        _items.value = load()
        return _items.value.first { it.id == itemId }
    }

    fun delete(id: String) {
        File(dir, "$id.gif").delete()
        File(dir, "$id.json").delete()
        _items.value = load()
    }
}
