package com.rabbitsong.player.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rabbitsong.player.*
import com.rabbitsong.player.R
import java.util.UUID

@Composable
fun RabbitAppScreen(player: PlayerUi) {
    val data by Store.data.collectAsStateWithLifecycle()
    val scanning by Library.scanning.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { Store.messages.collect { snackbar.showSnackbar(it) } }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var nowPlaying by rememberSaveable { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    val group = data.groups.find { it.id == openGroup }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { if (!nowPlaying) SnackbarHost(snackbar) },
            bottomBar = {
                Column {
                    MiniPlayer(player, data, { showQueue = true }) { nowPlaying = true }
                    NavigationBar(containerColor = Panel) {
                        NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.LibraryMusic, null) }, label = { Text("全部列表") })
                        NavigationBarItem(tab == 1, { tab = 1; openGroup = null }, { Icon(Icons.Default.Folder, null) }, label = { Text("群組") })
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
                when {
                    tab == 0 -> AllSongs(player, data, scanning)
                    group != null -> GroupDetail(player, data, group) { openGroup = null }
                    else -> Groups(data) { openGroup = it }
                }
            }
        }
        AnimatedVisibility(
            nowPlaying && player.songId != null,
            enter = slideInVertically { it }, exit = slideOutVertically { it },
        ) {
            BackHandler { nowPlaying = false }
            Box {
                NowPlaying(player, data) { nowPlaying = false }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
            }
        }
        val askSpeaker by SpeakerGuard.waiting.collectAsStateWithLifecycle()
        if (askSpeaker) SpeakerDialog()
        // 從通知欄按播放時要靠通知來確認，所以第一次播放時請求權限
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        val hasSong = player.songId != null
        LaunchedEffect(hasSong) {
            if (hasSong && Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (showQueue) QueueSheet(player, data) { showQueue = false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AllSongs(player: PlayerUi, data: AppData, scanning: Boolean) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) Library.setFolder(context, uri)
    }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var addTo by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                if (searching) TextField(
                    query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("搜尋歌曲") },
                    colors = TextFieldDefaults.colors(focusedContainerColor = Ink, unfocusedContainerColor = Ink),
                ) else Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.logo_dark), null, Modifier.size(44.dp))
                    Text("兔之歌", fontWeight = FontWeight.Bold, color = Yellow)
                }
            },
            actions = {
                if (data.folderUri != null) {
                    IconButton({ searching = !searching; query = "" }) {
                        Icon(if (searching) Icons.Default.Close else Icons.Default.Search, if (searching) "結束搜尋" else "搜尋")
                    }
                    IconButton({ Library.rescan(context) }, enabled = !scanning) { Icon(Icons.Default.Refresh, "重新掃描") }
                    IconButton({ picker.launch(null) }) { Icon(Icons.Default.FolderOpen, "更換音樂資料夾") }
                }
            },
        )
        if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        val songs = remember(data.library, data.prefs, query) {
            if (query.isBlank()) data.library
            else data.library.filter { data.titleOf(it).contains(query, true) || it.artist.contains(query, true) }
        }
        when {
            data.folderUri == null -> Empty("先選一個音樂資料夾，兔兔會把裡面（包含子資料夾）的歌都找出來。") {
                Button({ picker.launch(null) }) { Text("選擇音樂資料夾") }
            }
            data.library.isEmpty() && !scanning -> Empty("這個資料夾裡沒有找到音樂檔案。") {
                Button({ picker.launch(null) }) { Text("換一個資料夾") }
            }
            songs.isEmpty() && query.isNotBlank() -> Empty("沒有符合「$query」的歌曲。")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Text("${songs.size} 首歌", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Muted, fontSize = 13.sp)
                }
                items(songs, { it.id }) { song ->
                    // 從搜尋結果點歌時，仍以完整的全部列表作為播放列表
                    SongRow(song, data, player.songId == song.id, { player.play(data.library.map { it.id }, song.id) }) {
                        IconButton({ addTo = song.id }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "加入群組", tint = Muted) }
                    }
                }
            }
        }
    }
    addTo?.let { id -> AddToGroupDialog(data, id) { addTo = null } }
}

