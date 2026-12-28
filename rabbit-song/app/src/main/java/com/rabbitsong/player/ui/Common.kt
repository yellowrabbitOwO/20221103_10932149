package com.rabbitsong.player.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rabbitsong.player.Covers
import com.rabbitsong.player.R
import java.util.Locale

val Yellow = Color(0xFFFFC629)
val Ink = Color(0xFF121212)
val Panel = Color(0xFF1E1E1E)
val PanelHigh = Color(0xFF2A2A2A)
val Muted = Color(0xFFB0ACA2)

private val colors = darkColorScheme(
    primary = Yellow, onPrimary = Ink, primaryContainer = Color(0xFF4A3900), onPrimaryContainer = Color(0xFFFFE08F),
    secondary = Yellow, onSecondary = Ink, secondaryContainer = Color(0xFF4A3900), onSecondaryContainer = Color(0xFFFFE08F),
    background = Ink, onBackground = Color(0xFFF5F2EA), surface = Ink, onSurface = Color(0xFFF5F2EA),
    surfaceVariant = PanelHigh, onSurfaceVariant = Muted, surfaceContainerLowest = Ink, surfaceContainerLow = Panel,
    surfaceContainer = Panel, surfaceContainerHigh = PanelHigh, surfaceContainerHighest = PanelHigh, outline = Color(0xFF6B675E),
)

@Composable
fun RabbitTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors) {
    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = Ink, content = content)
}

fun formatTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

fun formatGain(db: Float) = String.format(Locale.ROOT, "%+.0f dB", db).replace("+0 dB", "0 dB").replace("-0 dB", "0 dB")

@Composable
fun CoverImage(songId: String?, cover: String?, sizePx: Int, corner: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var image by remember(songId, cover) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(songId, cover) {
        image = songId?.let { Covers.load(context, it, cover, sizePx)?.asImageBitmap() }
    }
    Box(modifier.clip(RoundedCornerShape(corner)).background(PanelHigh), Alignment.Center) {
        val current = image
        if (current != null) Image(current, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Image(painterResource(R.drawable.logo_dark), null, Modifier.fillMaxSize())
    }
}

@Composable
fun TextDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = {
            TextButton({ onConfirm(text.trim()); onDismiss() }, enabled = text.isNotBlank()) { Text(confirm) }
        },
        dismissButton = { TextButton(onDismiss) { Text("取消") } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) =
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton({ onConfirm(); onDismiss() }) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("取消") } },
    )
