package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.data.OxygenItem
import com.example.data.OxygenLibrary
import com.example.data.local.AiCharacterEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun OxygenImportDialog(
    initialKind: String,
    cast: List<AiCharacterEntity>,
    callback: Uri?,
    consumed: () -> Unit,
    save: suspend (List<OxygenItem>) -> Int,
    onClose: () -> Unit,
    onNewSave: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by rememberSaveable { mutableStateOf(initialKind) }
    var query by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var verifier by rememberSaveable { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf(emptyList<OxygenItem>()) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptyList<OxygenItem>()) }
    var drafts by remember { mutableStateOf(emptyList<OxygenItem>()) }
    var excluded by remember { mutableStateOf(emptySet<String>()) }
    val review = drafts.isNotEmpty()
    val world = drafts.any { it.universe }
    val chosen = drafts.filterNot { it.id in excluded }

    fun reviewItems(items: List<OxygenItem>) {
        verifier = null
        drafts = items.sortedByDescending { it.universe }
        excluded = emptySet()
        error = ""
    }

    fun runAction(message: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = message }
            finally { busy = false }
        }
    }

    LaunchedEffect(callback) {
        if (callback != null) {
            val proof = verifier
            consumed()
            if (!busy && !review) {
                verifier = null
                runAction("Transfer expired or unavailable. Start again from My Library.") {
                    reviewItems(OxygenLibrary.redeem(callback, checkNotNull(proof)))
                }
            }
        }
    }
    LaunchedEffect(kind, search, offset, refresh) {
        if (callback != null || review) return@LaunchedEffect
        loading = true
        results = emptyList()
        more = false
        error = ""
        try {
            val page = OxygenLibrary.browse(kind, search, offset)
            results = page.items
            more = page.more
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (!busy && !review) error = "Public library unavailable. Check your connection and retry."
        } finally { loading = false }
    }

    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().imePadding(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (review) "Review import" else "Oxygen Low’s Software",
                        Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") }
                }
                if (busy || loading && !review) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                if (!review) {
                    OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        val proof = OxygenLibrary.verifier()
                        verifier = proof
                        val url = OxygenLibrary.origin + "/ai-social/import?challenge=" + OxygenLibrary.challenge(proof)
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        catch (_: android.content.ActivityNotFoundException) { error = "Install a browser to sign in." }
                    }) { Text("My Library · Sign in through browser") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (type in listOf("character", "universe")) {
                            FilterChip(kind == type, onClick = {
                                kind = type
                                offset = 0
                                selected = emptyList()
                            }, enabled = !busy, label = { Text(if (type == "character") "Characters" else "Universes") })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(query, { query = it.take(120) }, Modifier.weight(1f),
                            singleLine = true, label = { Text("Public library") })
                        TextButton(enabled = !busy, onClick = { search = query.trim(); offset = 0; refresh++ }) {
                            Text("Search")
                        }
                    }
                    key(kind, offset, search) {
                        LazyColumn(Modifier.weight(1f)) {
                            if (!loading && results.isEmpty() && error.isEmpty()) item { Text("No results") }
                            items(results, key = { it.id }) { row ->
                                val checked = selected.any { it.id == row.id }
                                Row(Modifier.fillMaxWidth().toggleable(checked, enabled = !busy) {
                                    if (row.universe) {
                                        runAction("Could not load this universe. Try again.") {
                                            val items = OxygenLibrary.details(row.id)
                                            check(items.first().universe)
                                            check(items.first().id == row.id)
                                            reviewItems(items)
                                        }
                                    } else selected = if (checked) selected.filterNot { it.id == row.id } else selected + row
                                }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (row.image.isNotBlank()) AsyncImage(OxygenLibrary.origin + row.image,
                                        null, Modifier.size(56.dp).padding(end = 8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(row.name, style = MaterialTheme.typography.titleMedium)
                                        Text(row.author, color = MaterialTheme.colorScheme.primary)
                                        Text(row.bio.ifBlank { row.lore }, maxLines = 3)
                                    }
                                    if (row.universe) Text("Review") else Checkbox(checked, null)
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(enabled = !busy && offset > 0, onClick = { offset -= 20 }) { Text("Previous") }
                        if (selected.isNotEmpty()) Button(enabled = !busy, onClick = { reviewItems(selected) }) {
                            Text("Review (${selected.size})")
                        }
                        TextButton(enabled = !busy && more, onClick = { offset += 20 }) { Text("Next") }
                    }
                } else {
                    key(drafts.first().id) {
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                Text(if (world) "A new save will open with the selected cast. Your current timeline will be saved."
                                    else "Add independent copies to your current cast.")
                                Text("Imported text may be sent to AI providers during simulation. Private notes are excluded.",
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                            items(drafts, key = { it.id }) { row ->
                                val included = row.id !in excluded
                                fun edit(updated: OxygenItem) {
                                    drafts = drafts.map { if (it.id == row.id) updated else it }
                                }
                                HorizontalDivider()
                                if (!row.universe) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(included, enabled = !busy, onCheckedChange = {
                                            excluded = if (it) excluded - row.id else excluded + row.id
                                        })
                                        Text(row.name, Modifier.weight(1f))
                                    }
                                    if (included && ((!world && cast.any { it.name.equals(row.name, true) }) ||
                                        chosen.count { !it.universe && it.name.equals(row.name, true) } > 1)) {
                                        Text("Duplicate name. Each copy gets a unique handle.", color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                if (included) {
                                    if (row.author.isNotBlank()) Text("By ${row.author}", color = MaterialTheme.colorScheme.primary)
                                    OutlinedTextField(row.name, { edit(row.copy(name = it)) }, Modifier.fillMaxWidth(),
                                        enabled = !busy, label = { Text(if (row.universe) "New save title" else "Name") })
                                    if (!row.universe) OutlinedTextField(row.handle, { edit(row.copy(handle = it)) },
                                        Modifier.fillMaxWidth(), enabled = !busy, label = { Text("Handle") })
                                    OutlinedTextField(row.bio, { edit(row.copy(bio = it)) }, Modifier.fillMaxWidth(),
                                        enabled = !busy, label = { Text(if (row.universe) "Universe description" else "Bio") })
                                    OutlinedTextField(row.lore, { edit(row.copy(lore = it)) }, Modifier.fillMaxWidth(),
                                        enabled = !busy, maxLines = 6, label = { Text("Lore") })
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(enabled = !busy, onClick = { drafts = emptyList(); refresh++ }) { Text("Back") }
                        Button(enabled = !busy && chosen.isNotEmpty() && chosen.none { it.name.isBlank() }, onClick = {
                            runAction("Import failed. Check available storage and retry.") {
                                val missing = save(chosen)
                                Toast.makeText(context, if (missing == 0) "Import complete" else
                                    "Import complete · $missing portraits unavailable", Toast.LENGTH_LONG).show()
                                onClose()
                                if (world) onNewSave()
                            }
                        }) { Text(if (world) "Create new save" else "Import (${chosen.size})") }
                    }
                }
            }
        }
    }
}
