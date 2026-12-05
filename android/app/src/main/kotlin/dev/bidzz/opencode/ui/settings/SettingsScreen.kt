package dev.bidzz.opencode.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bidzz.opencode.AppLanguage
import dev.bidzz.opencode.OpenCodeApplication
import dev.bidzz.opencode.R
import dev.bidzz.opencode.core.design.OpenCodeTheme
import dev.bidzz.opencode.core.design.OpenCodeTypography
import dev.bidzz.opencode.core.engine.EngineState
import dev.bidzz.opencode.e2b.E2bRegion
import dev.bidzz.opencode.ui.CardGroup
import dev.bidzz.opencode.ui.Glyph
import dev.bidzz.opencode.ui.GlyphIcon
import dev.bidzz.opencode.ui.IconBadge
import dev.bidzz.opencode.ui.Intro
import dev.bidzz.opencode.ui.chat.Mascot
import dev.bidzz.opencode.ui.LocalizedAlertDialog
import dev.bidzz.opencode.ui.RowDivider
import dev.bidzz.opencode.ui.ScreenScaffold
import kotlinx.coroutines.launch

/**
 * Settings.
 *
 * Deliberately sparse: only what exists and works. Empty rows for future features
 * would be placeholder content presented as real, which `plan.md` §12 forbids.
 *
 * Rows are grouped into cards by topic. Each row says what it is (icon, title), what it is
 * set to (subtitle or status), and whether it opens something (chevron).
 */
