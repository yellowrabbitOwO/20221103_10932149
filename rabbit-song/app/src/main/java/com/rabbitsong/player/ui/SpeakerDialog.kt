package com.rabbitsong.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rabbitsong.player.SpeakerGuard
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun SpeakerDialog() {
    val context = LocalContext.current
    var volume by remember { mutableStateOf(SpeakerGuard.volume(context)) }
    // 用音量鍵調整時也要即時反映
    LaunchedEffect(Unit) { while (true) { volume = SpeakerGuard.volume(context); delay(200) } }
    AlertDialog(
        onDismissRequest = SpeakerGuard::cancel,
        icon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = Yellow) },
        title = { Text("要用手機喇叭播放嗎？") },
        text = {
            Column {
                Text("目前沒有使用藍牙或耳機，聲音會直接外放。")
                Spacer(Modifier.height(16.dp))
                Text("目前音量　${volume.label}", color = Yellow, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Slider(
                    volume.current.toFloat(),
                    { SpeakerGuard.setVolume(context, it.roundToInt()); volume = SpeakerGuard.volume(context) },
                    Modifier.semantics { contentDescription = "手機音量" },
                    valueRange = 0f..volume.max.toFloat(),
                )
            }
        },
        confirmButton = { TextButton(SpeakerGuard::approve) { Text("外放播放") } },
        dismissButton = { Button(SpeakerGuard::cancel) { Text("不要播放") } },
    )
}
