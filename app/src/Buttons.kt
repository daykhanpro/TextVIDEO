@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp

// tegelek, ýumşak kölegeli ykjam düwme; nyşan Canvas bilen çyzylýar
@Composable
private fun RoundButton(color: Color, enabled: Boolean, label: String, onClick: () -> Unit, icon: DrawScope.() -> Unit) {
    val c = if (enabled) color else Color(0xFF3A3A3F)
    Box(Modifier.padding(6.dp).size(44.dp)
        .shadow(12.dp, CircleShape, ambientColor = c, spotColor = c)
        .background(c, CircleShape)
        .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
        .clickable(enabled = enabled, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(22.dp)) { icon() }
    }
}

private fun DrawScope.stroke(x1: Float, y1: Float, x2: Float, y2: Float) =
    drawLine(Color.White, Offset(size.width * x1, size.width * y1), Offset(size.width * x2, size.width * y2),
        2.5.dp.toPx(), StrokeCap.Round)

@Composable
internal fun BackButton(enabled: Boolean, onClick: () -> Unit) =
    RoundButton(Color(0xFF45454F), enabled, "Yza", onClick) {
        stroke(0.9f, 0.5f, 0.12f, 0.5f)
        stroke(0.12f, 0.5f, 0.45f, 0.17f)
        stroke(0.12f, 0.5f, 0.45f, 0.83f)
    }

@Composable
internal fun PencilButton(onClick: () -> Unit) =
    RoundButton(Color(0xFF45454F), true, "Sazla", onClick) {
        stroke(0.3f, 0.7f, 0.74f, 0.26f)
        stroke(0.62f, 0.14f, 0.86f, 0.38f)
        stroke(0.12f, 0.88f, 0.3f, 0.7f)
    }

@Composable
internal fun ExportButton(enabled: Boolean, onClick: () -> Unit) =
    RoundButton(Color(0xFF7C5CFF), enabled, "Eksport", onClick) {
        // ýokaryk ok
        stroke(0.5f, 0.08f, 0.5f, 0.64f)
        stroke(0.5f, 0.08f, 0.28f, 0.3f)
        stroke(0.5f, 0.08f, 0.72f, 0.3f)
        // gap
        stroke(0.12f, 0.56f, 0.12f, 0.92f)
        stroke(0.12f, 0.92f, 0.88f, 0.92f)
        stroke(0.88f, 0.92f, 0.88f, 0.56f)
    }

@Composable
fun Swatches(selected: Int, pick: (Int) -> Unit) {
    val presets = listOf(
        0xFFFFFFFF, 0xFFFFEB3B, 0xFFE91E63, 0xFF2196F3, 0xFF4CAF50, 0xFFFF9800, 0xFF9C27B0, 0xFF000000,
        0xFFF44336, 0xFFFF5722, 0xFFFFC107, 0xFFCDDC39, 0xFF8BC34A, 0xFF009688, 0xFF00BCD4, 0xFF03A9F4,
        0xFF3F51B5, 0xFF673AB7, 0xFFFF80AB, 0xFF795548, 0xFF9E9E9E, 0xFF607D8B, 0xFF7CFC00, 0xFFFFD700,
    )
    fun toHsv(c: Int): Triple<Float, Float, Float> {
        val a = FloatArray(3)
        android.graphics.Color.colorToHSV(c, a)
        return Triple(a[0], a[1], a[2])
    }
    fun argb(h: Float, s: Float, v: Float) = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v))
    fun hexOf(c: Int) = "%06X".format(c and 0xFFFFFF)

    var open by remember { mutableStateOf(false) }
    val start = if (selected == 0) Triple(0f, 0f, 1f) else toHsv(selected)
    var h by remember { mutableFloatStateOf(start.first) }
    var s by remember { mutableFloatStateOf(start.second) }
    var v by remember { mutableFloatStateOf(start.third) }
    var hex by remember { mutableStateOf(if (selected == 0) "FFFFFF" else hexOf(selected)) }
    fun apply(nh: Float, ns: Float, nv: Float) {
        h = nh; s = ns; v = nv
        val c = argb(nh, ns, nv)
        hex = hexOf(c)
        pick(c)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEach { p ->
            val on = selected == p.toInt()
            Box(Modifier.size(36.dp).background(Color(p), CircleShape)
                .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                .clickable {
                    val t = toHsv(p.toInt())
                    h = t.first; s = t.second; v = t.third; hex = hexOf(p.toInt())
                    pick(p.toInt())
                })
        }
        // islendik reňk: ýaýdan reňkli düwme
        val custom = selected != 0 && presets.none { it.toInt() == selected }
        Box(Modifier.size(36.dp)
            .background(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)), CircleShape)
            .border(if (custom || open) 3.dp else 1.dp, if (custom || open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
            .clickable { open = !open }, contentAlignment = Alignment.Center) {
            LineIcon(Ic.PLUS, Color.White, 18.dp)
        }
    }
    if (open) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Reňk (hue)", style = MaterialTheme.typography.labelSmall)
        Slider(h, { apply(it, if (s < 0.05f) 1f else s, if (v < 0.05f) 1f else v) }, valueRange = 0f..360f)
        Text("Doýgunlyk", style = MaterialTheme.typography.labelSmall)
        Slider(s, { apply(h, it, v) }, valueRange = 0f..1f)
        Text("Ýagtylyk", style = MaterialTheme.typography.labelSmall)
        Slider(v, { apply(h, s, it) }, valueRange = 0f..1f)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(36.dp).background(Color(argb(h, s, v)), CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
            OutlinedTextField(hex, { t ->
                val clean = t.removePrefix("#").uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                hex = clean
                if (clean.length == 6) {
                    val c = (0xFF000000 or clean.toLong(16)).toInt()
                    val t2 = toHsv(c)
                    h = t2.first; s = t2.second; v = t2.third
                    pick(c)
                }
            }, Modifier.width(150.dp), singleLine = true, prefix = { Text("#") }, label = { Text("Hex") })
        }
    }
}