@Composable
fun SettingsScreen(
    app: OpenCodeApplication,
    language: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    onBack: () -> Unit,
    onDiagnostics: () -> Unit,
    onProjects: () -> Unit,
    onProviders: () -> Unit,
    onAbout: () -> Unit,
    onMcp: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val spacing = OpenCodeTheme.tokens.spacing
    val status by app.engineStatus.collectAsState()
    var pickingLanguage by remember { mutableStateOf(false) }
    val hasAllFiles = app.workspaceStore.hasAllFilesAccess()
    val context = LocalContext.current
    var introOn by remember { mutableStateOf(Intro.enabled(context)) }
    var mascotOn by remember { mutableStateOf(Mascot.enabled(context)) }
    var outfit by remember { mutableStateOf(Mascot.outfit(context)) }

    val e2b = app.e2bSettings
    var e2bEnabled by remember { mutableStateOf(e2b.enabled) }
    var e2bKeySet by remember { mutableStateOf(e2b.hasKey) }
    var e2bRegion by remember { mutableStateOf(e2b.region) }
    var e2bTemplate by remember { mutableStateOf(e2b.template) }
    var e2bBusy by remember { mutableStateOf(false) }
    var e2bError by remember { mutableStateOf(false) }
    var e2bKeyDialog by remember { mutableStateOf(false) }
    var e2bRegionDialog by remember { mutableStateOf(false) }
    var e2bTemplateDialog by remember { mutableStateOf(false) }
    var e2bEnableAfterKey by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun applyE2b(enabled: Boolean) {
        if (e2bBusy) return
        if (enabled && !e2bKeySet) {
            // Ask for the key first, then finish the tap that needed it.
            e2bEnableAfterKey = true
            e2bKeyDialog = true
            return
        }
        e2bBusy = true
        e2bError = false
        scope.launch {
            val result = app.setE2bEnabled(enabled)
            e2bBusy = false
            if (result.isSuccess) e2bEnabled = enabled else e2bError = true
        }
    }

    fun reapplyE2b() {
        if (!e2bEnabled || e2bBusy) return
        e2bBusy = true
        e2bError = false
        scope.launch {
            val result = app.reapplyE2b()
            e2bBusy = false
            if (result.isFailure) e2bError = true
        }
    }

    ScreenScaffold(title = stringResource(R.string.settings_title), onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.lg, vertical = spacing.sm),
        ) {
            Section(R.string.settings_section_project) {
                SettingsRow(
                    glyph = Glyph.Folder,
                    title = stringResource(R.string.settings_project_folder),
                    subtitle = app.workspaceStore.resolve().absolutePath,
                    onClick = onProjects,
                )
                SettingsRow(
                    glyph = Glyph.File,
                    title = stringResource(R.string.settings_all_files),
                    subtitle = stringResource(
                        if (hasAllFiles) R.string.settings_all_files_granted_hint
                        else R.string.settings_all_files_missing_hint,
                    ),
                    value = stringResource(
                        if (hasAllFiles) R.string.settings_granted else R.string.settings_not_granted,
                    ),
                    valueColor = if (hasAllFiles) colors.success else colors.warning,
                    // Only actionable while the permission is missing; granted is just a status.
                    onClick = if (hasAllFiles) null else app::requestAllFilesAccess,
                    divider = true,
                )
            }

            Section(R.string.settings_section_language) {
                SettingsRow(
                    glyph = Glyph.Globe,
                    title = stringResource(R.string.settings_language),
                    value = languageLabel(language),
                    onClick = { pickingLanguage = true },
                )
            }

            Section(R.string.settings_section_provider) {
                SettingsRow(
                    glyph = Glyph.Sliders,
                    title = stringResource(R.string.settings_provider_title),
                    subtitle = stringResource(R.string.settings_provider_body),
                    onClick = onProviders,
                )
            }

            Section(R.string.settings_section_tools) {
                SettingsRow(
                    glyph = Glyph.Plug,
                    title = stringResource(R.string.settings_mcp_title),
                    subtitle = stringResource(R.string.settings_mcp_body),
                    onClick = onMcp,
                )
            }

            Section(R.string.settings_section_sandbox) {
                SettingsRow(
                    glyph = Glyph.Terminal,
                    title = stringResource(R.string.settings_e2b_title),
                    subtitle = stringResource(
                        if (e2bError) R.string.settings_e2b_failed else R.string.settings_e2b_body,
                    ),
                    value = if (e2bBusy) {
                        stringResource(R.string.common_loading)
                    } else {
                        stringResource(if (e2bEnabled) R.string.settings_on else R.string.settings_off)
                    },
                    valueColor = if (e2bEnabled) colors.success else colors.onSurfaceMuted,
                    onClick = { applyE2b(!e2bEnabled) },
                )
                SettingsRow(
                    glyph = Glyph.Sliders,
                    title = stringResource(R.string.settings_e2b_key),
                    value = stringResource(
                        if (e2bKeySet) R.string.settings_e2b_key_set else R.string.settings_e2b_key_missing,
                    ),
                    valueColor = if (e2bKeySet) colors.success else colors.warning,
                    onClick = { e2bKeyDialog = true },
                    divider = true,
                )
                SettingsRow(
                    glyph = Glyph.Globe,
                    title = stringResource(R.string.settings_e2b_region),
                    value = regionLabel(e2bRegion),
                    onClick = { e2bRegionDialog = true },
                    divider = true,
                )
                SettingsRow(
                    glyph = Glyph.File,
                    title = stringResource(R.string.settings_e2b_template),
                    subtitle = stringResource(R.string.settings_e2b_template_body),
                    value = e2bTemplate,
                    onClick = { e2bTemplateDialog = true },
                )
            }

            Section(R.string.settings_section_engine) {
                SettingsRow(
                    glyph = Glyph.Terminal,
                    title = stringResource(R.string.settings_diag_title),
                    subtitle = stringResource(R.string.settings_diag_body, engineStateWord(status.state)),
                    onClick = onDiagnostics,
                )
            }

            Section(R.string.settings_section_interface) {
                SettingsRow(
                    glyph = Glyph.NewChat,
                    title = stringResource(R.string.settings_intro_title),
                    value = stringResource(if (introOn) R.string.settings_on else R.string.settings_off),
                    onClick = {
                        Intro.setEnabled(context, !introOn)
                        introOn = !introOn
                    },
                )
                SettingsRow(
                    glyph = Glyph.External,
                    title = stringResource(R.string.settings_intro_replay),
                    subtitle = stringResource(R.string.settings_intro_replay_body),
                    onClick = { Intro.replay.intValue++ },
                    divider = true,
                )
                SettingsRow(
                    glyph = Glyph.NewChat,
                    title = stringResource(R.string.settings_mascot_title),
                    value = stringResource(if (mascotOn) R.string.settings_on else R.string.settings_off),
                    onClick = {
                        Mascot.setEnabled(context, !mascotOn)
                        mascotOn = !mascotOn
                    },
                    divider = true,
                )
                SettingsRow(
                    glyph = Glyph.External,
                    title = stringResource(R.string.settings_outfit_title),
                    subtitle = stringResource(R.string.settings_outfit_body),
                    value = stringResource(outfitLabel(outfit)),
                    onClick = {
                        val choices = Mascot.OUTFIT_CHOICES
                        outfit = choices[(choices.indexOf(outfit) + 1).mod(choices.size)]
                        Mascot.setOutfit(context, outfit)
                    },
                )
            }

            Section(R.string.settings_section_about) {
                SettingsRow(
                    glyph = Glyph.Info,
                    title = stringResource(R.string.settings_about_title),
                    subtitle = stringResource(R.string.settings_about_body),
                    onClick = onAbout,
                )
            }
        }
    }

    if (pickingLanguage) {
        LanguageDialog(
            selected = language,
            onSelect = { chosen ->
                pickingLanguage = false
                if (chosen != language) onLanguageChange(chosen)
            },
            onDismiss = { pickingLanguage = false },
        )
    }

    if (e2bKeyDialog) {
        E2bKeyDialog(
            current = e2b.apiKey,
            onSave = { key ->
                e2bKeyDialog = false
                val trimmed = key.trim()
                val changed = trimmed != e2b.apiKey
                val enableNow = e2bEnableAfterKey
                e2bEnableAfterKey = false
                e2b.apiKey = trimmed
                e2bKeySet = trimmed.isNotBlank()
                when {
                    // A key is required to run; clearing it while on turns the mode off
                    // rather than leaving a plugin with no credential behind.
                    trimmed.isBlank() -> if (e2bEnabled) applyE2b(false)
                    enableNow -> applyE2b(true)
                    changed -> reapplyE2b()
                }
            },
            onDismiss = { e2bKeyDialog = false },
        )
    }

    if (e2bRegionDialog) {
        E2bRegionDialog(
            selected = e2bRegion,
            onSelect = { chosen ->
                e2bRegionDialog = false
                if (chosen != e2bRegion) {
                    e2bRegion = chosen
                    e2b.region = chosen
                    reapplyE2b()
                }
            },
            onDismiss = { e2bRegionDialog = false },
        )
    }

    if (e2bTemplateDialog) {
        E2bTemplateDialog(
            current = e2bTemplate,
            onSave = { value ->
                e2bTemplateDialog = false
                val chosen = value.trim().ifEmpty { dev.bidzz.opencode.e2b.E2bSettings.DEFAULT_TEMPLATE }
                if (chosen != e2bTemplate) {
                    e2bTemplate = chosen
                    e2b.template = chosen
                    reapplyE2b()
                }
            },
            onDismiss = { e2bTemplateDialog = false },
        )
    }
}

