package com.ghostnex.termux.app.activities

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShortText
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.os.LocaleListCompat
import androidx.compose.ui.unit.dp
import com.ghostnex.compose.MenuItemDivider
import com.ghostnex.compose.NewTermuxComposeTheme
import com.ghostnex.compose.outlinedMenuCard
import com.ghostnex.termux.R
import com.ghostnex.features.NewTermuxSettings
import com.ghostnex.features.TextExpansionStore
import com.ghostnex.update.UpdateHighlightsDialog
import com.ghostnex.update.UpdateHost
import com.ghostnex.update.UpdateManager
import com.ghostnex.termux.app.TermuxActivity
import com.ghostnex.termux.app.terminal.FloatingWindowOverlay
import com.termux.shared.android.PermissionUtils
import com.ghostnex.termux.app.TermuxInstaller
import com.ghostnex.termux.app.models.UserAction
import com.termux.shared.android.AndroidUtils
import com.termux.shared.android.PackageUtils
import com.termux.shared.file.FileUtils
import com.termux.shared.interact.ShareUtils
import com.termux.shared.logger.Logger
import com.termux.shared.models.ReportInfo
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.termux.TermuxUtils
import com.termux.shared.termux.settings.preferences.TermuxAPIAppSharedPreferences
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences
import com.termux.shared.termux.settings.preferences.TermuxFloatAppSharedPreferences
import com.termux.shared.termux.settings.preferences.TermuxTaskerAppSharedPreferences
import com.termux.shared.termux.settings.preferences.TermuxWidgetAppSharedPreferences
import com.termux.shared.activities.ReportActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale

/**
 * GhostNex Termux settings, fully rewritten in Jetpack Compose (Phase 5), replacing
 * the androidx.preference framework. Uses an internal back-stack to navigate
 * the root list, the GhostNex Termux sections (Backup/Features/Text Expansion), and
 * the upstream Termux + plugin preference sub-screens, binding directly to the
 * existing SharedPreferences / data-store APIs.
 *
 * v2 polish: rows are grouped into rounded MIUIX-style cards on a dark surface,
 * navigation rows carry a tinted accent icon + chevron, and dialogs use the
 * 28dp rounded shape with the surface-container color (the Compose equivalent
 * of GhostNexDialogTheme). No option was added, removed or renamed; only the
 * grouping and the visuals changed.
 */
class SettingsActivity : AppCompatActivity() {
    // Bumped whenever the overlay settings screen returns (code 2001), so
    // the overlay switch re-reads the pref (item 4): the result handler
    // reverts the pref to OFF when the permission was denied.
    private var overlayResultTick by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NewTermuxComposeTheme(this) {
                SettingsRoot(activity = this, overlayResultTick = overlayResultTick)
            }
        }
    }

    /**
     * Overlay settings screen (2001, item 4): re-checks the permission —
     * opens the overlay if granted (from TermuxActivity), reverts the pref
     * to OFF + toasts if denied — then refreshes the switch below.
     * Storage permission (1000): completes the request started from the
     * "Grant Storage Permission" row (symlinks + outcome toast).
     */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PermissionUtils.REQUEST_GRANT_DISPLAY_OVER_OTHER_APPS_PERMISSION) {
            FloatingWindowOverlay.onOverlayPermissionResult(this)
            overlayResultTick++
        } else if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            TermuxActivity.requestStoragePermissionFrom(this, true)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            TermuxActivity.requestStoragePermissionFrom(this, true)
        }
    }
}

private enum class Route {
    ROOT, BACKUP, FEATURES, TEXT_EXPANSION, UPDATES, LANGUAGE,
    TERMUX, TERMINAL_IO, TERMINAL_VIEW, DEBUGGING,
    PLUGIN_API, PLUGIN_FLOAT, PLUGIN_TASKER, PLUGIN_WIDGET,
}

@Composable
private fun SettingsRoot(activity: Activity, overlayResultTick: Int) {
    val stack = remember { mutableStateListOf(Route.ROOT) }
    fun push(r: Route) = stack.add(r)
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else activity.finish() }

    BackHandler { pop() }

    when (stack.last()) {
        Route.ROOT -> RootScreen(activity, onBack = { pop() }, onNav = { push(it) })
        Route.BACKUP -> BackupScreen(onBack = { pop() })
        Route.FEATURES -> FeaturesScreen(activity, overlayResultTick, onBack = { pop() })
        Route.TEXT_EXPANSION -> TextExpansionScreen(onBack = { pop() })
        Route.UPDATES -> UpdatesScreen(activity, onBack = { pop() })
        Route.LANGUAGE -> LanguageScreen(activity, onBack = { pop() })
        Route.TERMUX -> TermuxScreen(onBack = { pop() }, onNav = { push(it) })
        Route.TERMINAL_IO -> TerminalIOScreen(onBack = { pop() })
        Route.TERMINAL_VIEW -> TerminalViewScreen(onBack = { pop() })
        Route.DEBUGGING -> DebuggingScreen(onBack = { pop() })
        Route.PLUGIN_API -> PluginScreen("Termux:API", Plugin.API, onBack = { pop() })
        Route.PLUGIN_FLOAT -> PluginScreen("Termux:Float", Plugin.FLOAT, onBack = { pop() })
        Route.PLUGIN_TASKER -> PluginScreen("Termux:Tasker", Plugin.TASKER, onBack = { pop() })
        Route.PLUGIN_WIDGET -> PluginScreen("Termux:Widget", Plugin.WIDGET, onBack = { pop() })
    }
}

// ---------------------------------------------------------------- shared UI

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScaffold(title: String, onBack: () -> Unit, content: @Composable (Modifier) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        content(Modifier.fillMaxSize().padding(padding).padding(bottom = 16.dp).verticalScroll(rememberScrollState()))
    }
}

/**
 * One MIUIX-style settings group: a rounded (20dp) card in surfaceContainer
 * holding several rows separated by thin inset dividers. Groups are spaced
 * 12dp apart on the root screen; sub-screens use one group per category
 * under its [CategoryHeader].
 */
@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) { content() }
}

/** Thin separator between rows inside a [SettingsGroup]. */
@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
    )
}

