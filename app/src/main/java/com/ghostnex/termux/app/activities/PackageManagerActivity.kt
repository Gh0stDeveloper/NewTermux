package com.ghostnex.termux.app.activities

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ghostnex.compose.NewTermuxComposeTheme
import com.ghostnex.features.NewTermuxSettings
import com.ghostnex.termux.R
import com.ghostnex.termux.app.TermuxActivity
import com.termux.shared.termux.TermuxConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Browse installed (dpkg) and available (bundled catalog) packages, with
 * install / uninstall handoff to the terminal. Compose migration (Phase 3).
 */
class PackageManagerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NewTermuxComposeTheme(this) {
                PackageManagerScreen(
                    onBack = { finish() },
                    onRunCommand = { cmd ->
                        NewTermuxSettings.setPendingCommand(this, cmd)
                        val intent = Intent(this, TermuxActivity::class.java)
                        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        startActivity(intent)
                    },
                )
            }
        }
    }
}

private data class PkgEntry(val name: String, val version: String?, val description: String?)

private const val TAB_INSTALLED = 0
private const val TAB_AVAILABLE = 1

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PackageManagerScreen(
    onBack: () -> Unit,
    onRunCommand: (String) -> Unit,
) {
    val context = LocalContext.current

    var installed by remember { mutableStateOf<List<PkgEntry>>(emptyList()) }
    var available by remember { mutableStateOf<List<PkgEntry>>(emptyList()) }
    var installedNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    var installedLoaded by remember { mutableStateOf(false) }
    var availableLoaded by remember { mutableStateOf(false) }

    var tab by remember { mutableStateOf(TAB_INSTALLED) }
    var query by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf<PkgEntry?>(null) }
    var confirmUninstall by remember { mutableStateOf<PkgEntry?>(null) }

    LaunchedEffect(Unit) {
        val inst = withContext(Dispatchers.IO) { loadInstalled() }
        installed = inst
        installedNames = inst.map { it.name }.toHashSet()
        installedLoaded = true
    }
    LaunchedEffect(Unit) {
        val avail = withContext(Dispatchers.IO) { loadAvailable(context) }
        available = avail
        availableLoaded = true
    }

    val source = if (tab == TAB_INSTALLED) installed else available
    val loaded = if (tab == TAB_INSTALLED) installedLoaded else availableLoaded
    val q = query.trim().lowercase(Locale.ROOT)
    val filtered = remember(source, q) {
        if (q.isEmpty()) source else source.filter { it.name.lowercase(Locale.ROOT).contains(q) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pkgmgr_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.pkgmgr_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == TAB_INSTALLED, onClick = { tab = TAB_INSTALLED; query = "" },
                    text = { Text(stringResource(R.string.pkgmgr_tab_installed, if (installedLoaded) installed.size.toString() else "…")) })
                Tab(selected = tab == TAB_AVAILABLE, onClick = { tab = TAB_AVAILABLE; query = "" },
                    text = { Text(stringResource(R.string.pkgmgr_tab_available, if (availableLoaded) available.size.toString() else "…")) })
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.pkgmgr_search_packages)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )

            val status = when {
                !loaded -> stringResource(R.string.pkgmgr_loading)
                filtered.isEmpty() -> if (q.isEmpty()) stringResource(R.string.pkgmgr_no_packages) else stringResource(R.string.pkgmgr_no_results_for, q)
                else -> stringResource(R.string.pkgmgr_package_count, filtered.size, if (filtered.size == 1) "" else "s")
            }
            Text(
                status,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(filtered, key = { it.name }) { entry ->
                    // GhostNex v2 mockup: an Install pill right on the row (Available tab).
                    val availableTab = tab == TAB_AVAILABLE
                    PackageRow(
                        entry = entry,
                        subtitle = if (tab == TAB_INSTALLED) {
                            if (entry.version != null) stringResource(R.string.pkgmgr_version_prefix, entry.version) else stringResource(R.string.pkgmgr_installed_label)
                        } else {
                            if (entry.name in installedNames) stringResource(R.string.pkgmgr_installed_repo) else stringResource(R.string.pkgmgr_termux_repo)
                        },
                        actionLabel = if (availableTab) {
                            if (entry.name in installedNames) stringResource(R.string.pkgmgr_installed) else stringResource(R.string.pkgmgr_install)
                        } else null,
                        actionEnabled = availableTab && entry.name !in installedNames,
                        onAction = if (availableTab) {
                            { onRunCommand("pkg install -y ${entry.name}\n") }
                        } else null,
                        onClick = { detail = entry },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    // --- Detail dialog ---
    detail?.let { entry ->
        val installedTab = tab == TAB_INSTALLED
        val alreadyInstalled = installedTab || entry.name in installedNames
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text(entry.name) },
            text = {
                val message = buildString {
                    entry.version?.let { append(stringResource(R.string.pkgmgr_detail_version, it)) }
                    entry.description?.takeIf { it.isNotEmpty() }?.let { append("$it\n\n") }
                    append(stringResource(R.string.pkgmgr_detail_repository))
                    append(if (installedTab) stringResource(R.string.pkgmgr_detail_command_uninstall, entry.name) else stringResource(R.string.pkgmgr_detail_command_install, entry.name))
                }
                Text(message)
            },
            confirmButton = {
                if (installedTab) {
                    TextButton(onClick = { detail = null; confirmUninstall = entry }) { Text(stringResource(R.string.pkgmgr_uninstall)) }
                } else {
                    val label = if (alreadyInstalled) stringResource(R.string.pkgmgr_reinstall) else stringResource(R.string.pkgmgr_install)
                    TextButton(onClick = { detail = null; onRunCommand("pkg install -y ${entry.name}\n") }) { Text(label) }
                }
            },
            dismissButton = { TextButton(onClick = { detail = null }) { Text(stringResource(R.string.pkgmgr_close)) } },
        )
    }

    confirmUninstall?.let { entry ->
        AlertDialog(
            onDismissRequest = { confirmUninstall = null },
            title = { Text(stringResource(R.string.pkgmgr_uninstall_title, entry.name)) },
            text = { Text(stringResource(R.string.pkgmgr_uninstall_message)) },
            confirmButton = {
                TextButton(onClick = { confirmUninstall = null; onRunCommand("pkg uninstall ${entry.name}\n") }) { Text(stringResource(R.string.pkgmgr_uninstall)) }
            },
            dismissButton = { TextButton(onClick = { confirmUninstall = null }) { Text(stringResource(R.string.pkgmgr_cancel)) } },
        )
    }
}