/** A titled group: small label above, rows inside one rounded card. */
@Composable
private fun Section(titleRes: Int, content: @Composable ColumnScope.() -> Unit) {
    val colors = OpenCodeTheme.colors
    val spacing = OpenCodeTheme.tokens.spacing

    Text(
        text = stringResource(titleRes).uppercase(),
        style = OpenCodeTypography.label,
        color = colors.onSurfaceFaint,
        modifier = Modifier.padding(start = spacing.xs, top = spacing.xl, bottom = spacing.sm),
    )
    CardGroup(content = content)
}

/**
 * One row. [onClick] null means it is information only: no chevron, not tappable.
 * [value] is the short current setting or status shown at the end of the row.
 */
@Composable
private fun SettingsRow(
    glyph: Glyph,
    title: String,
    onClick: (() -> Unit)?,
    subtitle: String? = null,
    value: String? = null,
    valueColor: Color = OpenCodeTheme.colors.onSurfaceMuted,
    divider: Boolean = false,
) {
    val colors = OpenCodeTheme.colors
    val spacing = OpenCodeTheme.tokens.spacing

    // Starts under the text, not under the icon, so the icons read as one column.
    if (divider) RowDivider(inset = spacing.md + 36.dp + spacing.md)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = spacing.md, vertical = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(glyph)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = spacing.md),
        ) {
            Text(title, style = OpenCodeTypography.body, color = colors.onSurface)
            if (!subtitle.isNullOrEmpty()) {
                Text(
                    text = subtitle,
                    style = OpenCodeTypography.bodySmall,
                    color = colors.onSurfaceMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (value != null) {
            Text(
                text = value,
                style = OpenCodeTypography.bodySmall,
                color = valueColor,
                modifier = Modifier.padding(start = spacing.sm),
            )
        }
        if (onClick != null) {
            GlyphIcon(
                Glyph.ChevronRight,
                tint = colors.onSurfaceFaint,
                size = 18.dp,
                modifier = Modifier.padding(start = spacing.sm),
            )
        }
    }
}

@Composable
private fun languageLabel(language: AppLanguage): String = stringResource(
    when (language) {
        AppLanguage.System -> R.string.language_system
        AppLanguage.English -> R.string.language_english
        AppLanguage.Indonesian -> R.string.language_indonesian
    },
)

@Composable
private fun regionLabel(region: E2bRegion): String = stringResource(
    when (region) {
        E2bRegion.UnitedStates -> R.string.settings_e2b_region_us
        E2bRegion.Europe -> R.string.settings_e2b_region_eu
        E2bRegion.AsiaPacific -> R.string.settings_e2b_region_apac
    },
)

@Composable
private fun E2bKeyDialog(
    current: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val spacing = OpenCodeTheme.tokens.spacing
    var value by remember { mutableStateOf(current) }

    LocalizedAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.settings_e2b_key),
                style = OpenCodeTypography.title,
                color = colors.onSurface,
            )
        },
        text = {
            Column {
                Text(
                    stringResource(R.string.settings_e2b_key_body),
                    style = OpenCodeTypography.bodySmall,
                    color = colors.onSurfaceMuted,
                )
                E2bField(
                    value = value,
                    placeholder = "e2b_…",
                    secret = true,
                    onValueChange = { value = it },
                    modifier = Modifier.padding(top = spacing.sm),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value) }) {
                Text(stringResource(R.string.common_save), color = colors.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = colors.onSurfaceMuted)
            }
        },
    )
}

