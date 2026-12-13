@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// baş sahypa: täze taslama we saklananlar
@Composable
fun HomeScreen(newVideo: () -> Unit, newPhoto: () -> Unit, open: (String) -> Unit) {
    val ctx = LocalContext.current
    var projects by remember { mutableStateOf(listProjects(ctx)) }
    var renaming by remember { mutableStateOf<ProjectInfo?>(null) }
    var input by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { delay(800); projects = listProjects(ctx) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("TextWideo", style = MaterialTheme.typography.headlineMedium)
        Button(newVideo, Modifier.fillMaxWidth().height(72.dp)) { LineIcon(Ic.VIDEO); Spacer(Modifier.width(10.dp)); Text("Täze wideo") }
        FilledTonalButton(newPhoto, Modifier.fillMaxWidth().height(72.dp)) { LineIcon(Ic.PHOTO); Spacer(Modifier.width(10.dp)); Text("Täze foto ($MAX_PHOTOS çenli)") }
        if (projects.isNotEmpty()) Text("Taslamalar  \u00B7  ${sizeText(projects.sumOf { it.size })}", style = MaterialTheme.typography.titleMedium)
        projects.forEach { p ->
            val thumb by produceState<Bitmap?>(null, p.thumb?.path, p.thumb?.lastModified()) {
                value = p.thumb?.let { f -> withContext(Dispatchers.IO) { BitmapFactory.decodeFile(f.path) } }
            }
            Card({ open(p.id) }, Modifier.fillMaxWidth()) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A2A30)), contentAlignment = Alignment.Center) {
                        thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            ?: LineIcon(Ic.VIDEO, Color(0xFF8A8A94))
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(p.name ?: p.date, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(if (p.name != null) "${p.date}  \u00B7  ${sizeText(p.size)}" else sizeText(p.size),
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF9A9AA4))
                    }
                    CircleIcon(Ic.PENCIL, "At ber", Color(0xFF5B6BC0), 36.dp, onClick = { input = p.name ?: ""; renaming = p })
                    CircleIcon(Ic.TRASH, "Poz", Color(0xFFE5503C), 36.dp, onClick = { deleteProject(ctx, p.id); projects = listProjects(ctx) })
                }
            }
        }
    }
    renaming?.let { p ->
        fun save() { renameProject(ctx, p.id, input); projects = listProjects(ctx); renaming = null }
        AlertDialog(onDismissRequest = { renaming = null },
            title = { Text("Taslamanyň ady") },
            text = { OutlinedTextField(input, { input = it.take(60) }, singleLine = true, label = { Text("At") }) },
            confirmButton = { TextButton({ save() }) { Text("Sakla") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Ýatyr") } })
    }
}