@Composable
private fun Empty(text: String, action: @Composable () -> Unit = {}) = Column(
    Modifier.fillMaxSize().padding(40.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Image(painterResource(R.drawable.logo_dark), null, Modifier.size(150.dp))
    Text(text, textAlign = TextAlign.Center, color = Muted, lineHeight = 24.sp)
    Spacer(Modifier.height(20.dp))
    action()
}

@Composable
fun SongRow(song: Song, data: AppData, current: Boolean, onClick: () -> Unit, trailing: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    CoverImage(song.id, data.prefsOf(song.id).cover, 160, 8.dp, Modifier.size(48.dp))
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
        Text(
            data.titleOf(song), maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (current) Yellow else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
        )
        val details = listOfNotNull(
            song.durationMs.takeIf { it > 0 }?.let(::formatTime),
            song.artist.ifBlank { null } ?: song.folder.ifBlank { null },
        )
        if (details.isNotEmpty()) Text(
            details.joinToString("・"), color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    trailing()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Groups(data: AppData, onOpen: (String) -> Unit) {
    var creating by remember { mutableStateOf(false) }
    val known = remember(data.library) { data.library.mapTo(HashSet()) { it.id } }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("群組", fontWeight = FontWeight.Bold) },
            actions = { IconButton({ creating = true }) { Icon(Icons.Default.Add, "建立群組") } },
        )
        if (data.groups.isEmpty()) Empty("把多首歌放在一起，方便管理。") {
            Button({ creating = true }) { Text("建立群組") }
        } else LazyColumn(Modifier.fillMaxSize()) {
            items(data.groups, { it.id }) { g ->
                val songs = g.songIds.filter { it in known }
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(g.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverImage(songs.firstOrNull(), songs.firstOrNull()?.let { data.prefsOf(it).cover }, 160, 8.dp, Modifier.size(56.dp))
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(g.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${songs.size} 首歌", color = Muted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    if (creating) TextDialog("建立群組", "", "建立", { creating = false }) { name ->
        val g = Group(UUID.randomUUID().toString(), name)
        Store.update { it.copy(groups = it.groups + g) }
        onOpen(g.id)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupDetail(player: PlayerUi, data: AppData, group: Group, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val byId = remember(data.library) { data.library.associateBy { it.id } }
    val songs = group.songIds.mapNotNull { byId[it] }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            actions = {
                Button(
                    { player.playAll(songs.map { it.id }, data.mode.shuffle) }, enabled = songs.isNotEmpty(),
                    contentPadding = PaddingValues(start = 10.dp, end = 14.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, null)
                    Text("播放群組")
                }
                IconButton({ adding = true }) { Icon(Icons.Default.Add, "新增歌曲") }
                IconButton({ renaming = true }) { Icon(Icons.Default.Edit, "重新命名") }
                IconButton({ deleting = true }) { Icon(Icons.Default.Delete, "刪除群組") }
            },
        )
        if (songs.isEmpty()) Empty("這個群組還沒有歌。") { Button({ adding = true }) { Text("新增歌曲") } }
        else LazyColumn(Modifier.fillMaxSize()) {
            items(songs, { it.id }) { song ->
                SongRow(song, data, player.songId == song.id, { player.play(songs.map { it.id }, song.id) }) {
                    IconButton({ Store.update { d -> d.withGroup(group.id) { it.copy(songIds = it.songIds - song.id) } } }) {
                        Icon(Icons.Default.RemoveCircleOutline, "移出群組", tint = Muted)
                    }
                }
            }
        }
    }
    if (adding) SongPicker(data, group) { adding = false }
    if (renaming) TextDialog("重新命名", group.name, "儲存", { renaming = false }) { name ->
        Store.update { d -> d.withGroup(group.id) { it.copy(name = name) } }
    }
    if (deleting) ConfirmDialog("刪除「${group.name}」？", "只會刪除群組，歌曲檔案不受影響。", "刪除", { deleting = false }) {
        Store.update { d -> d.copy(groups = d.groups.filter { it.id != group.id }) }
        onBack()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SongPicker(data: AppData, group: Group, onDismiss: () -> Unit) {
    val candidates = remember { data.library.filter { it.id !in group.songIds } }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var query by remember { mutableStateOf("") }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("搜尋歌曲") })
            Spacer(Modifier.width(12.dp))
            Button({
                Store.update { d ->
                    // 依全部列表的順序加入
                    d.withGroup(group.id) { g -> g.copy(songIds = (g.songIds + candidates.map { it.id }.filter { it in picked }).distinct()) }
                }
                onDismiss()
            }, enabled = picked.isNotEmpty()) { Text("加入 ${picked.size}") }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            val shown = candidates.filter { data.titleOf(it).contains(query, true) || it.artist.contains(query, true) }
            if (shown.isEmpty()) item { Text("沒有可加入的歌曲", Modifier.padding(24.dp), color = Muted) }
            items(shown, { it.id }) { song ->
                val toggle = { picked = if (song.id in picked) picked - song.id else picked + song.id }
                SongRow(song, data, false, toggle) { Checkbox(song.id in picked, { toggle() }) }
            }
        }
    }
}

@Composable
fun AddToGroupDialog(data: AppData, songId: String, onDismiss: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    if (creating) TextDialog("建立群組並加入", "", "建立", onDismiss) { name ->
        Store.update { it.copy(groups = it.groups + Group(UUID.randomUUID().toString(), name, listOf(songId))) }
    } else AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("加入群組") },
        text = {
            LazyColumn {
                items(data.groups, { it.id }) { g ->
                    val inside = songId in g.songIds
                    val toggle = {
                        Store.update { d ->
                            d.withGroup(g.id) { it.copy(songIds = if (inside) it.songIds - songId else (it.songIds + songId).distinct()) }
                        }
                    }
                    Row(Modifier.fillMaxWidth().clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(inside, { toggle() })
                        Text(g.name)
                    }
                }
                item { TextButton({ creating = true }) { Text("＋ 建立新群組") } }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("完成") } },
    )
}

