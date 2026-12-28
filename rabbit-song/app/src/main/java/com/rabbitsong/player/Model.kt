package com.rabbitsong.player

import kotlinx.serialization.Serializable

/** 資料夾掃描出來的一首歌；[id] 就是檔案的 content URI。 */
@Serializable
data class Song(
    val id: String,
    val fileName: String,
    val folder: String = "",
    val artist: String = "",
    val durationMs: Long = 0,
    val lastModified: Long = 0,
    val size: Long = 0,
    val tagsRead: Boolean = false,
    /** 音檔有沒有內嵌封面；null 表示還沒檢查。 */
    val hasArt: Boolean? = null,
)

/** 某一種語言的歌詞，[text] 可以是 LRC、SRT 或沒有時間的純文字。 */
@Serializable
data class LyricTrack(val label: String, val text: String, val visible: Boolean = true)

/** 使用者對單首歌的設定，跟著歌走，不論從全部列表或哪個群組播放都適用。 */
@Serializable
data class SongPrefs(
    val customTitle: String? = null,
    val gainDb: Float = 0f,
    /** 圖檔名稱、[Covers.APP_DEFAULT]，或 null（用內嵌封面，沒有則用 App 預設圖片）。 */
    val cover: String? = null,
    val lyrics: List<LyricTrack> = emptyList(),
)

@Serializable
data class Group(val id: String, val name: String, val songIds: List<String> = emptyList())

@Serializable
enum class RepeatSetting(val label: String, val icon: Int) {
    STOP_AFTER_ONE("單首播放後停止", R.drawable.ic_stop_after_one),
    REPEAT_ONE("單首重複", R.drawable.ic_repeat_one),
    LIST_ONCE("單次播放列表", R.drawable.ic_list_once),
    LIST_LOOP("循環列表", R.drawable.ic_repeat),
}

@Serializable
enum class OrderSetting(val label: String, val icon: Int) {
    SEQUENTIAL("按順序播放", R.drawable.ic_sequential),
    SHUFFLE_RENEW("隨機播放（每輪重新排序）", R.drawable.ic_shuffle),
    SHUFFLE_KEEP("隨機播放（每輪回到排序頂端）", R.drawable.ic_shuffle_loop),
}

@Serializable
data class PlayMode(
    val shuffle: Boolean = false,
    val renewEachCycle: Boolean = true,
    val repeat: RepeatSetting = RepeatSetting.LIST_LOOP,
) {
    val order: OrderSetting
        get() = when {
            !shuffle -> OrderSetting.SEQUENTIAL
            renewEachCycle -> OrderSetting.SHUFFLE_RENEW
            else -> OrderSetting.SHUFFLE_KEEP
        }

    fun withOrder(o: OrderSetting) = when (o) {
        OrderSetting.SEQUENTIAL -> copy(shuffle = false)
        OrderSetting.SHUFFLE_RENEW -> copy(shuffle = true, renewEachCycle = true)
        OrderSetting.SHUFFLE_KEEP -> copy(shuffle = true, renewEachCycle = false)
    }

    fun nextOrder() = withOrder(OrderSetting.entries.after(order))
    fun nextRepeat() = copy(repeat = RepeatSetting.entries.after(repeat))
    private fun <T> List<T>.after(item: T) = this[(indexOf(item) + 1) % size]
}

@Serializable
data class AppData(
    val folderUri: String? = null,
    val library: List<Song> = emptyList(),
    val prefs: Map<String, SongPrefs> = emptyMap(),
    val groups: List<Group> = emptyList(),
    val mode: PlayMode = PlayMode(),
    val speed: Float = 1f,
    val ringVisualizer: Boolean = false,
) {
    fun prefsOf(id: String) = prefs[id] ?: SongPrefs()
    fun titleOf(song: Song) = prefs[song.id]?.customTitle ?: song.fileName.substringBeforeLast('.')
    fun withPrefs(id: String, f: (SongPrefs) -> SongPrefs) = copy(prefs = prefs + (id to f(prefsOf(id))))
    fun withGroup(id: String, f: (Group) -> Group) =
        copy(groups = groups.map { if (it.id == id) f(it) else it })
}
