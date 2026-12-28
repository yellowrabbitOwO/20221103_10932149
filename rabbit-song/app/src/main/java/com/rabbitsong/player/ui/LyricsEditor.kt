package com.rabbitsong.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rabbitsong.player.*
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

private val suggestions = listOf("原文", "羅馬拼音", "中文翻譯", "English", "日本語")

/** 先試 UTF-8，再試台灣常見的 Big5；UTF-16 依 BOM 判斷。 */
fun decodeText(bytes: ByteArray): String {
    if (bytes.size >= 2) {
        val head = (bytes[0].toInt() and 0xFF shl 8) or (bytes[1].toInt() and 0xFF)
        if (head == 0xFEFF || head == 0xFFFE) return String(bytes, Charsets.UTF_16)
    }
    for (name in listOf("UTF-8", "Big5")) try {
        return Charset.forName(name).newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
    }
    return String(bytes)
}

@Composable
fun LyricsEditor(player: PlayerUi, songId: String, onDismiss: () -> Unit) {
    // 編輯期間鎖定開啟時的那首歌，換歌也不會存錯
    val original = remember { Store.data.value.prefsOf(songId).lyrics }
    var tracks by remember { mutableStateOf(original.ifEmpty { listOf(LyricTrack("原文", "")) }) }
    var selected by remember { mutableIntStateOf(0) }
    var naming by remember { mutableStateOf<Boolean?>(null) } // true = 新增, false = 改名
    var syncing by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val track = tracks[selected]
    fun edit(f: (LyricTrack) -> LyricTrack) { tracks = tracks.mapIndexed { i, t -> if (i == selected) f(t) else t } }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) try {
            val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            edit { it.copy(text = decodeText(bytes).removePrefix("\uFEFF")) }
        } catch (e: Exception) {
            Store.messages.tryEmit("無法讀取歌詞檔：${e.message}")
        }
    }
    val result = tracks.filter { it.text.isNotBlank() }
    val close = { if (result != original) discarding = true else onDismiss() }

    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Ink) {
            if (syncing) SyncTool(player, songId, track, { syncing = false }) { text -> edit { it.copy(text = text) }; syncing = false }
            else Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.Default.Close, "關閉") }
                    Text("編輯歌詞", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Button({
                        Store.update { d -> d.withPrefs(songId) { it.copy(lyrics = result) } }
                        onDismiss()
                    }) { Text("儲存") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    tracks.forEachIndexed { i, t -> FilterChip(i == selected, { selected = i }, { Text(t.label) }) }
                    AssistChip({ naming = true }, { Text("新增語言") }, leadingIcon = { Icon(Icons.Default.Add, null) })
                }
                OutlinedTextField(
                    track.text, { text -> edit { it.copy(text = text) } },
                    Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp),
                    placeholder = { Text("貼上歌詞，一行一句。\n可用 LRC（[00:12.34]歌詞）、SRT 或純文字。\n\n只要其中一種語言有時間，其他語言貼純文字就會逐句對齊。") },
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ importer.launch(arrayOf("*/*")) }) { Text("匯入檔案") }
                    OutlinedButton({ syncing = true }, enabled = track.text.isNotBlank() && player.songId == songId) { Text("對時間") }
                    OutlinedButton({ naming = false }) { Text("改名") }
                    OutlinedButton({
                        tracks = tracks.filterIndexed { i, _ -> i != selected }.ifEmpty { listOf(LyricTrack("原文", "")) }
                        selected = 0
                    }) { Text("刪除此語言") }
                }
            }
        }
        naming?.let { adding ->
            val unused = suggestions.firstOrNull { s -> tracks.none { it.label == s } }.orEmpty()
            TextDialog(if (adding) "新增語言" else "語言名稱", if (adding) unused else track.label, "確定", { naming = null }) { name ->
                if (adding) { tracks = tracks + LyricTrack(name, ""); selected = tracks.lastIndex }
                else edit { it.copy(label = name) }
            }
        }
        if (discarding) ConfirmDialog("放棄修改？", "尚未儲存的歌詞會消失。", "放棄", { discarding = false }, onDismiss)
    }
}

/** 邊聽邊點，替每一句歌詞標上時間。 */
@Composable
private fun SyncTool(player: PlayerUi, songId: String, track: LyricTrack, onBack: () -> Unit, onDone: (String) -> Unit) {
    var lines by remember { mutableStateOf(Lyrics.parse(track.text)) }
    var next by remember { mutableIntStateOf(0) }
    val position by rememberPosition(player)
    val list = rememberLazyListState()
    val sameSong = player.songId == songId
    LaunchedEffect(next) { list.animateScrollToItem((next - 3).coerceAtLeast(0)) }
    androidx.activity.compose.BackHandler(onBack = onBack)

    Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Default.Close, "取消") }
            Text("對時間・${track.label}", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            // 沒對完也能先存，未標時間的句子會保留並排在前一句之後
            Button({ onDone(Lyrics.toLrc(fillGaps(lines))) }, enabled = lines.any { it.timeMs != null }) { Text("完成") }
        }
        Text(
            if (sameSong) "唱到標示的那句時按下按鈕。點任一句可以從那裡重新開始。" else "已經換到別首歌，請回到原本的歌再繼續。",
            Modifier.padding(vertical = 6.dp), color = Muted, fontSize = 13.sp,
        )
        LazyColumn(Modifier.weight(1f), list) {
            itemsIndexed(lines) { i, line ->
                Row(
                    Modifier.fillMaxWidth().background(if (i == next) PanelHigh else Ink)
                        .clickable { next = i; line.timeMs?.let { player.seekTo((it - 2000).coerceAtLeast(0)) } }.padding(10.dp),
                ) {
                    Text(line.timeMs?.let(::formatTime) ?: "--:--", Modifier.width(56.dp), color = Yellow, fontSize = 13.sp)
                    Text(line.text.ifBlank { "♪" }, color = if (i == next) Yellow else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            Text(formatTime(position), color = Muted)
            IconButton({ player.seekBy(-5) }) { Icon(Icons.Default.Replay5, "倒退 5 秒") }
            IconButton({ player.toggle() }) {
                Icon(if (player.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (player.playing) "暫停" else "播放")
            }
            TextButton({ next = (next - 1).coerceAtLeast(0) }) { Text("上一句") }
        }
        Button({
            val now = player.positionMs
            lines = lines.mapIndexed { i, l -> if (i == next) l.copy(timeMs = now) else l }
            next = (next + 1).coerceAtMost(lines.size)
        }, Modifier.fillMaxWidth().height(72.dp).padding(bottom = 12.dp), enabled = sameSong && next < lines.size) {
            Text(if (next < lines.size) "標記這一句" else "全部標記完成")
        }
    }
}

/** 解析時會捨棄沒有時間的行，因此未標記的句子接在前一句後面 10 毫秒，避免歌詞遺失。 */
fun fillGaps(lines: List<Lyrics.Line>): List<Lyrics.Line> {
    var last = 0L
    return lines.map { l ->
        val time = l.timeMs ?: (last + 10)
        last = time
        l.copy(timeMs = time)
    }
}
