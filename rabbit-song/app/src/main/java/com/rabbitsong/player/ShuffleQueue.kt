package com.rabbitsong.player

import kotlin.random.Random

/** 隨機順序的純邏輯。每個 IntArray 都是播放列表索引的排列。 */
object ShuffleQueue {
    /** 開始隨機播放：目前這首排第一，其餘打亂，確保一輪會播完整個列表。 */
    fun startingWith(current: Int, count: Int, random: Random = Random): IntArray =
        intArrayOf(current) + (0 until count).filter { it != current }.shuffled(random)

    /**
     * 播到一輪的最後一首時先排好下一輪：目前這首仍留在最後，其他重排。
     * 這樣播放器可以無縫預載下一首，而且不會連續播同一首。
     */
    fun nextCycleEndingWith(current: Int, count: Int, random: Random = Random): IntArray =
        (0 until count).filter { it != current }.shuffled(random).toIntArray() + current
}
