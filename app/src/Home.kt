@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// baş sahypa: täze taslama we saklananlar
@Composable
fun HomeScreen(newVideo: () -> Unit, newPhoto: () -> Unit, open: (String) -> Unit) {
    val ctx = LocalContext.current
    var projects by remember { mutableStateOf(listProjects(ctx)) }
    LaunchedEffect(Unit) { delay(800); projects = listProjects(ctx) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("TextWideo", style = MaterialTheme.typography.headlineMedium)
        Button(newVideo, Modifier.fillMaxWidth().height(72.dp)) { LineIcon(Ic.VIDEO); Spacer(Modifier.width(10.dp)); Text("Täze wideo") }
        FilledTonalButton(newPhoto, Modifier.fillMaxWidth().height(72.dp)) { LineIcon(Ic.PHOTO); Spacer(Modifier.width(10.dp)); Text("Täze foto (10 çenli)") }
        if (projects.isNotEmpty()) Text("Taslamalar", style = MaterialTheme.typography.titleMedium)
        projects.forEach { (key, name) ->
            Card({ open(key) }, Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f))
                    CircleIcon(Ic.TRASH, "Poz", Color(0xFFE5503C), 36.dp, onClick = { deleteProject(ctx, key); projects = listProjects(ctx) })
                }
            }
        }
    }
}