@Composable
private fun MiniPlayer(player: PlayerUi, data: AppData, onQueue: () -> Unit, onOpen: () -> Unit) {
    val id = player.songId ?: return
    val song = data.library.find { it.id == id } ?: return
    Row(
        Modifier.fillMaxWidth().background(PanelHigh).clickable(onClickLabel = "開啟播放畫面", onClick = onOpen).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(id, data.prefsOf(id).cover, 160, 8.dp, Modifier.size(44.dp))
        Text(data.titleOf(song), Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton({ player.toggle() }) {
            Icon(if (player.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (player.playing) "暫停" else "播放", tint = Yellow)
        }
        IconButton({ player.next() }) { Icon(Icons.Default.SkipNext, "下一首") }
        IconButton(onQueue) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "播放列表") }
    }
}

/** 目前的播放列表，依實際播放順序排列；打開時直接捲到正在播放的歌。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(player: PlayerUi, data: AppData, onDismiss: () -> Unit) {
    val byId = remember(data.library) { data.library.associateBy { it.id } }
    val current = player.queue.indexOfFirst { it.index == player.index }
    val list = rememberLazyListState((current - 1).coerceAtLeast(0))
    ModalBottomSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("目前播放列表", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(
                if (player.queue.isEmpty()) "目前沒有歌曲"
                else "第 ${current + 1} 首，共 ${player.queue.size} 首・${data.mode.order.label}・${data.mode.repeat.label}",
                color = Muted, fontSize = 13.sp,
            )
        }
        LazyColumn(state = list) {
            itemsIndexed(player.queue) { i, entry ->
                val song = byId[entry.songId] ?: return@itemsIndexed
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(44.dp).padding(start = 12.dp), Alignment.Center) {
                        if (i == current) Icon(Icons.Default.GraphicEq, "正在播放", tint = Yellow)
                        else Text("${i + 1}", color = Muted, fontSize = 13.sp)
                    }
                    SongRow(song, data, i == current, { player.jumpTo(entry.index) }) {
                        IconButton({ player.removeFromQueue(entry.index) }) { Icon(Icons.Default.Close, "從播放列表移除", tint = Muted) }
                    }
                }
            }
        }
    }
}
