package com.rabbitsong.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rabbitsong.player.*
import com.rabbitsong.player.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class Sheets { QUEUE, MODE, SPEED, VOLUME, COVER, GROUP, LYRICS, RENAME }

@Composable
fun rememberPosition(player: PlayerUi): State<Long> {
    val position = remember { mutableLongStateOf(player.positionMs) }
    LaunchedEffect(player.playing, player.songId) {
        while (isActive) {
            position.longValue = player.positionMs
            // 暫停時也要更新，拖曳或快轉後才會反映新位置
            delay(if (player.playing) 60 else 200)
        }
    }
    return position
}

@Composable
fun NowPlaying(player: PlayerUi, data: AppData, initialPage: Int = 0, onClose: () -> Unit) {
    val id = player.songId ?: return
    val song = data.library.find { it.id == id } ?: return
    val prefs = data.prefsOf(id)
    var panel by remember { mutableStateOf<Sheets?>(null) }
    val position by rememberPosition(player)
    val pager = rememberPagerState(initialPage) { 2 }
    val scope = rememberCoroutineScope()

    Column(
        // 吃掉點擊，避免穿透到後面的列表
        Modifier.fillMaxSize().background(Ink).pointerInput(Unit) { detectTapGestures { } }.systemBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Default.KeyboardArrowDown, "收合") }
            Row(Modifier.weight(1f), Arrangement.Center) {
                listOf("封面", "歌詞").forEachIndexed { i, label ->
                    TextButton({ scope.launch { pager.animateScrollToPage(i) } }) {
                        Text(label, color = if (pager.currentPage == i) Yellow else Muted)
                    }
                }
            }
            IconButton({ panel = Sheets.QUEUE }) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "播放列表") }
        }

        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
            if (page == 0) CoverPage(id, prefs, player.playing, data.ringVisualizer) { panel = Sheets.COVER }
            else LyricsPage(player, prefs, position) { panel = Sheets.LYRICS }
        }

        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(data.titleOf(song), fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (song.artist.isNotBlank()) Text(song.artist, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ panel = Sheets.RENAME }) { Icon(Icons.Default.Edit, "修改歌曲名稱", tint = Muted) }
        }

        SeekBar(player, position)

        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
            listOf(-30, -10, -5, 5, 10, 30).forEach { s ->
                Box(
                    Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(PanelHigh)
                        .clickable { player.seekBy(s) }
                        .semantics { contentDescription = if (s > 0) "快轉 $s 秒" else "倒退 ${-s} 秒" },
                    Alignment.Center,
                ) { Text(if (s > 0) "+$s" else "$s", fontSize = 14.sp) }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            Arrangement.SpaceEvenly, Alignment.CenterVertically,
        ) {
            ModeMenu(
                "播放順序", OrderSetting.entries, data.mode.order, { it.label }, ::orderIcon,
                if (data.mode.shuffle) Yellow else Muted,
            ) { o -> Store.update { it.copy(mode = it.mode.withOrder(o)) } }
            IconButton({ player.previous() }, Modifier.size(56.dp)) { Icon(Icons.Default.SkipPrevious, "上一首", Modifier.size(38.dp)) }
            FilledIconButton({ player.toggle() }, Modifier.size(72.dp)) {
                Icon(
                    if (player.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (player.playing) "暫停" else "播放", Modifier.size(40.dp),
                )
            }
            IconButton({ player.next() }, Modifier.size(56.dp)) { Icon(Icons.Default.SkipNext, "下一首", Modifier.size(38.dp)) }
            ModeMenu(
                "重複模式", RepeatSetting.entries, data.mode.repeat, { it.label }, ::repeatIcon, Yellow,
            ) { r -> Store.update { it.copy(mode = it.mode.copy(repeat = r)) } }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp), Arrangement.SpaceEvenly) {
            Tool(Icons.Default.Tune, "播放模式") { panel = Sheets.MODE }
            Tool(Icons.Default.Speed, formatSpeed(data.speed)) { panel = Sheets.SPEED }
            Tool(Icons.AutoMirrored.Filled.VolumeUp, formatGain(prefs.gainDb)) { panel = Sheets.VOLUME }
            Tool(Icons.Default.Image, "圖片") { panel = Sheets.COVER }
            Tool(Icons.Default.Lyrics, "歌詞") { panel = Sheets.LYRICS }
            Tool(Icons.AutoMirrored.Filled.PlaylistAdd, "群組") { panel = Sheets.GROUP }
        }
    }

    val dismiss = { panel = null }
    when (panel) {
        Sheets.QUEUE -> QueueSheet(player, data, dismiss)
        Sheets.MODE -> ModeSheet(data, dismiss)
        Sheets.SPEED -> SpeedSheet(data, dismiss)
        Sheets.VOLUME -> VolumeSheet(id, prefs, dismiss)
        Sheets.COVER -> CoverSheet(song, prefs, dismiss)
        Sheets.GROUP -> AddToGroupDialog(data, id, dismiss)
        Sheets.LYRICS -> LyricsEditor(player, id, dismiss)
        Sheets.RENAME -> TextDialog("歌曲名稱", data.titleOf(song), "儲存", dismiss) { name ->
            val original = song.fileName.substringBeforeLast('.')
            Store.update { d -> d.withPrefs(id) { it.copy(customTitle = name.takeIf { n -> n != original }) } }
        }
        null -> Unit
    }
}

