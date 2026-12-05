package dev.bidzz.opencode.engine

import android.util.Log
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads and writes the engine's own global config, `…/.config/opencode/opencode.json`.
 *
 * This lives in the app's private storage, so the app needs no permission to write it —
 * which is the whole point. Until now a provider with its own base URL could only be
 * configured by pushing the file with `run-as`, i.e. on a debug build, so a released
 * install had no way off opencode's free tier.
 *
 * Two rules this class exists to honour:
 *
 * - **Merge, never replace.** The file can hold keys the app knows nothing about;
 *   rewriting it from scratch would silently delete them.
 * - **Write atomically.** The engine parses this at startup, so a half-written file is
 *   a broken launch, not a recoverable glitch. Temp file plus rename, so a reader sees
 *   either the old content or the new.
 */
class EngineConfigStore(configHome: File) {

    private val dir = File(configHome, "opencode")
    private val file = File(dir, "opencode.json")

    /** One custom provider as stored in the config file. Never carries the key. */
    data class CustomProvider(val id: String, val name: String, val baseURL: String, val models: List<String>)

    /**
     * A model the user listed: its id, and the name to show for it.
     *
     * [name] ends up in `models[id].name`, which the engine copies onto the model record
     * (`config/plugin/provider.ts`: `if (config.name) model.name = config.name`) and the
     * chat picker reads. Without it the picker falls back to the raw, namespaced id.
     */
    data class ModelSpec(val id: String, val name: String? = null)

    /** Outcome of a write, so the UI can distinguish success from a shadowed file. */
    sealed interface WriteResult {
        data class Saved(val providerID: String) : WriteResult

        /**
         * The entry was written, but the engine will ignore it: config discovery picks
         * the *last* existing candidate, so a sibling `opencode.jsonc` wins over ours.
         */
        data class Shadowed(val providerID: String) : WriteResult
    }

    /** Providers already declared in the config file, in document order. */
    fun customProviders(): List<CustomProvider> {
        val root = readRoot() ?: return emptyList()
        val providers = root.optJSONObject("providers") ?: return emptyList()
        return providers.keys().asSequence().mapNotNull { id ->
            val entry = providers.optJSONObject(id) ?: return@mapNotNull null
            val settings = entry.optJSONObject("settings")
            CustomProvider(
                id = id,
                name = entry.optString("name").ifEmpty { id },
                baseURL = settings?.optString("baseURL").orEmpty(),
                models = entry.optJSONObject("models")?.keys()?.asSequence()?.toList() ?: emptyList(),
            )
        }.toList()
    }

    /**
     * Adds or replaces an OpenAI-compatible provider entry.
     *
     * [id] becomes the provider key the model IDs are namespaced under, so it must be a
     * slug; [apiKey] is written into `settings` because that is where this engine version
     * reads it — `Config.Provider.Info` has no `apiKey` field of its own.
     */
    @Throws(IOException::class)
    fun putOpenAICompatible(
        id: String,
        name: String,
        baseURL: String,
        apiKey: String,
        models: List<ModelSpec>,
    ): WriteResult {
        val root = readRoot() ?: JSONObject()
        val providers = root.optJSONObject("providers") ?: JSONObject().also { root.put("providers", it) }

        val entry = JSONObject()
        entry.put("name", name)
        entry.put("package", PACKAGE)
        entry.put(
            "settings",
            JSONObject().put("baseURL", baseURL.trimEnd('/')).put("apiKey", apiKey),
        )
        val modelMap = JSONObject()
        models.forEach { spec ->
            // A bare `{}` means "inherit whatever the provider knows about this model";
            // `name` is only written when the user gave one, so an unnamed model keeps
            // the engine's own answer instead of being pinned to an empty string.
            val model = JSONObject()
            spec.name?.let { model.put("name", it) }
            modelMap.put(spec.id, model)
        }
        entry.put("models", modelMap)
        providers.put(id, entry)

        write(root)
        Log.i(TAG, "configured custom provider '$id' -> $baseURL (${models.size} models)")
        return if (File(dir, "opencode.jsonc").exists()) WriteResult.Shadowed(id) else WriteResult.Saved(id)
    }

