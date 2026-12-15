package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Built-in seeding: a new built-in reaches existing installs; a removed one stays gone. */
class PluginStoreSeedTest {
    private fun sp(id: String, version: String = "1.0.0", builtin: Boolean = true) =
        PluginGallery.StorePlugin(
            id = id, name = id, version = version, author = "Hive",
            description = "", icon = "x", builtin = builtin,
        )

    private fun installed(p: PluginGallery.StorePlugin, enabled: Boolean = true, settings: Map<String, String> = emptyMap()) =
        PluginStore.InstalledPlugin(plugin = p, enabled = enabled, settings = settings)

    private val monster = sp("hive.monstercat-visualizer")
    private val deep = sp("hive.deep-cuts")

    @Test
    fun freshInstallSeedsEveryBuiltin() {
        val plan = PluginStore.planSeed(null, listOf(monster, deep))
        assertEquals(setOf("hive.monstercat-visualizer", "hive.deep-cuts"), plan.items.map { it.plugin.id }.toSet())
        assertTrue(plan.items.all { it.enabled })
        assertTrue(plan.changed)
        assertEquals(setOf("hive.monstercat-visualizer", "hive.deep-cuts"), plan.seededIds.toSet())
    }

    @Test
    fun existingInstallGetsANewlyShippedBuiltin() {
        // Old saved state: only the visualizer, and no seededIds field yet (pre-Deep Cuts).
        val loaded = PluginStore.SavedState(seededBuiltin = true, seededIds = emptyList(), items = listOf(installed(monster)))
        val plan = PluginStore.planSeed(loaded, listOf(monster, deep))
        assertTrue("the new built-in must be added for existing users", plan.items.any { it.plugin.id == "hive.deep-cuts" && it.enabled })
        assertTrue(plan.items.any { it.plugin.id == "hive.monstercat-visualizer" })
        assertTrue(plan.changed)
        assertTrue(plan.seededIds.contains("hive.deep-cuts"))
    }

    @Test
    fun aRemovedBuiltinIsNotForcedBack() {
        // User already saw both, then uninstalled Deep Cuts.
        val loaded = PluginStore.SavedState(
            seededBuiltin = true,
            seededIds = listOf("hive.monstercat-visualizer", "hive.deep-cuts"),
            items = listOf(installed(monster)),
        )
        val plan = PluginStore.planSeed(loaded, listOf(monster, deep))
        assertNull("a deliberately removed built-in stays removed", plan.items.firstOrNull { it.plugin.id == "hive.deep-cuts" })
        assertFalse(plan.changed)
    }

    @Test
    fun versionBumpUpdatesPluginButKeepsUserEnabledAndSettings() {
        val loaded = PluginStore.SavedState(
            seededBuiltin = true,
            seededIds = listOf("hive.monstercat-visualizer"),
            items = listOf(installed(monster.copy(version = "1.0.0"), enabled = false, settings = mapOf("bars" to "99"))),
        )
        val plan = PluginStore.planSeed(loaded, listOf(sp("hive.monstercat-visualizer", version = "2.0.0")))
        val item = plan.items.single { it.plugin.id == "hive.monstercat-visualizer" }
        assertEquals("2.0.0", item.plugin.version)
        assertFalse("user's disabled state is preserved", item.enabled)
        assertEquals("99", item.settings["bars"])
        assertTrue(plan.changed)
    }

    @Test
    fun steadyStateDoesNotRewrite() {
        val loaded = PluginStore.SavedState(
            seededBuiltin = true,
            seededIds = listOf("hive.monstercat-visualizer", "hive.deep-cuts"),
            items = listOf(installed(monster), installed(deep)),
        )
        val plan = PluginStore.planSeed(loaded, listOf(monster, deep))
        assertFalse("nothing changed, so no needless write", plan.changed)
        assertEquals(2, plan.items.size)
    }
}