private fun orderIcon(o: OrderSetting) = when (o) {
    OrderSetting.SEQUENTIAL -> R.drawable.ic_sequential
    OrderSetting.SHUFFLE_RENEW -> R.drawable.ic_shuffle
    OrderSetting.SHUFFLE_KEEP -> R.drawable.ic_shuffle_loop
}

/** 按一下跳出所有選項的按鈕，目前的選項會打勾。 */
@Composable
private fun <T> ModeMenu(
    title: String, options: List<T>, selected: T, label: (T) -> String, icon: (T) -> Int, tint: Color, onSelect: (T) -> Unit,
) = Box {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(painterResource(icon(selected)), "$title：${label(selected)}", tint = tint) }
    DropdownMenu(open, { open = false }, containerColor = PanelHigh) {
        Text(title, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = Muted, fontSize = 13.sp)
        options.forEach { option ->
            val color = if (option == selected) Yellow else MaterialTheme.colorScheme.onSurface
            DropdownMenuItem(
                { Text(label(option), color = color) },
                { open = false; onSelect(option) },
                leadingIcon = { Icon(painterResource(icon(option)), null, tint = color) },
                trailingIcon = { if (option == selected) Icon(Icons.Default.Check, "目前選項", tint = Yellow) },
            )
        }
    }
}

private fun repeatIcon(r: RepeatSetting) = when (r) {
    RepeatSetting.STOP_AFTER_ONE -> R.drawable.ic_stop_after_one
    RepeatSetting.REPEAT_ONE -> R.drawable.ic_repeat_one
    RepeatSetting.LIST_ONCE -> R.drawable.ic_list_once
    RepeatSetting.LIST_LOOP -> R.drawable.ic_repeat
}

private fun formatSpeed(v: Float) = String.format(Locale.ROOT, "%.2f", v).trimEnd('0').trimEnd('.') + "x"

@Composable
private fun Tool(icon: ImageVector, label: String, onClick: () -> Unit) = Column(
    Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Icon(icon, null, tint = Muted)
    Text(label, fontSize = 11.sp, color = Muted, maxLines = 1)
}

@Composable
private fun SeekBar(player: PlayerUi, position: Long) {
    val duration = player.durationMs.coerceAtLeast(1)
    val source = remember { MutableInteractionSource() }
    var target by remember(player.songId) { mutableStateOf<Float?>(null) }
    val shown = target ?: position.coerceAtMost(duration).toFloat()
    Column(Modifier.padding(horizontal = 20.dp)) {
        Slider(
            shown, { target = it },
            Modifier.semantics { contentDescription = "播放進度" },
            onValueChangeFinished = { target?.let { player.seekTo(it.toLong()) }; target = null },
            valueRange = 0f..duration.toFloat(), interactionSource = source, enabled = player.durationMs > 0,
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(bottom = 8.dp), Arrangement.SpaceBetween) {
            Text(formatTime(shown.toLong()), color = Muted, fontSize = 12.sp)
            Text(formatTime(player.durationMs), color = Muted, fontSize = 12.sp)
        }
    }
}

// ---- 封面與視覺化 ----

@Composable
private fun CoverPage(id: String, prefs: SongPrefs, playing: Boolean, ring: Boolean, onEditCover: () -> Unit) = Column(
    Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
        val side = minOf(maxWidth, maxHeight)
        if (ring) {
            Visualizer(playing, true, Modifier.size(side))
            CoverImage(id, prefs.cover, 1080, side, Modifier.size(side * 0.62f).clickable(onClickLabel = "更換圖片", onClick = onEditCover))
        } else {
            CoverImage(id, prefs.cover, 1080, 24.dp, Modifier.size(side * 0.94f).clickable(onClickLabel = "更換圖片", onClick = onEditCover))
        }
    }
    val toggle = Modifier.clickable(onClickLabel = "切換視覺化樣式") { Store.update { it.copy(ringVisualizer = !it.ringVisualizer) } }
    if (!ring) Visualizer(playing, false, Modifier.fillMaxWidth().height(84.dp).then(toggle).padding(vertical = 8.dp))
    else Text("環形視覺化・點此切換", toggle.padding(10.dp), color = Muted, fontSize = 12.sp)
}