    /**
     * Adds or replaces one entry in `plugins`, preserving every other entry.
     *
     * The engine accepts a bare package name or `{ package, options }`; an entry with
     * options is always written so changing a setting cannot leave a stale bare
     * string behind. Matching on the package name (not the whole object) is what
     * makes saving twice replace instead of duplicate.
     */
    @Throws(IOException::class)
    fun setPlugin(packageName: String, options: JSONObject?) {
        val root = readRoot() ?: JSONObject()
        val plugins = pluginsArray(root)
        val kept = JSONArray()
        for (index in 0 until plugins.length()) {
            val item = plugins.opt(index) ?: continue
            if (!isPlugin(item, packageName)) kept.put(item)
        }
        val entry = JSONObject().put("package", packageName)
        if (options != null && options.length() > 0) entry.put("options", options)
        kept.put(entry)
        root.put("plugins", kept)
        write(root)
    }

    /** Removes one package from `plugins`, leaving other entries untouched. */
    @Throws(IOException::class)
    fun removePlugin(packageName: String) {
        val root = readRoot() ?: return
        if (root.opt("plugins") == null) return
        val plugins = pluginsArray(root)
        val kept = JSONArray()
        for (index in 0 until plugins.length()) {
            val item = plugins.opt(index) ?: continue
            if (!isPlugin(item, packageName)) kept.put(item)
        }
        root.put("plugins", kept)
        write(root)
    }

    private fun pluginsArray(root: JSONObject): JSONArray {
        val current = root.opt("plugins") ?: return JSONArray()
        if (current !is JSONArray) {
            throw IOException("Existing config 'plugins' is not an array")
        }
        return current
    }

    private fun isPlugin(item: Any?, packageName: String): Boolean = when (item) {
        is String -> item == packageName
        is JSONObject -> item.optString("package") == packageName
        else -> false
    }

    /**
     * True when a sibling `opencode.jsonc` exists.
     *
     * Config discovery picks the last candidate, so that file wins over the one this
     * class writes. Callers that must actually take effect (the E2B plugin entry) use
     * this to report the problem instead of claiming the change worked.
     */
    fun isShadowed(): Boolean = File(dir, "opencode.jsonc").exists()

    private fun readRoot(): JSONObject? {
        if (!file.isFile) return null
        val text = file.readText()
        if (text.isBlank()) return JSONObject()
        return try {
            JSONObject(text)
        } catch (e: org.json.JSONException) {
            // A malformed file the app did not write is a real problem, but overwriting
            // it silently would destroy something the user made by hand.
            Log.e(TAG, "config unreadable, refusing to merge into it", e)
            throw IOException("Existing config file is not valid JSON: ${e.message}")
        }
    }

    private fun write(root: JSONObject) {
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Could not create ${dir.absolutePath}")
        val tmp = File(dir, "opencode.json.tmp")
        // The file holds provider API keys, so keep it owner-only before any content lands.
        // ponytail: plaintext at rest in app-private storage; the engine reads `settings.apiKey`
        // from this file, so encrypting needs engine support (env/file substitution) first.
        tmp.createNewFile()
        tmp.setReadable(false, false); tmp.setReadable(true, true)
        tmp.setWritable(false, false); tmp.setWritable(true, true)
        tmp.writeText(root.toString(INDENT) + "\n")
        try {
            // Same directory, so the atomic replace holds; a failure leaves the old file intact
            // instead of truncating it mid-write.
            java.nio.file.Files.move(
                tmp.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: java.io.IOException) {
            tmp.delete()
            throw e
        }
    }

    companion object {
        private const val TAG = "EngineConfig"
        private const val PACKAGE = "@opencode/ai/providers/openai-compatible"
        private const val INDENT = 2

        /** Turns a display name into the provider key models get namespaced under. */
        fun slug(name: String): String {
            val base = name.lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
            return base.ifEmpty { "custom" }
        }

        /**
         * Parses a user-supplied model list: one per line or comma-separated, each item
         * either `id` or `id = Name`.
         *
         * Only the first `=` splits, so a name may contain one. Repeating an id keeps its
         * first position and the last name given for it — and a bare repeat does not erase
         * a name already supplied, because typing the same model twice again is a likelier
         * typo than a deliberate way to un-name it.
         */
        fun parseModels(text: String): List<ModelSpec> {
            val names = LinkedHashMap<String, String?>()
            for (item in text.split(',', '\n')) {
                val piece = item.trim()
                if (piece.isEmpty()) continue
                val id = piece.substringBefore('=', piece).trim()
                if (id.isEmpty()) continue
                val given = piece.substringAfter('=', "").trim()
                names[id] = if (given.isNotEmpty()) given else names[id]
            }
            return names.map { (id, name) -> ModelSpec(id, name) }
        }
    }
}
