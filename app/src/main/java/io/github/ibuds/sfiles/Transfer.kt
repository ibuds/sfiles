package io.github.ibuds.sfiles

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What the checks decided: each selected item with how to handle a name clash, plus files to leave out. */
class TransferPlan(val items: List<Pair<File, Clash>>, val skip: Set<File>)

private class Precheck(val intoSelf: Boolean, val tooLarge: List<File>, val need: Long, val free: Long, val clashes: List<File>)

/**
 * Runs before a copy or move starts, like Samsung My Files: refuses a folder copied into itself, warns about
 * files of 4 GB or more going to a FAT32 drive, checks free space, then asks what to do with each name that
 * already exists in [target] (replace, keep both or skip, optionally for all). Nothing is written until [onGo].
 */
@Composable
fun TransferChecks(files: List<File>, target: File, move: Boolean, onCancel: () -> Unit, onGo: (TransferPlan) -> Unit) {
    val verb = if (move) "move" else "copy"
    val check by produceState<Precheck?>(null) {
        value = withContext(Dispatchers.IO) {
            val sameVol = Fs.volumeOf(target).dir == files.firstOrNull()?.let { Fs.volumeOf(it).dir }
            val big = Fs.tooLargeFor(target, files)
            val sameDir = files.filter { it.parentFile?.absolutePath == target.absolutePath }
            Precheck(
                intoSelf = files.any { Fs.isInsideOrSelf(it, target) },
                tooLarge = big,
                // moving within one drive only renames, so it needs no space
                need = if (move && sameVol) 0L else files.sumOf { Fs.treeSize(it) } - big.sumOf { it.length() },
                free = Fs.freeSpace(target),
                clashes = files.filter { it !in sameDir && File(target, it.name).exists() },
            )
        }
    }
    var skipLarge by remember { mutableStateOf<Set<File>?>(null) }
    val decided = remember { mutableStateMapOf<File, Clash>() }
    var applyAll by remember { mutableStateOf(false) }

    val c = check
    if (c == null) {
        AppSheet(onCancel) {
            Row(Modifier.padding(bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                Spacer(Modifier.width(16.dp))
                Text("Preparing to $verb…", fontSize = 16.sp)
            }
        }
        return
    }
    if (c.intoSelf) {
        AppDialog(
            onDismissRequest = onCancel,
            title = { Text("Can't $verb here") },
            text = { Text("A folder can't be ${if (move) "moved" else "copied"} into itself.") },
            confirmButton = { TextButton(onCancel) { Text("OK") } },
        )
        return
    }
    if (c.tooLarge.isNotEmpty() && skipLarge == null) {
        val n = c.tooLarge.size
        val everything = c.tooLarge.size == files.sumOf { f -> if (f.isFile) 1 else f.walkTopDown().count { it.isFile } }
        AppDialog(
            onDismissRequest = onCancel,
            title = { Text(if (n == 1) "File too large" else "$n files too large") },
            text = {
                Column {
                    Text("${Fs.volumeOf(target).label} uses FAT32, which can't store files of 4 GB or more.")
                    Spacer(Modifier.height(12.dp))
                    c.tooLarge.take(4).forEach {
                        Text("${it.name}  ·  ${formatSize(it.length())}", color = Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (n > 4) Text("and ${n - 4} more", color = Muted, fontSize = 14.sp)
                }
            },
            dismissButton = { TextButton(onCancel) { Text("Cancel") } },
            confirmButton = {
                if (everything) TextButton(onCancel) { Text("OK") }
                else TextButton({ skipLarge = c.tooLarge.toSet() }) { Text("Skip ${if (n == 1) "it" else "them"}") }
            },
        )
        return
    }
    if (c.need > c.free) {
        AppDialog(
            onDismissRequest = onCancel,
            title = { Text("Not enough space") },
            text = { Text("This needs ${formatSize(c.need)}, but ${Fs.volumeOf(target).label} only has ${formatSize(c.free)} free.") },
            confirmButton = { TextButton(onCancel) { Text("OK") } },
        )
        return
    }
    val next = c.clashes.firstOrNull { it !in decided }
    if (next == null) {
        LaunchedEffect(Unit) {
            onGo(TransferPlan(files.map { it to (decided[it] ?: Clash.KeepBoth) }, skipLarge ?: emptySet()))
        }
        return
    }
    val left = c.clashes.count { it !in decided }
    val existing = File(target, next.name)
    val folder = next.isDirectory && existing.isDirectory
    val sameKind = next.isDirectory == existing.isDirectory
    fun pick(how: Clash) {
        if (applyAll) c.clashes.filter { it !in decided }.forEach { decided[it] = how } else decided[next] = how
    }
    AppSheet(onCancel) {
        Text(
            if (folder) "Folder \"${next.name}\" already exists" else "\"${next.name}\" already exists",
            fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text("in ${target.name.ifEmpty { Fs.volumeOf(target).label }}", color = Muted, fontSize = 14.sp)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Compare("Already there", existing, Modifier.weight(1f))
            Box(Modifier.padding(horizontal = 12.dp).width(1.dp).fillMaxHeight().background(Divider))
            Compare(if (move) "Moving" else "Copying", next, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        if (sameKind) ClashOption(if (folder) "Merge" else "Replace", if (folder) "Add its contents. Files with the same name are replaced." else "Overwrite the file in this folder.") { pick(Clash.Replace) }
        ClashOption("Keep both", "Save as \"${Fs.unique(target, next.name).name}\".") { pick(Clash.KeepBoth) }
        ClashOption("Skip", "Leave this one out.") { pick(Clash.Skip) }
        if (left > 1) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { applyAll = !applyAll }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(applyAll, { applyAll = it }, Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Text("Apply to all $left items", fontSize = 15.sp)
        }
        DialogButtonRow(null) { TextButton(onCancel) { Text("Cancel ${verb}") } }
    }
}

/** Size and date of one side of a name clash; the larger / newer value is bold so the difference stands out. */
@Composable
private fun Compare(label: String, f: File, modifier: Modifier) {
    val size by produceState<Long?>(null, f) { value = withContext(Dispatchers.IO) { Fs.treeSize(f) } }
    Column(modifier) {
        Text(label, fontSize = 13.sp, color = Muted)
        Spacer(Modifier.height(4.dp))
        Text(size?.let(::formatSize) ?: "…", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(formatDate(f.lastModified()), fontSize = 14.sp)
        if (f.isDirectory) {
            val n by produceState<Int?>(null, f) { value = withContext(Dispatchers.IO) { f.walkTopDown().count { it.isFile } } }
            Text(n?.let { if (it == 1) "1 file" else "$it files" } ?: "", fontSize = 14.sp, color = Muted)
        }
    }
}

@Composable
private fun ClashOption(title: String, sub: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 12.dp)) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(sub, fontSize = 14.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