@Composable
private fun Visualizer(playing: Boolean, ring: Boolean, modifier: Modifier) {
    val target = remember { FloatArray(Spectrum.BANDS) }
    val shown = remember { FloatArray(Spectrum.BANDS) }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(playing) {
        var changed = true
        // 暫停後等長條降到底就停止重繪，避免耗電
        while (isActive && (playing || changed)) withFrameNanos {
            Spectrum.read(target)
            changed = false
            for (i in shown.indices) {
                // 上升快、下降慢，看起來比較順
                val next = if (target[i] > shown[i]) shown[i] + (target[i] - shown[i]) * 0.6f else shown[i] * 0.88f
                val value = if (next < 0.002f) 0f else next
                if (value != shown[i]) { shown[i] = value; changed = true }
            }
            if (changed) frame = it
        }
    }
    Canvas(modifier) {
        frame // 讀取以觸發重繪
        if (ring) {
            val inner = size.minDimension * 0.33f
            val reach = size.minDimension * 0.16f
            val n = shown.size * 2
            repeat(n) { i ->
                // 左右對稱，低音在上方
                val v = shown[if (i < shown.size) i else n - 1 - i]
                val a = 2 * PI * i / n - PI / 2
                val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
                drawLine(
                    Yellow, center + dir * inner, center + dir * (inner + 4f + reach * v),
                    strokeWidth = size.minDimension * 0.012f, cap = StrokeCap.Round,
                )
            }
        } else {
            val step = size.width / shown.size
            shown.forEachIndexed { i, v ->
                val h = (size.height * v).coerceAtLeast(step * 0.3f)
                drawRoundRect(
                    Yellow, Offset(i * step + step * 0.18f, size.height - h), Size(step * 0.64f, h), CornerRadius(step * 0.3f),
                )
            }
        }
    }
}

// ---- 歌詞 ----

@Composable
private fun LyricsPage(player: PlayerUi, prefs: SongPrefs, position: Long, onEdit: () -> Unit) {
    val visible = remember(prefs.lyrics) { prefs.lyrics.filter { it.visible } }
    val rows = remember(visible) { Lyrics.merge(visible.map { it.text }) }
    val synced = rows.any { it.timeMs != null }
    Column(Modifier.fillMaxSize()) {
        if (prefs.lyrics.size > 1) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            prefs.lyrics.forEachIndexed { i, track ->
                FilterChip(track.visible, {
                    val id = player.songId ?: return@FilterChip
                    Store.update { d ->
                        d.withPrefs(id) { p ->
                            p.copy(lyrics = p.lyrics.mapIndexed { j, t -> if (i == j) t.copy(visible = !t.visible) else t })
                        }
                    }
                }, { Text(track.label) })
            }
        }
        if (rows.isEmpty()) {
            Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                Text(if (prefs.lyrics.isEmpty()) "還沒有歌詞" else "沒有可顯示的歌詞", color = Muted)
                Spacer(Modifier.height(12.dp))
                Button(onEdit) { Text(if (prefs.lyrics.isEmpty()) "添加歌詞" else "編輯歌詞") }
            }
            return
        }
        val current = if (synced) Lyrics.indexAt(rows, position) else -1
        val list = rememberLazyListState((current - 2).coerceAtLeast(0))
        val density = androidx.compose.ui.platform.LocalDensity.current
        LaunchedEffect(current) {
            if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem(current, with(density) { -110.dp.roundToPx() })
        }
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(vertical = 40.dp)) {
            itemsIndexed(rows) { i, row ->
                val active = !synced || i == current
                Column(
                    Modifier.fillMaxWidth()
                        .then(if (row.timeMs != null) Modifier.clickable { player.seekTo(row.timeMs) } else Modifier)
                        .padding(horizontal = 28.dp, vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val texts = row.texts.filterNot { it.isNullOrBlank() }
                    if (texts.isEmpty()) Text("♪", color = if (active) Yellow else Muted)
                    texts.forEachIndexed { j, text ->
                        Text(
                            text!!, textAlign = TextAlign.Center,
                            fontSize = if (j == 0) 20.sp else 15.sp,
                            lineHeight = if (j == 0) 28.sp else 22.sp,
                            fontWeight = if (j == 0 && active) FontWeight.Bold else FontWeight.Normal,
                            color = when {
                                active && j == 0 && synced -> Yellow
                                active -> MaterialTheme.colorScheme.onSurface
                                else -> Color(0xFF858178)
                            },
                        )
                    }
                }
            }
        }
    }
}