@Composable
private fun E2bRegionDialog(
    selected: E2bRegion,
    onSelect: (E2bRegion) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val spacing = OpenCodeTheme.tokens.spacing

    LocalizedAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.settings_e2b_region),
                style = OpenCodeTypography.title,
                color = colors.onSurface,
            )
        },
        text = {
            Column {
                E2bRegion.entries.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.RadioButton) { onSelect(option) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = option == selected,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = colors.accent,
                                unselectedColor = colors.onSurfaceMuted,
                            ),
                        )
                        Text(
                            text = regionLabel(option),
                            style = OpenCodeTypography.body,
                            color = colors.onSurface,
                            modifier = Modifier.padding(start = spacing.md),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = colors.onSurfaceMuted)
            }
        },
    )
}

@Composable
private fun E2bTemplateDialog(
    current: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val spacing = OpenCodeTheme.tokens.spacing
    var value by remember { mutableStateOf(current) }

    LocalizedAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.settings_e2b_template),
                style = OpenCodeTypography.title,
                color = colors.onSurface,
            )
        },
        text = {
            Column {
                Text(
                    stringResource(R.string.settings_e2b_template_body),
                    style = OpenCodeTypography.bodySmall,
                    color = colors.onSurfaceMuted,
                )
                E2bField(
                    value = value,
                    placeholder = dev.bidzz.opencode.e2b.E2bSettings.DEFAULT_TEMPLATE,
                    onValueChange = { value = it },
                    modifier = Modifier.padding(top = spacing.sm),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value) }) {
                Text(stringResource(R.string.common_save), color = colors.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = colors.onSurfaceMuted)
            }
        },
    )
}

@Composable
private fun E2bField(
    value: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    onValueChange: (String) -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val spacing = OpenCodeTheme.tokens.spacing
    val radius = OpenCodeTheme.tokens.radius

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = OpenCodeTypography.input.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.accent),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(radius.sm))
            .background(colors.surfaceSunken)
            .padding(spacing.sm),
        decorationBox = { inner ->
            if (value.isEmpty()) {
                Text(placeholder, style = OpenCodeTypography.input, color = colors.onSurfaceFaint)
            }
            inner()
        },
    )
}

/** Picks apply at once; there is nothing to confirm, so tapping a choice closes the dialog. */
@Composable
private fun LanguageDialog(
    selected: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val spacing = OpenCodeTheme.tokens.spacing

    LocalizedAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.settings_language_dialog_title),
                style = OpenCodeTypography.title,
                color = colors.onSurface,
            )
        },
        text = {
            Column {
                AppLanguage.entries.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.RadioButton) { onSelect(option) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = option == selected,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = colors.accent,
                                unselectedColor = colors.onSurfaceMuted,
                            ),
                        )
                        Text(
                            text = languageLabel(option),
                            style = OpenCodeTypography.body,
                            color = colors.onSurface,
                            modifier = Modifier.padding(start = spacing.md),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = colors.onSurfaceMuted)
            }
        },
    )
}

/** Lower-case state for use inside a sentence ("Engine is running"). */
@Composable
private fun engineStateWord(state: EngineState): String = stringResource(
    when (state) {
        EngineState.RUNNING -> R.string.engine_state_running
        EngineState.INITIALIZING -> R.string.engine_state_preparing
        EngineState.STARTING -> R.string.engine_state_starting
        EngineState.DEGRADED -> R.string.engine_state_unhealthy
        EngineState.STOPPING -> R.string.engine_state_stopping
        EngineState.FAILED -> R.string.engine_state_failed
        EngineState.STOPPED -> R.string.engine_state_stopped
    },
)

/** Display name of a mascot outfit choice, localised. */
private fun outfitLabel(outfit: String): Int = when (outfit) {
    "auto" -> R.string.settings_outfit_auto
    "off" -> R.string.settings_outfit_off
    "santa" -> R.string.settings_outfit_santa
    "party" -> R.string.settings_outfit_party
    "witch" -> R.string.settings_outfit_witch
    "shades" -> R.string.settings_outfit_shades
    else -> R.string.settings_outfit_auto
}
