package com.local.hive.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Local persistence for installed Hive Mobile plugins and their per-plugin settings.
 * Seeds the bundled built-in plugins (the Monstercat Visualizer, the Deep Cuts game) from core
 * assets so they work out of the box and can be configured or toggled like any plugin.
 *
 * Seeding is tracked per plugin id in [SavedState.seededIds]: a built-in is installed once, the
 * first time Hive ships it. That way a NEW built-in added in an update reaches existing installs,
 * while one the user deliberately removed is not forced back on every launch.
 */
class PluginStore(private val context: Context) {
    @Serializable
    data class InstalledPlugin(
        val plugin: PluginGallery.StorePlugin,
        val enabled: Boolean = true,
        val settings: Map<String, String> = emptyMap(),
    )

    @Serializable
    internal data class SavedState(
        val seededBuiltin: Boolean = false,
        val seededIds: List<String> = emptyList(),
        val items: List<InstalledPlugin> = emptyList(),
    )

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val file = File(context.filesDir, "hive-plugins.json")
    private val _installed = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    val installed: StateFlow<List<InstalledPlugin>> = _installed.asStateFlow()
    private var seededIds: List<String> = emptyList()

    init {
        loadOrSeed()
    }

    private fun loadOrSeed() {
        val loaded = runCatching { json.decodeFromString(SavedState.serializer(), file.readText()) }.getOrNull()
        val bundled = runCatching {
            ThemeGallery.loadBlocked(context)
            PluginGallery.parse(context.assets.open("plugin-store.json").bufferedReader().readText(), verified = true)
        }.getOrDefault(emptyList())

        val plan = planSeed(loaded, bundled.filter { it.builtin })
        seededIds = plan.seededIds
        _installed.value = plan.items
        if (plan.changed) persist(SavedState(seededBuiltin = true, seededIds = seededIds, items = plan.items))
    }

    private fun persist(state: SavedState) {
        runCatching { file.writeTextAtomic(json.encodeToString(SavedState.serializer(), state)) }
    }

    private fun commit(next: List<InstalledPlugin>) {
        _installed.value = next
        persist(SavedState(seededBuiltin = true, seededIds = seededIds, items = next))
    }

    fun isEnabled(id: String): Boolean = _installed.value.any { it.plugin.id == id && it.enabled }

    fun find(id: String): InstalledPlugin? = _installed.value.firstOrNull { it.plugin.id == id }

    fun install(plugin: PluginGallery.StorePlugin) {
        val current = _installed.value.toMutableList()
        val idx = current.indexOfFirst { it.plugin.id == plugin.id }
        if (idx >= 0) {
            val prev = current[idx]
            current[idx] = prev.copy(plugin = plugin, enabled = true, settings = defaultSettings(plugin) + prev.settings)
        } else {
            current += InstalledPlugin(plugin = plugin, enabled = true, settings = defaultSettings(plugin))
        }
        // A built-in installed by hand still counts as seeded, so it is not force-re-added later.
        if (plugin.builtin && plugin.id !in seededIds) seededIds = seededIds + plugin.id
        commit(current)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val next = _installed.value.map { if (it.plugin.id == id) it.copy(enabled = enabled) else it }
        commit(next)
    }

    fun remove(id: String) {
        val next = _installed.value.filterNot { it.plugin.id == id }
        commit(next)
    }

    fun updateSettings(id: String, patch: Map<String, String>) {
        val next = _installed.value.map { item ->
            if (item.plugin.id == id) item.copy(settings = item.settings + patch) else item
        }
        commit(next)
    }

    fun boolSetting(id: String, key: String, fallback: Boolean): Boolean =
        find(id)?.settings?.get(key)?.toBooleanStrictOrNull() ?: fallback

    fun floatSetting(id: String, key: String, fallback: Float): Float =
        find(id)?.settings?.get(key)?.toFloatOrNull() ?: fallback

    fun intSetting(id: String, key: String, fallback: Int): Int =
        find(id)?.settings?.get(key)?.toDoubleOrNull()?.toInt() ?: fallback

    companion object {
        fun defaultSettings(p: PluginGallery.StorePlugin): Map<String, String> = buildMap {
            for (s in p.settings) {
                when (s.type) {
                    "boolean" -> put(s.id, (s.defaultBool ?: false).toString())
                    "number" -> put(s.id, (s.defaultNum ?: 0.0).toString())
                    else -> put(s.id, s.defaultStr.orEmpty())
                }
            }
        }

        internal data class SeedPlan(
            val items: List<InstalledPlugin>,
            val seededIds: List<String>,
            val changed: Boolean,
        )

        /**
         * Merge the bundled built-ins into the saved state. Pure, so it is unit-testable without Android.
         * A built-in is seeded (installed enabled) exactly once — the first launch its id is seen — and
         * its id is remembered. Already-seeded built-ins are only version-bumped if still installed, so a
         * removed one stays removed. Old saved states (pre-[seededIds]) migrate: their installed built-ins
         * are treated as already seeded, so a new one still gets added but existing ones aren't disturbed.
         */
        internal fun planSeed(loaded: SavedState?, bundledBuiltins: List<PluginGallery.StorePlugin>): SeedPlan {
            val existing = loaded?.items.orEmpty()
            val byId = LinkedHashMap<String, InstalledPlugin>()
            for (it in existing) byId[it.plugin.id] = it

            val seeded: LinkedHashSet<String> = when {
                loaded == null -> linkedSetOf()
                loaded.seededIds.isNotEmpty() -> LinkedHashSet(loaded.seededIds)
                loaded.seededBuiltin -> existing.filter { it.plugin.builtin }.mapTo(LinkedHashSet()) { it.plugin.id }
                else -> linkedSetOf()
            }
            // Persist whenever we had no record yet or are migrating an old state to the id set.
            var changed = loaded == null || (loaded.seededIds.isEmpty() && loaded.seededBuiltin)

            for (p in bundledBuiltins) {
                if (p.id !in seeded) {
                    if (p.id !in byId) byId[p.id] = InstalledPlugin(plugin = p, enabled = true, settings = defaultSettings(p))
                    seeded.add(p.id)
                    changed = true
                } else {
                    val cur = byId[p.id]
                    if (cur != null && cur.plugin.version != p.version) {
                        byId[p.id] = cur.copy(plugin = p)
                        changed = true
                    }
                }
            }
            return SeedPlan(byId.values.toList(), seeded.toList(), changed)
        }
    }
}
