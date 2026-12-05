package dev.bidzz.opencode.engine

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The E2B plugin entry in the engine config.
 *
 * The file also holds provider keys the app wrote and whatever the user edited by
 * hand, so the merge rules matter more than the entry itself: saving the plugin must
 * not drop the rest, saving twice must replace rather than duplicate, and turning the
 * feature off must leave other plugins alone.
 */
class E2bPluginConfigTest {

    @JvmField
    @Rule
    val temp: TemporaryFolder = TemporaryFolder()

    private val packageName = "@e2b/opencode"

    private fun configHome(): File = temp.newFolder("config-home")

    private fun configFile(home: File) = File(home, "opencode/opencode.json")

    private fun read(home: File): JSONObject = JSONObject(configFile(home).readText())

    private fun plugins(root: JSONObject): JSONArray = root.getJSONArray("plugins")

    @Test
    fun `saving the plugin keeps providers and other plugins`() {
        val home = configHome()
        val store = EngineConfigStore(home)
        store.putOpenAICompatible("custom", "Custom", "https://api.example", "secret", listOf(EngineConfigStore.ModelSpec("m")))
        store.setPlugin("other-plugin", JSONObject().put("x", 1))

        store.setPlugin(packageName, JSONObject().put("template", "opencode").put("idleMinutes", 15))

        val root = read(home)
        assertTrue(root.has("providers"))
        assertTrue(root.getJSONObject("providers").has("custom"))

        val entries = plugins(root)
        assertEquals(2, entries.length())
        val e2b = (0 until entries.length())
            .map { entries.getJSONObject(it) }
            .single { it.getString("package") == packageName }
        assertEquals("opencode", e2b.getJSONObject("options").getString("template"))
        assertEquals(15, e2b.getJSONObject("options").getInt("idleMinutes"))
    }

    @Test
    fun `saving twice replaces the entry instead of duplicating it`() {
        val home = configHome()
        val store = EngineConfigStore(home)
        store.setPlugin(packageName, JSONObject().put("template", "opencode"))
        store.setPlugin(packageName, JSONObject().put("template", "custom"))

        val entries = plugins(read(home))
        assertEquals(1, entries.length())
        assertEquals("custom", entries.getJSONObject(0).getJSONObject("options").getString("template"))
    }

    @Test
    fun `a bare string entry is replaced by the object form`() {
        val home = configHome()
        val file = configFile(home)
        file.parentFile!!.mkdirs()
        file.writeText("""{"plugins":["$packageName","keep-me"]}""")

        EngineConfigStore(home).setPlugin(packageName, JSONObject().put("template", "opencode"))

        val entries = plugins(read(home))
        assertEquals(2, entries.length())
        assertEquals("keep-me", entries.getString(0))
        assertEquals(packageName, entries.getJSONObject(1).getString("package"))
    }

    @Test
    fun `removing the plugin leaves the others`() {
        val home = configHome()
        val store = EngineConfigStore(home)
        store.setPlugin(packageName, JSONObject())
        store.setPlugin("other-plugin", JSONObject())

        store.removePlugin(packageName)

        val entries = plugins(read(home))
        assertEquals(1, entries.length())
        assertEquals("other-plugin", entries.getJSONObject(0).getString("package"))
    }

    @Test
    fun `a jsonc sibling is reported as shadowing`() {
        val home = configHome()
        val store = EngineConfigStore(home)
        assertFalse(store.isShadowed())
        File(home, "opencode/opencode.jsonc").apply { parentFile!!.mkdirs() }.writeText("{}")
        assertTrue(store.isShadowed())
    }
}
