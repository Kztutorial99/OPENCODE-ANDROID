package dev.bidzz.opencode.e2b

import android.content.Context
import org.json.JSONObject

/** E2B region domains. The API key must belong to the selected region. */
enum class E2bRegion(val domain: String) {
    UnitedStates("e2b.app"),
    Europe("e2b-juliett.dev"),
    AsiaPacific("e2b-tango.dev");

    companion object {
        fun fromDomain(domain: String?): E2bRegion =
            entries.firstOrNull { it.domain == domain } ?: UnitedStates
    }
}

/**
 * E2B shell-mode settings, kept in app-private storage.
 *
 * The API key never enters the engine's config file: it is exported only into the
 * engine process environment, so `opencode.json` (which may be shared in a bug
 * report) never carries it. The engine itself stores the plugin entry there.
 *
 * [environment] returns nothing while the feature is off, which is what makes a
 * disabled integration leave no key behind in a running engine.
 */
class E2bSettings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_API_KEY, value.trim()).apply()
        }

    var region: E2bRegion
        get() = E2bRegion.fromDomain(prefs.getString(KEY_REGION, null))
        set(value) {
            prefs.edit().putString(KEY_REGION, value.domain).apply()
        }

    var template: String
        get() = prefs.getString(KEY_TEMPLATE, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_TEMPLATE
        set(value) {
            prefs.edit().putString(KEY_TEMPLATE, value.trim().ifEmpty { DEFAULT_TEMPLATE }).apply()
        }

    val hasKey: Boolean get() = apiKey.isNotBlank()

    /** Environment variables for the engine; empty unless E2B is enabled and configured. */
    fun environment(): Map<String, String> {
        if (!enabled || !hasKey) return emptyMap()
        return mapOf(
            "E2B_API_KEY" to apiKey,
            "E2B_DOMAIN" to region.domain,
        )
    }

    /** Options for `plugins[].options` in the engine config. */
    fun pluginOptions(): JSONObject = JSONObject().apply {
        put("domain", region.domain)
        put("template", template)
        put("idleMinutes", IDLE_MINUTES)
        put("boxHours", BOX_HOURS)
        put("git", "auto")
    }

    companion object {
        const val PACKAGE = "@e2b/opencode"
        const val DEFAULT_TEMPLATE = "opencode"
        private const val IDLE_MINUTES = 15
        private const val BOX_HOURS = 1

        private const val PREFS = "e2b_settings"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_REGION = "region"
        private const val KEY_TEMPLATE = "template"
    }
}
