package io.github.ibuds.sfiles

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/**
 * Destination picker for copy and move. Drawn by the in-window sheet host like every dialog, so the
 * "Create folder" dialog it opens lands on top of it. [disabledIn] is the source folder of a move,
 * where "Move here" would do nothing.
 */
@Composable
fun FolderPicker(start: File, actionLabel: String, onDismiss: () -> Unit, disabledIn: File? = null, onPicked: (File) -> Unit) {
    var cur by remember { mutableStateOf(start) }
    var tick by remember { mutableIntStateOf(0) }
    var newFolder by remember { mutableStateOf(false) }
    val entries = remember(cur, tick) { Fs.list(cur, SortBy.Name, true, Kind.All) }

    AppSheet(onDismiss, plain = true) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).padding(top = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Select folder", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton({ newFolder = true }) { Icon(Icons.Outlined.CreateNewFolder, "Create folder") }
            }
            Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val curVol = Fs.volumeOf(cur)
                Fs.vols.forEach { v ->
                    Text(
                        v.label, fontSize = 15.sp,
                        modifier = Modifier.clip(CircleShape)
                            .background(if (v == curVol) Chip else Color.Transparent)
                            .clickable { cur = v.dir }.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
            Breadcrumb(cur, { cur = it ?: Fs.root }, Modifier.padding(horizontal = 20.dp), bg = Chip)
            LazyColumn(Modifier.weight(1f)) {
                if (entries.isEmpty()) item {
                    Text("Empty folder", color = Muted, modifier = Modifier.fillMaxWidth().padding(32.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                items(entries, key = { it.path }) { e ->
                    // files are shown for orientation but only folders can be opened
                    Box(Modifier.then(if (e.isDir) Modifier else Modifier.alpha(0.4f))) {
                        EntryRow(e, false, false, onClick = { if (e.isDir) cur = e.file }, onLongClick = {})
                    }
                }
            }
            Box(Modifier.padding(horizontal = 24.dp)) {
                val here = disabledIn != null && disabledIn.absolutePath == cur.absolutePath
                DialogButtonRow(
                    { TextButton(onDismiss) { Text("Cancel") } },
                    { TextButton({ onPicked(cur) }, enabled = !here) { Text(actionLabel) } },
                )
            }
        }
    }
    if (newFolder) {
        var name by remember { mutableStateOf("") }
        val bad = nameProblem(cur, name)
        AppDialog(
            onDismissRequest = { newFolder = false }, containerColor = Sheet,
            title = { Text("Create folder") },
            text = {
                AppTextField(
                    name, { name = it }, placeholder = "Folder name", autoFocus = true,
                    supporting = bad?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
                )
            },
            confirmButton = {
                TextButton({
                    val f = File(cur, name.trim())
                    if (f.mkdirs()) cur = f // open the new folder, ready to paste into
                    newFolder = false; tick++
                }, enabled = name.isNotBlank() && bad == null) { Text("Create") }
            },
            dismissButton = { TextButton({ newFolder = false }) { Text("Cancel") } },
        )
    }
}
