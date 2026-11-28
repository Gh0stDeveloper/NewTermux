package com.ghostnex.termux.app.activities

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.ghostnex.compose.MenuItemDivider
import com.ghostnex.termux.R
import com.ghostnex.compose.NewTermuxComposeTheme
import com.ghostnex.compose.outlinedMenuCard
import com.termux.shared.termux.TermuxConstants
import java.io.File

/**
 * In-app file browser + lightweight text editor, scoped to the Termux files
 * tree. Compose migration (Phase 2) of the former View-based screen.
 */
class FileManagerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NewTermuxComposeTheme(this) {
                FileManagerScreen(onExit = { finish() })
            }
        }
    }
}

private const val MAX_TEXT_SIZE = 512L * 1024 // 512 KB

private val TEXT_EXTENSIONS = setOf(
    "txt", "sh", "bash", "zsh", "py", "js", "ts", "java", "kt", "c", "cpp", "h",
    "md", "json", "xml", "yaml", "yml", "toml", "conf", "cfg", "ini", "properties",
    "env", "rc", "profile", "log", "csv", "html", "css", "rb", "go", "rs", "php",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun FileManagerScreen(onExit: () -> Unit) {
    val context = LocalContext.current
    // Option-menu labels, hoisted: they double as the `when` keys below.
    val actionEdit = stringResource(R.string.filemgr_action_edit)
    val actionShare = stringResource(R.string.filemgr_action_share)
    val actionCopyPath = stringResource(R.string.filemgr_action_copy_path)
    val actionDelete = stringResource(R.string.filemgr_action_delete)
    var currentDir by remember { mutableStateOf(File(TermuxConstants.TERMUX_HOME_DIR_PATH)) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val files = remember(currentDir, refreshKey) { listDir(currentDir) }

    // Dialog state
    var overflowOpen by remember { mutableStateOf(false) }
    var editorFile by remember { mutableStateOf<File?>(null) }
    var optionsFile by remember { mutableStateOf<File?>(null) }
    var deleteFile by remember { mutableStateOf<File?>(null) }
    var newFileDialog by remember { mutableStateOf(false) }
    var newFolderDialog by remember { mutableStateOf(false) }

    fun refresh() { refreshKey++ }

    fun navigateUpOrExit() {
        val parent = currentDir.parentFile
        val path = currentDir.absolutePath
        if (parent != null && path.startsWith(TermuxConstants.TERMUX_FILES_DIR_PATH) &&
            path != TermuxConstants.TERMUX_FILES_DIR_PATH
        ) {
            currentDir = parent
        } else {
            onExit()
        }
    }

    BackHandler { navigateUpOrExit() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.filemgr_title)) },
                navigationIcon = {
                    IconButton(onClick = { navigateUpOrExit() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.filemgr_up))
                    }
                },
                actions = {
                    IconButton(onClick = { overflowOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.filemgr_more))
                    }
                    DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }, modifier = Modifier.outlinedMenuCard()) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.filemgr_new_file)) }, onClick = { overflowOpen = false; newFileDialog = true })
                        MenuItemDivider()
                        DropdownMenuItem(text = { Text(stringResource(R.string.filemgr_new_folder)) }, onClick = { overflowOpen = false; newFolderDialog = true })
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Text(
                friendlyPath(currentDir.absolutePath),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            HorizontalDivider()
            if (files.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.filemgr_empty_folder), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(files, key = { it.absolutePath }) { file ->
                        FileRow(
                            file = file,
                            onClick = {
                                when {
                                    file.isDirectory -> currentDir = file
                                    isTextFile(file) -> editorFile = file
                                    else -> optionsFile = file
                                }
                            },
                            onLongClick = { optionsFile = file },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    // --- Text editor ---
    editorFile?.let { file ->
        if (file.length() > MAX_TEXT_SIZE) {
            Toast.makeText(context, context.getString(R.string.filemgr_too_large), Toast.LENGTH_SHORT).show()
            editorFile = null
        } else {
            TextEditorDialog(
                file = file,
                onDismiss = { editorFile = null },
                onSaved = { editorFile = null; Toast.makeText(context, context.getString(R.string.filemgr_saved), Toast.LENGTH_SHORT).show() },
                onError = { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() },
            )
        }
    }

    // --- File options ---
    optionsFile?.let { file ->
        val actions = buildList {
            if (isTextFile(file)) add(actionEdit)
            add(actionShare); add(actionCopyPath); add(actionDelete)
        }
        AlertDialog(
            onDismissRequest = { optionsFile = null },
            title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    actions.forEachIndexed { i, action ->
                        if (i > 0) MenuItemDivider()
                        DropdownMenuItem(text = { Text(action) }, onClick = {
                            optionsFile = null
                            when (action) {
                                actionEdit -> editorFile = file
                                actionShare -> shareFile(context, file)
                                actionCopyPath -> copyPath(context, file)
                                actionDelete -> deleteFile = file
                            }
                        })
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { optionsFile = null }) { Text(stringResource(R.string.filemgr_cancel)) } },
        )
    }

    // --- Delete confirmation ---
    deleteFile?.let { file ->
        AlertDialog(
            onDismissRequest = { deleteFile = null },
            title = { Text(stringResource(R.string.filemgr_delete_title)) },
            text = { Text(stringResource(R.string.filemgr_delete_message, file.name)) },
            confirmButton = {
                TextButton(onClick = {
                    val ok = deleteRecursive(file)
                    deleteFile = null
                    if (ok) { refresh(); Toast.makeText(context, context.getString(R.string.filemgr_deleted), Toast.LENGTH_SHORT).show() }
                    else Toast.makeText(context, context.getString(R.string.filemgr_delete_failed), Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.filemgr_action_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleteFile = null }) { Text(stringResource(R.string.filemgr_cancel)) } },
        )
    }

    // --- New file ---
    if (newFileDialog) {
        NameEntryDialog(
            title = stringResource(R.string.filemgr_new_file),
            hint = stringResource(R.string.filemgr_new_file_hint),
            onDismiss = { newFileDialog = false },
            onConfirm = { name ->
                newFileDialog = false
                val f = File(currentDir, name)
                try {
                    if (f.createNewFile()) refresh()
                    else Toast.makeText(context, context.getString(R.string.filemgr_file_exists), Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(context, context.getString(R.string.filemgr_error, e.message), Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    // --- New folder ---
    if (newFolderDialog) {
        NameEntryDialog(
            title = stringResource(R.string.filemgr_new_folder),
            hint = stringResource(R.string.filemgr_new_folder_hint),
            onDismiss = { newFolderDialog = false },
            onConfirm = { name ->
                newFolderDialog = false
                val f = File(currentDir, name)
                if (f.mkdir()) refresh()
                else Toast.makeText(context, context.getString(R.string.filemgr_create_folder_failed), Toast.LENGTH_SHORT).show()
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(file: File, onClick: () -> Unit, onLongClick: () -> Unit) {
    val isDir = file.isDirectory
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (isDir) "📁" else "📄", modifier = Modifier.padding(end = 12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (isDir) stringResource(R.string.filemgr_folder) else formatSize(file.length()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TextEditorDialog(
    file: File,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onError: (String) -> Unit,
) {
    var text by remember { mutableStateOf(readFile(file)) }
    val saveFailedFormat = stringResource(R.string.filemgr_save_failed)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    file.writeText(text)
                    onSaved()
                } catch (e: Exception) {
                    onError(saveFailedFormat.format(e.message))
                }
            }) { Text(stringResource(R.string.filemgr_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.filemgr_cancel)) } },
    )
}

@Composable
private fun NameEntryDialog(
    title: String,
    hint: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(hint) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (name.trim().isNotEmpty()) onConfirm(name.trim()) }) { Text(stringResource(R.string.filemgr_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.filemgr_cancel)) } },
    )
}

// --- helpers ---

private fun listDir(dir: File): List<File> {
    val entries = dir.listFiles() ?: return emptyList()
    return entries
        .filter { it.name != "." && it.name != ".." }
        .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
}

private fun isTextFile(file: File): Boolean {
    if (file.isDirectory) return false
    val name = file.name.lowercase()
    if (!name.contains(".")) {
        return name.startsWith(".") || name == "makefile" || name == "dockerfile"
    }
    val ext = name.substringAfterLast('.')
    return ext in TEXT_EXTENSIONS
}

private fun readFile(file: File): String = try {
    file.readText()
} catch (e: Exception) {
    ""
}

private fun deleteRecursive(f: File): Boolean {
    if (f.isDirectory) {
        f.listFiles()?.forEach { if (!deleteRecursive(it)) return false }
    }
    return f.delete()
}

private fun friendlyPath(path: String): String {
    val home = TermuxConstants.TERMUX_HOME_DIR_PATH
    return if (path.startsWith(home)) "~" + path.substring(home.length) else path
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / (1024.0 * 1024))
}

private fun shareFile(context: Context, file: File) {
    try {
        val uri: Uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, context.getString(R.string.filemgr_share_title, file.name)))
    } catch (e: Exception) {
        copyPath(context, file)
        Toast.makeText(context, context.getString(R.string.filemgr_share_unavailable), Toast.LENGTH_SHORT).show()
    }
}

private fun copyPath(context: Context, file: File) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("path", file.absolutePath))
    Toast.makeText(context, context.getString(R.string.filemgr_path_copied), Toast.LENGTH_SHORT).show()
}