@Composable
private fun PackageRow(
    entry: PkgEntry,
    subtitle: String,
    actionLabel: String?,
    actionEnabled: Boolean,
    onAction: (() -> Unit)?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actionLabel != null && onAction != null) {
            Button(onClick = onAction, enabled = actionEnabled) {
                Text(actionLabel)
            }
        }
    }
}

// --- loading (IO) ---

private fun loadInstalled(): List<PkgEntry> {
    val statusPath = TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/var/lib/dpkg/status"
    val f = File(statusPath)
    if (!f.exists()) return emptyList()
    val list = ArrayList<PkgEntry>()
    var pkg: String? = null; var ver: String? = null; var desc: String? = null; var status: String? = null
    try {
        f.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                when {
                    line.startsWith("Package: ") -> pkg = line.substring(9).trim()
                    line.startsWith("Version: ") -> ver = line.substring(9).trim()
                    line.startsWith("Status: ") -> status = line.substring(8).trim()
                    line.startsWith("Description: ") -> desc = line.substring(13).trim()
                    line.isEmpty() -> {
                        if (pkg != null && status == "install ok installed") list.add(PkgEntry(pkg!!, ver, desc))
                        pkg = null; ver = null; desc = null; status = null
                    }
                }
            }
        }
        if (pkg != null && status == "install ok installed") list.add(PkgEntry(pkg!!, ver, desc))
    } catch (ignored: Exception) {
    }
    return list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}

private fun loadAvailable(context: android.content.Context): List<PkgEntry> {
    val list = ArrayList<PkgEntry>()
    try {
        context.assets.open("packages.txt").bufferedReader().useLines { lines ->
            lines.forEach { raw ->
                val line = raw.trim()
                if (line.isNotEmpty() && !line.contains("...") && !line.contains(" ")) {
                    list.add(PkgEntry(line, null, null))
                }
            }
        }
    } catch (ignored: Exception) {
    }
    return list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}