@Composable
private fun CategoryHeader(text: String) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** Tinted 40dp rounded icon tile used by navigation rows (accent on primaryContainer). */
@Composable
private fun RowIcon(icon: ImageVector) {
    Box(
        modifier = Modifier.size(40.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun NavRow(title: String, summary: String? = null, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().let { if (enabled) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            RowIcon(it)
            Spacer(Modifier.size(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
            )
            summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (enabled) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, summary: String?, checked: Boolean, enabled: Boolean = true, icon: ImageVector? = null, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            RowIcon(it)
            Spacer(Modifier.size(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
            ),
        )
    }
}

/** Bool switch backed by NewTermuxSettings.get/set. */
@Composable
private fun NtSwitch(context: Context, key: String, title: String, summary: String?) {
    var checked by remember { mutableStateOf(NewTermuxSettings.get(context, key)) }
    SwitchRow(title, summary, checked) {
        checked = it
        NewTermuxSettings.set(context, key, it)
    }
}

/**
 * "Floating Window Over Other Apps" toggle (item 4). Unlike the generic
 * NtSwitch, turning it ON has a side effect: it redirects DIRECTLY to the
 * system "Draw over other apps" screen (no intermediate dialog) via
 * [FloatingWindowOverlay.openOverlaySettingsOrFallback], which opens it
 * for result (2001). The [overlayResultTick] re-reads the pref when that
 * result comes back, so a denial (pref reverted to OFF by the result
 * handler) unchecks the switch. Turning it OFF only saves the pref.
 * The plain NtSwitch used to be here: it only saved the boolean, so the
 * overlay never actually opened.
 */
@Composable
private fun OverlaySwitch(activity: Activity, overlayResultTick: Int) {
    val context = LocalContext.current
    var checked by remember(overlayResultTick) {
        mutableStateOf(NewTermuxSettings.isFloatingWindowOverlayEnabled(context))
    }
    SwitchRow(
        title = stringResource(R.string.settings_floating_window_overlay_title),
        summary = stringResource(R.string.settings_floating_window_overlay_summary),
        checked = checked,
    ) { enabled ->
        if (!enabled) {
            checked = false
            NewTermuxSettings.set(context, NewTermuxSettings.KEY_FLOATING_WINDOW_OVERLAY, false)
        } else if (FloatingWindowOverlay.canDrawOverlays(context)) {
            checked = true
            NewTermuxSettings.set(context, NewTermuxSettings.KEY_FLOATING_WINDOW_OVERLAY, true)
        } else {
            // Save ON first: the 2001 result handler reverts it to OFF if
            // the permission was denied, and the tick refreshes this switch.
            NewTermuxSettings.set(context, NewTermuxSettings.KEY_FLOATING_WINDOW_OVERLAY, true)
            val launched = FloatingWindowOverlay.openOverlaySettingsOrFallback(activity)
            checked = if (launched) true else NewTermuxSettings.isFloatingWindowOverlayEnabled(context)
            // Not launched means the device has no overlay settings screen
            // (or the launch failed): the fallback already reverted the
            // pref to OFF and offered the in-app window.
        }
    }
}

/**
 * "Keep alive in background" toggle. Backed by NewTermuxSettings, and when enabled it also asks
 * the user to allowlist the app from battery optimization (if not already exempt) since the wake
 * lock alone can still lose to Doze.
 */
@Composable
private fun KeepAliveSwitch(activity: Activity) {
    val context = LocalContext.current
    var checked by remember { mutableStateOf(NewTermuxSettings.isKeepAliveInBackground(context)) }
    SwitchRow(
        title = stringResource(R.string.keep_alive_background_title),
        summary = stringResource(R.string.keep_alive_background_summary),
        checked = checked,
    ) {
        checked = it
        NewTermuxSettings.set(context, NewTermuxSettings.KEY_KEEP_ALIVE_BACKGROUND, it)
        if (it && !PermissionUtils.checkIfBatteryOptimizationsDisabled(context)) {
            // Mark prompted so the first-run nudge won't also fire, then request the exemption.
            NewTermuxSettings.setBatteryOptPrompted(context, true)
            runCatching { PermissionUtils.requestDisableBatteryOptimizations(activity) }
        }
    }
}

@Composable
private fun LogLevelRow(context: Context, current: Int, onSelect: (Int) -> Unit) {
    val values = remember { Logger.getLogLevelsArray().map { it.toString() } }
    val labels = remember { Logger.getLogLevelLabelsArray(context, Logger.getLogLevelsArray(), true).map { it.toString() } }
    var expanded by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(current) }
    val idx = values.indexOf(value.toString()).coerceAtLeast(0)
    Box {
        NavRow(title = stringResource(R.string.settings_log_level), summary = labels.getOrNull(idx)) { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.outlinedMenuCard()) {
            values.forEachIndexed { i, v ->
                if (i > 0) MenuItemDivider()
                DropdownMenuItem(text = { Text(labels.getOrElse(i) { v }) }, onClick = {
                    expanded = false
                    v.toIntOrNull()?.let { lvl ->
                        value = lvl
                        onSelect(lvl)
                    }
                })
            }
        }
    }
}

/**
 * App language screen (Settings → Language). One row per option, in the same
 * order the old inline dropdown showed them: system default, English,
 * Spanish. English shows the US flag, Spanish the Spanish flag, and "System
 * default" a globe icon (no flag). Selecting an option persists it in
 * NewTermuxSettings and applies it with AppCompatDelegate, which also stores
 * it so the locale survives restarts; the activity is recreated so the new
 * language takes effect immediately. "" follows the system language.
 *
 * NOTE: recreate() returns to the root settings list, not to this screen.
 */
@Composable
private fun LanguageScreen(activity: Activity, onBack: () -> Unit) {
    val context = LocalContext.current
    val options = listOf(
        NewTermuxSettings.APP_LANGUAGE_SYSTEM,
        NewTermuxSettings.APP_LANGUAGE_ENGLISH,
        NewTermuxSettings.APP_LANGUAGE_SPANISH,
    )
    val labels = listOf(
        stringResource(R.string.language_system_default),
        stringResource(R.string.language_english),
        stringResource(R.string.language_spanish),
    )
    val current = NewTermuxSettings.getAppLanguage(context)

    SettingsScaffold(stringResource(R.string.language_title), onBack) { mod ->
        Column(modifier = mod) {
            SettingsGroup {
                options.forEachIndexed { i, value ->
                    if (i > 0) SettingsDivider()
                    LanguageOptionRow(
                        label = labels[i],
                        flagRes = when (value) {
                            NewTermuxSettings.APP_LANGUAGE_ENGLISH -> R.drawable.ic_flag_us
                            NewTermuxSettings.APP_LANGUAGE_SPANISH -> R.drawable.ic_flag_es
                            else -> null
                        },
                        selected = current == value,
                        onClick = {
                            NewTermuxSettings.setAppLanguage(context, value)
                            AppCompatDelegate.setApplicationLocales(
                                if (value.isEmpty()) LocaleListCompat.getEmptyLocaleList()
                                else LocaleListCompat.create(Locale(value))
                            )
                            activity.recreate()
                        },
                    )
                }
            }
        }
    }
}

/** Label of the currently selected app language, for the root row summary. */
@Composable
private fun currentLanguageLabel(context: Context): String {
    return when (NewTermuxSettings.getAppLanguage(context)) {
        NewTermuxSettings.APP_LANGUAGE_ENGLISH -> stringResource(R.string.language_english)
        NewTermuxSettings.APP_LANGUAGE_SPANISH -> stringResource(R.string.language_spanish)
        else -> stringResource(R.string.language_system_default)
    }
}

/**
 * One language row: flag (32×24dp, 6dp rounded corners) or a globe icon for
 * "System default", the label, and — when selected — a selection mark in the
 * AccentSwatch spirit: an accent-coloured ring with an accent check inside,
 * so the selection stays visible on any surface.
 */
@Composable
private fun LanguageOptionRow(label: String, flagRes: Int?, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (flagRes != null) {
            Image(
                painter = painterResource(flagRes),
                contentDescription = null,
                modifier = Modifier.size(32.dp, 24.dp).clip(RoundedCornerShape(6.dp)),
            )
        } else {
            Icon(
                Icons.Filled.Language,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.size(12.dp))
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (selected) {
            Box(
                modifier = Modifier.size(28.dp)
                    .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

// NOTE on dialogs: the AlertDialogs below are Jetpack Compose dialogs drawn
// from the Compose color scheme, NOT View dialogs, so they never resolve
// attributes against the M2 activity theme (Theme.NewTermux) and cannot hit
// the ghostnex-6 crash ("Failed to resolve attribute at index 4", M3-only
// ?attr/colorSurfaceContainerHigh). They are styled to match the existing
// GhostNexDialogTheme instead: surface-container fill, 28dp corners.
// [dialogShape] and [dialogContainerColor] keep every Settings dialog identical.
private val dialogShape = RoundedCornerShape(28.dp)

@Composable
private fun dialogContainerColor() = MaterialTheme.colorScheme.surfaceContainerHigh

// ---------------------------------------------------------------- root

@Composable
private fun RootScreen(activity: Activity, onBack: () -> Unit, onNav: (Route) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val apiInstalled = remember { TermuxAPIAppSharedPreferences.build(context, false) != null }
    val floatInstalled = remember { TermuxFloatAppSharedPreferences.build(context, false) != null }
    val taskerInstalled = remember { TermuxTaskerAppSharedPreferences.build(context, false) != null }
    val widgetInstalled = remember { TermuxWidgetAppSharedPreferences.build(context, false) != null }
    val donateVisible = remember { isDonateVisible(context) }

    fun launch(cls: Class<*>) = context.startActivity(Intent(context, cls))

    SettingsScaffold(stringResource(R.string.settings_title), onBack) { mod ->
        Column(modifier = mod) {
            // General: updates, appearance, language and the GhostNex managers.
            SettingsGroup {
                NavRow(stringResource(R.string.settings_updates_title), stringResource(R.string.settings_updates_summary, UpdateManager.installedVersionName()), icon = Icons.Filled.Download) { onNav(Route.UPDATES) }
                SettingsDivider()
                NavRow(stringResource(R.string.settings_appearance_title), stringResource(R.string.settings_appearance_summary), icon = Icons.Filled.Palette) { launch(ThemePickerActivity::class.java) }
                SettingsDivider()
                NavRow(stringResource(R.string.language_title), currentLanguageLabel(context), icon = Icons.Filled.Language) { onNav(Route.LANGUAGE) }
                SettingsDivider()
                NavRow(stringResource(R.string.settings_package_manager_title), stringResource(R.string.settings_package_manager_summary), icon = Icons.Filled.Apps) { launch(PackageManagerActivity::class.java) }
                SettingsDivider()
                NavRow(stringResource(R.string.settings_ssh_manager_title), stringResource(R.string.settings_ssh_manager_summary), icon = Icons.Filled.Code) { launch(SshManagerActivity::class.java) }
                SettingsDivider()
                NavRow(stringResource(R.string.settings_file_manager_title), stringResource(R.string.settings_file_manager_summary), icon = Icons.Filled.Folder) { launch(FileManagerActivity::class.java) }
            }
            Spacer(Modifier.size(12.dp))
            // GhostNex data & behaviour.
            SettingsGroup {
                NavRow(stringResource(R.string.settings_backup_title), stringResource(R.string.settings_backup_summary), icon = Icons.Filled.Backup) { onNav(Route.BACKUP) }
                SettingsDivider()
                NavRow(stringResource(R.string.settings_features_title), stringResource(R.string.settings_features_summary), icon = Icons.Filled.Tune) { onNav(Route.FEATURES) }
                SettingsDivider()
                NavRow(stringResource(R.string.settings_text_expansion_title), stringResource(R.string.settings_text_expansion_summary), icon = Icons.Filled.ShortText) { onNav(Route.TEXT_EXPANSION) }
            }
            Spacer(Modifier.size(12.dp))
            // Upstream Termux + plugins.
            SettingsGroup {
                NavRow(stringResource(R.string.settings_termux_title), stringResource(R.string.settings_termux_summary), icon = Icons.Filled.Settings) { onNav(Route.TERMUX) }
                if (apiInstalled) {
                    SettingsDivider()
                    NavRow("Termux:API", stringResource(R.string.settings_plugin_api_summary), icon = Icons.Filled.Extension) { onNav(Route.PLUGIN_API) }
                }
                if (floatInstalled) {
                    SettingsDivider()
                    NavRow("Termux:Float", stringResource(R.string.settings_plugin_float_summary), icon = Icons.Filled.Extension) { onNav(Route.PLUGIN_FLOAT) }
                }
                if (taskerInstalled) {
                    SettingsDivider()
                    NavRow("Termux:Tasker", stringResource(R.string.settings_plugin_tasker_summary), icon = Icons.Filled.Extension) { onNav(Route.PLUGIN_TASKER) }
                }
                if (widgetInstalled) {
                    SettingsDivider()
                    NavRow("Termux:Widget", stringResource(R.string.settings_plugin_widget_summary), icon = Icons.Filled.Extension) { onNav(Route.PLUGIN_WIDGET) }
                }
            }
            Spacer(Modifier.size(12.dp))
            // About & donate.
            SettingsGroup {
                NavRow(stringResource(R.string.settings_about_title), stringResource(R.string.settings_about_summary), icon = Icons.Filled.Info) {
                    scope.launch { openAbout(context) }
                }
                if (donateVisible) {
                    SettingsDivider()
                    NavRow(stringResource(R.string.settings_donate_title), stringResource(R.string.settings_donate_summary), icon = Icons.Filled.Favorite) { ShareUtils.openUrl(context, TermuxConstants.TERMUX_DONATE_URL) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Updates

@Composable
private fun UpdatesScreen(activity: Activity, onBack: () -> Unit) {
    val context = LocalContext.current
    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<UpdateManager.UpdateInfo?>(null) }
    var showDialog by remember { mutableStateOf(false) }
    var notify by remember { mutableStateOf(UpdateManager.isNotifyEnabled(context)) }
    var pre by remember { mutableStateOf(UpdateManager.isIncludePrereleases(context)) }
    var pretend by remember { mutableStateOf(UpdateManager.isPretendOld(context)) }
    var skipped by remember { mutableStateOf(UpdateManager.skippedVersion(context)) }

    fun checkNow() {
        checking = true
        status = null
        UpdateManager.check(context, force = true) { info ->
            checking = false
            found = info?.takeIf { it.isNewer }
            status = when {
                info == null -> context.getString(R.string.settings_no_connection)
                info.isNewer -> if (info.prerelease) context.getString(R.string.settings_update_available_prerelease, info.versionName) else context.getString(R.string.settings_update_available, info.versionName)
                else -> context.getString(R.string.settings_up_to_date, info.tag)
            }
            if (found != null) showDialog = true
        }
    }

    SettingsScaffold(stringResource(R.string.settings_updates_title), onBack) { mod ->
        Column(modifier = mod) {
            SettingsGroup {
                NavRow(stringResource(R.string.settings_installed_version), UpdateManager.installedVersionName(), enabled = false) {}
                SettingsDivider()
                NavRow(stringResource(R.string.settings_check_now), status ?: stringResource(R.string.settings_check_now_summary), enabled = !checking) { checkNow() }
                if (checking) {
                    SettingsDivider()
                    Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(10.dp))
                        Text(stringResource(R.string.settings_checking), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                found?.let { info ->
                    SettingsDivider()
                    NavRow(stringResource(R.string.settings_view_update, info.versionName), stringResource(R.string.settings_view_update_summary)) { showDialog = true }
                }
            }
            Spacer(Modifier.size(12.dp))
            SettingsGroup {
                SwitchRow(stringResource(R.string.settings_notify_updates), stringResource(R.string.settings_notify_updates_summary), notify) {
                    notify = it
                    UpdateManager.setNotifyEnabled(context, it)
                }
                SettingsDivider()
                SwitchRow(stringResource(R.string.settings_include_prereleases), stringResource(R.string.settings_include_prereleases_summary), pre) {
                    pre = it
                    UpdateManager.setIncludePrereleases(context, it)
                }
            }
            if (skipped.isNotEmpty()) {
                Spacer(Modifier.size(12.dp))
                SettingsGroup {
                    NavRow(stringResource(R.string.settings_skipped_version, skipped), stringResource(R.string.settings_skipped_version_summary)) {
                        UpdateManager.clearSkippedVersion(context)
                        skipped = ""
                    }
                }
            }
            Spacer(Modifier.size(12.dp))
            SettingsGroup {
                NavRow(stringResource(R.string.settings_release_page), stringResource(R.string.settings_release_page_summary)) { UpdateManager.openReleasePage(activity) }
            }
            if (UpdateManager.isTestBuild()) {
                CategoryHeader(stringResource(R.string.settings_test_build))
                SettingsGroup {
                    SwitchRow(stringResource(R.string.settings_pretend_old), stringResource(R.string.settings_pretend_old_summary), pretend) {
                        pretend = it
                        UpdateManager.setPretendOld(context, it)
                    }
                }
            }
        }
    }

    val info = found
    if (showDialog && info != null) {
        UpdateHighlightsDialog(
            info = info,
            onLater = { showDialog = false },
            onSkip = {
                UpdateManager.skipVersion(context, info.versionName)
                skipped = info.versionName
                showDialog = false
            },
            onUpdate = {
                showDialog = false
                UpdateManager.downloadAndInstall(activity, info)
            },
        )
    }
    UpdateHost(activity)
}

// ---------------------------------------------------------------- Features

@Composable
private fun FeaturesScreen(activity: Activity, overlayResultTick: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    var showScriptEditor by remember { mutableStateOf(false) }
    var showRestartWarning by remember { mutableStateOf(false) }

    val zshInstalled = remember { File(TermuxConstants.TERMUX_PREFIX_DIR_PATH, "bin/zsh").exists() }

    SettingsScaffold(stringResource(R.string.settings_features_title), onBack) { mod ->
        Column(modifier = mod) {
            CategoryHeader(stringResource(R.string.settings_keyboard_category))
            SettingsGroup {
                NtSwitch(context, NewTermuxSettings.KEY_KEYBOARD_SUGGESTIONS, stringResource(R.string.settings_keyboard_suggestions_title), stringResource(R.string.settings_keyboard_suggestions_summary))
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_AUTOCORRECT, stringResource(R.string.settings_autocorrect_title), stringResource(R.string.settings_autocorrect_summary))
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_URL_DETECTION_ENABLED, stringResource(R.string.settings_url_detection_title), stringResource(R.string.settings_url_detection_summary))
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_EXTRA_KEYS_VISIBLE, stringResource(R.string.settings_extra_keys_title), stringResource(R.string.settings_extra_keys_summary))
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_EXTRA_KEYS_IN_DRAWER, stringResource(R.string.settings_extra_keys_drawer_title), stringResource(R.string.settings_extra_keys_drawer_summary))
            }

            CategoryHeader(stringResource(R.string.settings_toolbar_buttons_category))
            SettingsGroup {
                NtSwitch(context, NewTermuxSettings.KEY_SHOW_AC_BUTTON, stringResource(R.string.settings_ac_button_title), stringResource(R.string.settings_ac_button_summary))
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_SHOW_ROOT_BUTTON, stringResource(R.string.settings_root_button_title), null)
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_SHOW_STT_BUTTON, stringResource(R.string.settings_stt_button_title), null)
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_SHOW_PACKAGES_BUTTON, stringResource(R.string.settings_packages_button_title), null)
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_SHOW_CLEAR_BUTTON, stringResource(R.string.settings_clear_button_title), null)
            }

            CategoryHeader(stringResource(R.string.settings_session_tabs_category))
            SettingsGroup {
                NtSwitch(context, NewTermuxSettings.KEY_SESSION_TABS, stringResource(R.string.settings_session_tabs_title), stringResource(R.string.settings_session_tabs_summary))
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_SESSION_RENAME_ENABLED, stringResource(R.string.settings_session_rename_title), stringResource(R.string.settings_session_rename_summary))
            }

            CategoryHeader(stringResource(R.string.settings_startup_category))
            SettingsGroup {
                NtSwitch(context, NewTermuxSettings.KEY_STARTUP_SCRIPT_ENABLED, stringResource(R.string.settings_startup_script_title), stringResource(R.string.settings_startup_script_summary))
                SettingsDivider()
                NavRow(stringResource(R.string.settings_edit_startup_script_title), stringResource(R.string.settings_edit_startup_script_summary)) { showScriptEditor = true }
            }

            CategoryHeader(stringResource(R.string.settings_shell_category))
            SettingsGroup {
                if (zshInstalled) {
                    NavRow("Zsh", stringResource(R.string.settings_zsh_installed), enabled = false) {}
                } else {
                    NavRow(stringResource(R.string.settings_install_zsh_title), stringResource(R.string.settings_install_zsh_summary)) {
                        NewTermuxSettings.setPendingCommand(context, "pkg install zsh\n")
                        activity.finish()
                    }
                }
                SettingsDivider()
                ZshPluginsSwitch(context, zshInstalled, onChanged = { showRestartWarning = true })
            }

            CategoryHeader(stringResource(R.string.settings_drawer_category))
            SettingsGroup {
                NtSwitch(context, NewTermuxSettings.KEY_SHOW_DRAWER_EXPORT_SCRIPT, stringResource(R.string.settings_drawer_export_title), stringResource(R.string.settings_drawer_export_summary))
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_SHOW_DRAWER_PKG_UPDATE, stringResource(R.string.settings_drawer_pkg_update_title), stringResource(R.string.settings_drawer_pkg_update_summary))
                SettingsDivider()
                NtSwitch(context, NewTermuxSettings.KEY_SHOW_DRAWER_CMD_BUTTONS, stringResource(R.string.settings_drawer_cmd_buttons_title), stringResource(R.string.settings_drawer_cmd_buttons_summary))
            }

            CategoryHeader(stringResource(R.string.settings_background_category))
            SettingsGroup {
                KeepAliveSwitch(activity)
            }

            CategoryHeader(stringResource(R.string.settings_floating_window_category))
            SettingsGroup {
                NtSwitch(context, NewTermuxSettings.KEY_FLOATING_WINDOW_IN_APP, stringResource(R.string.settings_floating_window_in_app_title), stringResource(R.string.settings_floating_window_in_app_summary))
                SettingsDivider()
                OverlaySwitch(activity, overlayResultTick)
                SettingsDivider()
                NavRow(stringResource(R.string.settings_allow_overlay_title), stringResource(R.string.settings_allow_overlay_summary)) {
                    // Works from this SettingsActivity (item 4): the old
                    // `(activity as? TermuxActivity)` cast was always null
                    // here, so the row did nothing. Save ON first so a
                    // grant enables the overlay; the 2001 result handler
                    // reverts it to OFF if the permission was denied.
                    NewTermuxSettings.set(context, NewTermuxSettings.KEY_FLOATING_WINDOW_OVERLAY, true)
                    FloatingWindowOverlay.openOverlaySettingsOrFallback(activity)
                }
            }

            CategoryHeader(stringResource(R.string.settings_permissions_category))
            SettingsGroup {
                NavRow(stringResource(R.string.settings_storage_permission_title), stringResource(R.string.settings_storage_permission_summary)) {
                    // Works from this SettingsActivity (item 4): the old
                    // `(activity as? TermuxActivity)` cast was always null
                    // here, so the row did nothing. The request is made
                    // from this activity and its 1000 result is handled in
                    // SettingsActivity.onActivityResult /
                    // onRequestPermissionsResult (symlinks + toast).
                    TermuxActivity.requestStoragePermissionFrom(activity, false)
                }
            }
        }
    }

    if (showScriptEditor) {
        StartupScriptEditorDialog(context, onDismiss = { showScriptEditor = false })
    }
    if (showRestartWarning) {
        AlertDialog(
            onDismissRequest = { showRestartWarning = false },
            shape = dialogShape,
            containerColor = dialogContainerColor(),
            title = { Text(stringResource(R.string.settings_restart_required)) },
            text = { Text(stringResource(R.string.settings_restart_required_message)) },
            confirmButton = { TextButton(onClick = { showRestartWarning = false }) { Text(stringResource(R.string.settings_ok)) } },
        )
    }
}

@Composable
private fun ZshPluginsSwitch(context: Context, zshInstalled: Boolean, onChanged: () -> Unit) {
    var checked by remember { mutableStateOf(NewTermuxSettings.isZshPluginsEnabled(context)) }
    SwitchRow(
        title = stringResource(R.string.settings_shell_enhancements_title),
        summary = if (zshInstalled) stringResource(R.string.settings_shell_enhancements_summary) else stringResource(R.string.settings_shell_enhancements_no_zsh),
        checked = checked,
        enabled = zshInstalled,
    ) {
        checked = it
        NewTermuxSettings.set(context, NewTermuxSettings.KEY_ZSH_PLUGINS, it)
        Thread { TermuxInstaller.setZshPlugins(context, it) }.start()
        onChanged()
    }
}

@Composable
private fun StartupScriptEditorDialog(context: Context, onDismiss: () -> Unit) {
    val scriptFile = remember { File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".termux/startup-script.sh") }
    var text by remember { mutableStateOf(if (scriptFile.exists()) runCatching { scriptFile.readText() }.getOrDefault("") else "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogShape,
        containerColor = dialogContainerColor(),
        title = { Text(stringResource(R.string.settings_edit_startup_script_title)) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                shape = RoundedCornerShape(16.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    scriptFile.parentFile?.mkdirs()
                    scriptFile.writeText(text)
                    Toast.makeText(context, context.getString(R.string.settings_startup_script_saved), Toast.LENGTH_SHORT).show()
                    onDismiss()
                } catch (e: Exception) {
                    Toast.makeText(context, context.getString(R.string.settings_startup_script_save_failed, e.message), Toast.LENGTH_LONG).show()
                }
            }) { Text(stringResource(R.string.settings_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

// ---------------------------------------------------------------- Text Expansion

@Composable
private fun TextExpansionScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(NewTermuxSettings.isTextExpansionEnabled(context)) }
    val items = remember { mutableStateListOf<TextExpansionStore.TextExpansion>().apply { addAll(TextExpansionStore.load(context)) } }
    var editIndex by remember { mutableStateOf<Int?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    fun persist() = TextExpansionStore.save(context, items.toMutableList())

    SettingsScaffold(stringResource(R.string.settings_text_expansion_title), onBack) { mod ->
        Column(modifier = mod) {
            SettingsGroup {
                SwitchRow(stringResource(R.string.settings_enable_text_expansion), stringResource(R.string.settings_text_expansion_summary), enabled) {
                    enabled = it
                    NewTermuxSettings.set(context, NewTermuxSettings.KEY_TEXT_EXPANSION_ENABLED, it)
                }
            }
            Spacer(Modifier.size(12.dp))
            SettingsGroup {
                NavRow(stringResource(R.string.settings_add_new), stringResource(R.string.settings_add_new_summary)) { editIndex = null; showEditor = true }
                if (items.isEmpty()) {
                    SettingsDivider()
                    Text(
                        stringResource(R.string.settings_no_expansions),
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    items.forEachIndexed { i, exp ->
                        SettingsDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { editIndex = i; showEditor = true }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${exp.trigger}  →  ${exp.expansion}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { items.removeAt(i); persist() }) { Text(stringResource(R.string.settings_delete)) }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        val editing = editIndex?.let { items.getOrNull(it) }
        ExpansionEditorDialog(
            initTrigger = editing?.trigger ?: "",
            initExpansion = editing?.expansion ?: "",
            onDismiss = { showEditor = false },
            onSave = { trigger, expansion ->
                val idx = editIndex
                if (idx != null && idx < items.size) {
                    items[idx].trigger = trigger
                    items[idx].expansion = expansion
                    items[idx] = items[idx] // trigger recomposition
                } else {
                    val e = TextExpansionStore.TextExpansion()
                    e.trigger = trigger; e.expansion = expansion
                    items.add(e)
                }
                persist()
                showEditor = false
            },
        )
    }
}

@Composable
private fun ExpansionEditorDialog(
    initTrigger: String,
    initExpansion: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    val context = LocalContext.current
    var trigger by remember { mutableStateOf(initTrigger) }
    var expansion by remember { mutableStateOf(initExpansion) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogShape,
        containerColor = dialogContainerColor(),
        title = { Text(stringResource(if (initTrigger.isNotEmpty() || initExpansion.isNotEmpty()) R.string.settings_edit_expansion else R.string.settings_add_expansion)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(trigger, { trigger = it }, label = { Text(stringResource(R.string.settings_trigger_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
                OutlinedTextField(expansion, { expansion = it }, label = { Text(stringResource(R.string.settings_expansion_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (trigger.trim().isEmpty()) {
                    Toast.makeText(context, context.getString(R.string.settings_trigger_empty), Toast.LENGTH_SHORT).show()
                    return@TextButton
                }
                onSave(trigger.trim(), expansion)
            }) { Text(stringResource(R.string.settings_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

// ---------------------------------------------------------------- Backup

@Composable
private fun BackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var restoreFull by remember { mutableStateOf<Boolean?>(null) }

    val basicSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gzip")) { uri ->
        if (uri != null) scope.launch {
            busy = context.getString(R.string.settings_backing_up_home)
            val err = withContext(Dispatchers.IO) { runBackup(context, uri, false) }
            busy = null
            toast(context, if (err == null) context.getString(R.string.settings_backup_complete) else context.getString(R.string.settings_backup_failed, err))
        }
    }
    val fullSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gzip")) { uri ->
        if (uri != null) scope.launch {
            busy = context.getString(R.string.settings_backing_up_full)
            val err = withContext(Dispatchers.IO) { runBackup(context, uri, true) }
            busy = null
            toast(context, if (err == null) context.getString(R.string.settings_backup_complete) else context.getString(R.string.settings_backup_failed, err))
        }
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { restoreUri = uri; restoreFull = null }
    }

    SettingsScaffold(stringResource(R.string.settings_backup_title), onBack) { mod ->
        Column(modifier = mod) {
            SettingsGroup {
                NavRow(stringResource(R.string.settings_basic_backup_title), stringResource(R.string.settings_basic_backup_summary), icon = Icons.Filled.Backup) { basicSaver.launch("termux-home-backup.tar.gz") }
                SettingsDivider()
                NavRow(stringResource(R.string.settings_full_backup_title), stringResource(R.string.settings_full_backup_summary), icon = Icons.Filled.Backup) { fullSaver.launch("termux-full-backup.tar.gz") }
            }
            Spacer(Modifier.size(12.dp))
            SettingsGroup {
                NavRow(stringResource(R.string.settings_restore_title), stringResource(R.string.settings_restore_summary), icon = Icons.Filled.Download) { restorePicker.launch(arrayOf("*/*")) }
            }
        }
    }

    busy?.let { msg ->
        AlertDialog(
            onDismissRequest = {},
            shape = dialogShape,
            containerColor = dialogContainerColor(),
            confirmButton = {},
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Spacer(Modifier.size(16.dp))
                    Text(msg)
                }
            },
        )
    }

    // Restore: choose type
    if (restoreUri != null && restoreFull == null) {
        AlertDialog(
            onDismissRequest = { restoreUri = null },
            shape = dialogShape,
            containerColor = dialogContainerColor(),
            title = { Text(stringResource(R.string.settings_restore_type_title)) },
            text = { Text(stringResource(R.string.settings_restore_type_message)) },
            confirmButton = { TextButton(onClick = { restoreFull = true }) { Text(stringResource(R.string.settings_restore_full)) } },
            dismissButton = { TextButton(onClick = { restoreFull = false }) { Text(stringResource(R.string.settings_restore_basic)) } },
        )
    }
    // Restore: confirm
    if (restoreUri != null && restoreFull != null) {
        val uri = restoreUri!!
        val full = restoreFull!!
        AlertDialog(
            onDismissRequest = { restoreUri = null; restoreFull = null },
            shape = dialogShape,
            containerColor = dialogContainerColor(),
            title = { Text(stringResource(R.string.settings_restore_confirm_title)) },
            text = { Text(if (full) stringResource(R.string.settings_restore_confirm_full) else stringResource(R.string.settings_restore_confirm_basic)) },
            confirmButton = {
                TextButton(onClick = {
                    restoreUri = null; restoreFull = null
                    scope.launch {
                        busy = context.getString(R.string.settings_restoring)
                        val err = withContext(Dispatchers.IO) { runRestore(context, uri, full) }
                        busy = null
                        toast(context, if (err == null) context.getString(R.string.settings_restore_complete) else context.getString(R.string.settings_restore_failed, err))
                    }
                }) { Text(stringResource(R.string.settings_restore_button)) }
            },
            dismissButton = { TextButton(onClick = { restoreUri = null; restoreFull = null }) { Text(stringResource(R.string.settings_cancel)) } },
        )
    }
}

// ---------------------------------------------------------------- Termux (upstream)

@Composable
private fun TermuxScreen(onBack: () -> Unit, onNav: (Route) -> Unit) {
    SettingsScaffold(stringResource(R.string.settings_termux_title), onBack) { mod ->
        Column(modifier = mod) {
            SettingsGroup {
                NavRow(stringResource(R.string.settings_debugging_title), stringResource(R.string.settings_debugging_summary), icon = Icons.Filled.BugReport) { onNav(Route.DEBUGGING) }
                SettingsDivider()
                NavRow(stringResource(R.string.settings_terminal_io_title), stringResource(R.string.settings_terminal_io_summary), icon = Icons.Filled.Keyboard) { onNav(Route.TERMINAL_IO) }
                SettingsDivider()
                NavRow(stringResource(R.string.settings_terminal_view_title), stringResource(R.string.settings_terminal_view_summary), icon = Icons.Filled.Visibility) { onNav(Route.TERMINAL_VIEW) }
            }
        }
    }
}

@Composable
private fun TerminalIOScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { TermuxAppSharedPreferences.build(context, true) }
    SettingsScaffold(stringResource(R.string.settings_terminal_io_title), onBack) { mod ->
        Column(modifier = mod) {
            if (prefs == null) { Text(stringResource(R.string.settings_unavailable), modifier = Modifier.padding(16.dp)); return@Column }
            CategoryHeader(stringResource(R.string.settings_keyboard_category))
            SettingsGroup {
                var soft by remember { mutableStateOf(prefs.isSoftKeyboardEnabled) }
                SwitchRow(stringResource(R.string.settings_soft_keyboard_title), stringResource(R.string.settings_soft_keyboard_summary), soft, icon = Icons.Filled.Keyboard) { soft = it; prefs.setSoftKeyboardEnabled(it) }
                SettingsDivider()
                var softNoHw by remember { mutableStateOf(prefs.isSoftKeyboardEnabledOnlyIfNoHardware) }
                SwitchRow(stringResource(R.string.settings_soft_keyboard_no_hw_title), stringResource(R.string.settings_soft_keyboard_no_hw_summary), softNoHw) { softNoHw = it; prefs.setSoftKeyboardEnabledOnlyIfNoHardware(it) }
            }
        }
    }
}

@Composable
private fun TerminalViewScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { TermuxAppSharedPreferences.build(context, true) }
    SettingsScaffold(stringResource(R.string.settings_terminal_view_title), onBack) { mod ->
        Column(modifier = mod) {
            if (prefs == null) { Text(stringResource(R.string.settings_unavailable), modifier = Modifier.padding(16.dp)); return@Column }
            CategoryHeader(stringResource(R.string.settings_view_category))
            SettingsGroup {
                var margin by remember { mutableStateOf(prefs.isTerminalMarginAdjustmentEnabled) }
                SwitchRow(stringResource(R.string.settings_terminal_margin_title), stringResource(R.string.settings_terminal_margin_summary), margin) { margin = it; prefs.setTerminalMarginAdjustment(it) }
            }
        }
    }
}

@Composable
private fun DebuggingScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { TermuxAppSharedPreferences.build(context, true) }
    SettingsScaffold(stringResource(R.string.settings_debugging_title), onBack) { mod ->
        Column(modifier = mod) {
            if (prefs == null) { Text(stringResource(R.string.settings_unavailable), modifier = Modifier.padding(16.dp)); return@Column }
            CategoryHeader(stringResource(R.string.settings_logging_category))
            SettingsGroup {
                LogLevelRow(context, prefs.logLevel) { prefs.setLogLevel(context, it) }
                SettingsDivider()
                var keyLog by remember { mutableStateOf(prefs.isTerminalViewKeyLoggingEnabled) }
                SwitchRow(stringResource(R.string.settings_key_logging_title), stringResource(R.string.settings_key_logging_summary), keyLog) { keyLog = it; prefs.setTerminalViewKeyLoggingEnabled(it) }
                SettingsDivider()
                var pluginErr by remember { mutableStateOf(prefs.arePluginErrorNotificationsEnabled(false)) }
                SwitchRow(stringResource(R.string.settings_plugin_errors_title), null, pluginErr) { pluginErr = it; prefs.setPluginErrorNotificationsEnabled(it) }
                SettingsDivider()
                var crash by remember { mutableStateOf(prefs.areCrashReportNotificationsEnabled(false)) }
                SwitchRow(stringResource(R.string.settings_crash_reports_title), null, crash) { crash = it; prefs.setCrashReportNotificationsEnabled(it) }
            }
        }
    }
}

// ---------------------------------------------------------------- Plugins

private enum class Plugin { API, FLOAT, TASKER, WIDGET }

@Composable
private fun PluginScreen(title: String, plugin: Plugin, onBack: () -> Unit) {
    val context = LocalContext.current
    SettingsScaffold(title, onBack) { mod ->
        Column(modifier = mod) {
            CategoryHeader(stringResource(R.string.settings_logging_category))
            SettingsGroup {
                when (plugin) {
                    Plugin.API -> {
                        val p = remember { TermuxAPIAppSharedPreferences.build(context, true) }
                        if (p != null) LogLevelRow(context, p.getLogLevel(true)) { p.setLogLevel(context, it, true) }
                    }
                    Plugin.FLOAT -> {
                        val p = remember { TermuxFloatAppSharedPreferences.build(context, true) }
                        if (p != null) {
                            LogLevelRow(context, p.getLogLevel(true)) { p.setLogLevel(context, it, true) }
                            SettingsDivider()
                            var keyLog by remember { mutableStateOf(p.isTerminalViewKeyLoggingEnabled(true)) }
                            SwitchRow(stringResource(R.string.settings_key_logging_title), null, keyLog) { keyLog = it; p.setTerminalViewKeyLoggingEnabled(it, true) }
                        }
                    }
                    Plugin.TASKER -> {
                        val p = remember { TermuxTaskerAppSharedPreferences.build(context, true) }
                        if (p != null) LogLevelRow(context, p.getLogLevel(true)) { p.setLogLevel(context, it, true) }
                    }
                    Plugin.WIDGET -> {
                        val p = remember { TermuxWidgetAppSharedPreferences.build(context, true) }
                        if (p != null) LogLevelRow(context, p.getLogLevel(true)) { p.setLogLevel(context, it, true) }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- helpers

private fun toast(context: Context, msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

private fun isDonateVisible(context: Context): Boolean {
    val digest = PackageUtils.getSigningCertificateSHA256DigestForPackage(context) ?: return true
    val apkRelease = TermuxUtils.getAPKRelease(digest)
    return !(apkRelease == null || apkRelease == TermuxConstants.APK_RELEASE_GOOGLE_PLAYSTORE_SIGNING_CERTIFICATE_SHA256_DIGEST)
}

private fun openAbout(context: Context) {
    val about = StringBuilder()
    about.append(TermuxUtils.getAppInfoMarkdownString(context, TermuxUtils.AppInfoMode.TERMUX_AND_PLUGIN_PACKAGES))
    about.append("\n\n").append(AndroidUtils.getDeviceInfoMarkdownString(context, true))
    about.append("\n\n").append(TermuxUtils.getImportantLinksMarkdownString(context))

    val userActionName = UserAction.ABOUT.getName()
    val reportInfo = ReportInfo(userActionName, TermuxConstants.TERMUX_APP.TERMUX_SETTINGS_ACTIVITY_NAME, "About")
    reportInfo.setReportString(about.toString())
    reportInfo.setReportSaveFileLabelAndPath(
        userActionName,
        Environment.getExternalStorageDirectory().toString() + "/" +
            FileUtils.sanitizeFileName(TermuxConstants.TERMUX_APP_NAME + "-" + userActionName + ".log", true, true),
    )
    ReportActivity.startReportActivity(context, reportInfo)
}

private fun runBackup(context: Context, uri: Uri, full: Boolean): String? {
    return try {
        // Files dir derived from the real runtime package, never hardcoded.
        val filesDir = "/data/data/" + context.packageName + "/files"
        val cmd = if (full) arrayOf(
            "$filesDir/usr/bin/tar", "-zcf", "-",
            "-C", filesDir, "./home", "./usr",
        ) else arrayOf(
            "$filesDir/usr/bin/tar", "-zcf", "-",
            "-C", "$filesDir/home", ".",
        )
        val p = Runtime.getRuntime().exec(cmd)
        p.inputStream.use { input ->
            context.contentResolver.openOutputStream(uri).use { out ->
                if (out == null) return "Could not open output"
                input.copyTo(out)
            }
        }
        val errText = readStream(p.errorStream)
        val exit = p.waitFor()
        if (exit != 0) (errText.ifEmpty { "tar exited with code $exit" }) else null
    } catch (e: Exception) {
        e.message ?: "error"
    }
}

private fun runRestore(context: Context, fileUri: Uri, full: Boolean): String? {
    return try {
        val filePath: String = if (fileUri.scheme == "content") {
            val tmp = File(context.cacheDir, "restore_tmp.tar.gz")
            context.contentResolver.openInputStream(fileUri).use { input ->
                if (input == null) return "Could not open input"
                FileOutputStream(tmp).use { out -> input.copyTo(out) }
            }
            tmp.absolutePath
        } else {
            fileUri.path ?: return "Invalid path"
        }
        // Files dir derived from the real runtime package, never hardcoded.
        val filesDir = "/data/data/" + context.packageName + "/files"
        val p = if (full) Runtime.getRuntime().exec(arrayOf(
            "$filesDir/usr/bin/tar", "-zxvf", filePath,
            "-C", filesDir, "--recursive-unlink", "--preserve-permissions",
        )) else Runtime.getRuntime().exec(arrayOf(
            "$filesDir/usr/bin/tar", "-zxvf", filePath,
            "-C", "$filesDir/home",
        ))
        val errText = readStream(p.errorStream)
        val exit = p.waitFor()
        if (exit != 0) errText else null
    } catch (e: Exception) {
        e.message ?: "error"
    }
}

private fun readStream(input: InputStream): String {
    val baos = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        baos.write(buf, 0, n)
    }
    return baos.toString()
}