// ---- 設定面板 ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(12.dp))
            content()
        }
    }

@Composable
private fun ModeSheet(data: AppData, onDismiss: () -> Unit) = Sheet("播放模式", onDismiss) {
    @Composable
    fun option(label: String, selected: Boolean, onClick: () -> Unit) = Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically,
    ) { RadioButton(selected, onClick); Text(label) }

    Text("順序", color = Muted, fontSize = 13.sp)
    OrderSetting.entries.forEach { o ->
        option(o.label, data.mode.order == o) { Store.update { it.copy(mode = it.mode.withOrder(o)) } }
    }
    Spacer(Modifier.height(8.dp))
    Text("重複", color = Muted, fontSize = 13.sp)
    RepeatSetting.entries.forEach { r ->
        option(r.label, data.mode.repeat == r) { Store.update { it.copy(mode = it.mode.copy(repeat = r)) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedSheet(data: AppData, onDismiss: () -> Unit) = Sheet("播放速度　${formatSpeed(data.speed)}", onDismiss) {
    fun set(v: Float) = Store.update { it.copy(speed = (v * 20).roundToInt() / 20f) }
    Slider(data.speed, ::set, valueRange = 0.25f..3f, modifier = Modifier.semantics { contentDescription = "播放速度" })
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f).forEach { v ->
            FilterChip(abs(data.speed - v) < 0.01f, { set(v) }, { Text(formatSpeed(v)) })
        }
    }
}

@Composable
private fun VolumeSheet(id: String, prefs: SongPrefs, onDismiss: () -> Unit) =
    Sheet("這首歌的音量　${formatGain(prefs.gainDb)}", onDismiss) {
        fun set(v: Float) = Store.update { d -> d.withPrefs(id) { it.copy(gainDb = v.roundToInt().toFloat()) } }
        Text("只調整這一首，從任何群組播放都會套用。", color = Muted, fontSize = 13.sp)
        Slider(prefs.gainDb, ::set, valueRange = -20f..12f, modifier = Modifier.semantics { contentDescription = "音量增減" })
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            OutlinedButton({ set((prefs.gainDb - 1).coerceAtLeast(-20f)) }) { Text("－1") }
            TextButton({ set(0f) }) { Text("恢復原音量") }
            OutlinedButton({ set((prefs.gainDb + 1).coerceAtMost(12f)) }) { Text("＋1") }
        }
    }

private val swatches = listOf(
    0xFFFFC629, 0xFFFF8A3D, 0xFFE5484D, 0xFFE87BA8, 0xFF8E6BD8, 0xFF3E7BFA,
    0xFF2BB3C0, 0xFF3FA65B, 0xFF9AA63A, 0xFF8B5E3C, 0xFFF5F2EA, 0xFF3A3A3A,
).map { Color(it) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CoverSheet(song: Song, prefs: SongPrefs, onDismiss: () -> Unit) {
    val id = song.id
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hue by remember { mutableFloatStateOf(45f) }
    fun run(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
                onDismiss()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Store.messages.tryEmit("無法使用這張圖片：${e.message}")
                onDismiss()
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) run { Covers.setImage(context, id, uri) }
    }
    Sheet("歌曲圖片", onDismiss) {
        val appDefault = prefs.cover == Covers.APP_DEFAULT
        val custom = prefs.cover != null && !appDefault
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Text(if (custom) "更換圖片" else "上傳圖片")
            }
            if (!appDefault && song.hasArt != false) {
                OutlinedButton({ run { Covers.useAppDefault(context, id) } }) { Text("改用 App 預設圖片") }
            }
            if (appDefault && song.hasArt != false) {
                OutlinedButton({ run { Covers.remove(context, id) } }) { Text("改用歌曲內建圖片") }
            }
            if (custom) OutlinedButton({ run { Covers.remove(context, id) } }) { Text("刪除圖片") }
        }
        Spacer(Modifier.height(18.dp))
        Text("或使用純色", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            swatches.forEachIndexed { i, c ->
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(c).border(1.dp, Color(0x55FFFFFF), CircleShape)
                        .clickable { run { Covers.setColor(context, id, c.toArgb()) } }
                        .semantics { contentDescription = "純色 ${i + 1}" },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val custom = Color.hsv(hue, 0.75f, 0.95f)
            Slider(
                hue, { hue = it }, Modifier.weight(1f).semantics { contentDescription = "自訂色相" }, valueRange = 0f..360f,
                colors = SliderDefaults.colors(thumbColor = custom, activeTrackColor = custom),
            )
            Spacer(Modifier.width(12.dp))
            FilledTonalButton({ run { Covers.setColor(context, id, custom.toArgb()) } }) { Text("套用") }
        }
    }
}
