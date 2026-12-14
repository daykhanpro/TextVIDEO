package com.beehepbe.textwideo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// hemme ikonlar 24x24 meýdançada çyzyk bilen çyzylýar
object Ic {
    const val TEXT = "M5 7V5h14v2M12 5v14M9 19h6"
    const val MUSIC = "M9 18V6l10-2v12M9 18a3 2.5 0 1 1-6 0a3 2.5 0 1 1 6 0M19 16a3 2.5 0 1 1-6 0a3 2.5 0 1 1 6 0"
    const val CUT = "M8.5 7a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0M8.5 17a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0M8 8.5L20 17M8 15.5L20 7"
    const val TIMER = "M20 13a8 8 0 1 1-16 0a8 8 0 1 1 16 0M12 13V9M9 2h6"
    const val SIZE = "M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5"
    const val UNDO = "M9 5L4 10l5 5M4 10h10a6 6 0 0 1 6 6v2"
    const val REDO = "M15 5l5 5-5 5M20 10H10a6 6 0 0 0-6 6v2"
    const val FULL = "M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5"
    const val EXIT_FULL = "M9 4v5H4M20 9h-5V4M15 20v-5h5M4 15h5v5"
    const val TO_START = "M6 5v14M19 5l-10 7 10 7z"
    const val BACK5 = "M11 6l-7 6 7 6zM20 6l-7 6 7 6z"
    const val FWD5 = "M4 6l7 6-7 6zM13 6l7 6-7 6z"
    const val JUMP_START = "M4 5v14M20 12H8M13 7l-5 5 5 5"
    const val JUMP_END = "M20 5v14M4 12h12M11 7l5 5-5 5"
    const val MIC = "M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3zM5 11a7 7 0 0 0 14 0M12 18v3"
    const val PLAY = "M7 5l12 7-12 7z"
    const val PAUSE = "M8 5v14M16 5v14"
    const val PLAY_PAUSE = "M4 6l9 6-9 6zM17 6v12M21 6v12"
    const val CLOSE = "M6 6l12 12M18 6L6 18"
    const val CHECK = "M5 12.5l5 5L19 7"
    const val KEYBOARD = "M3 6h18v12H3zM7 10h.1M10.5 10h.1M14 10h.1M17 10h.1M8 14h8"
    const val PALETTE = "M12 3a9 9 0 1 0 0 18c2 0 2-1.5 1.5-2.5c-.5-1.5 0-2.5 1.5-2.5h2a4 4 0 0 0 4-4c0-5-4-9-9-9M7.5 11h.1M10 7.5h.1M15 7.5h.1"
    const val FONT = "M3 18L8 6l5 12M5 14h6M21 11v7M21 14.5a3 3.5 0 1 1-6 0a3 3.5 0 1 1 6 0"
    const val STYLE = "M4 7h10M18 7h2M4 17h4M12 17h8M18 7a2 2 0 1 1-4 0a2 2 0 1 1 4 0M12 17a2 2 0 1 1-4 0a2 2 0 1 1 4 0"
    const val ANIM = "M21 12a6 6 0 1 1-12 0a6 6 0 1 1 12 0M7 7a6 6 0 0 0 0 10M3 8.5a6 6 0 0 0 0 7"
    const val TRASH = "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5M14 11v5"
    const val PLUS = "M12 5v14M5 12h14"
    const val PENCIL = "M4 20l1-4L16 5l3 3L8 19zM14 7l3 3"
    const val COPY = "M9 9h11v11H9zM15 9V4H4v11h5"
    const val RESIZE = "M6 6l12 12M6 13V6h7M18 11v7h-7"
    const val VIDEO = "M3 6h12v12H3zM15 10l6-4v12l-6-4"
    const val FILTER = "M14 12a5 5 0 1 1-10 0a5 5 0 1 1 10 0M20 12a5 5 0 1 1-10 0a5 5 0 1 1 10 0"
    const val STICKER = "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0M9 10h.1M15 10h.1M8.5 14.5a4.5 4 0 0 0 7 0"
    const val PHOTO = "M3 5h18v14H3zM3 17l5-5 4 4 3-3 6 6M16 9h.1"
}

@Composable
fun LineIcon(d: String, tint: Color = Color.White, size: Dp = 22.dp) {
    val path = PathParser().parsePathString(d).toPath()
    Canvas(Modifier.size(size)) {
        val k = this.size.width / 24f
        scale(k, k, androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, tint, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

// tegelek ikon düwme
@Composable
fun CircleIcon(
    d: String, label: String, color: Color = Color(0xFF45454F), size: Dp = 44.dp,
    enabled: Boolean = true, selected: Boolean = false, onClick: (() -> Unit)? = null,
) {
    val c = if (enabled) color else Color(0xFF2E2E33)
    Box(Modifier.padding(4.dp).size(size)
        .shadow(8.dp, CircleShape, ambientColor = c, spotColor = c)
        .background(c, CircleShape)
        .border(if (selected) 2.dp else 1.dp, Color.White.copy(alpha = if (selected) 0.9f else 0.14f), CircleShape)
        .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClickLabel = label, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center) {
        LineIcon(d, if (enabled) Color.White else Color.Gray, size / 2)
    }
}
