package com.rabbitsong.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** 避免忘了連藍牙時直接從手機喇叭放出聲音：外放前一定要先確認。只在主執行緒使用。 */
object SpeakerGuard {
    /** 有一次播放正在等使用者確認。 */
    val waiting = MutableStateFlow(false)

    /** 使用者同意外放。 */
    val approved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    var appVisible = false
    private var confirmed = false

    data class Volume(val current: Int, val max: Int) {
        val label get() = if (current == 0) "靜音" else "${current * 100 / max}%"
    }

    val music: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    private val internalTypes = setOf(
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_TELEPHONY, AudioDeviceInfo.TYPE_REMOTE_SUBMIX,
    )

    /** 現在播放音樂會不會從手機本身發聲；無法判斷時當作會。 */
    fun isSpeaker(context: Context): Boolean {
        val audio = context.getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 33) {
            val routed = audio.getAudioDevicesForAttributes(music)
            // 藍牙已連線但手動切回手機喇叭時，也會正確判斷為外放
            if (routed.isNotEmpty()) return routed.any { it.type in internalTypes }
        }
        return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).all { it.type in internalTypes }
    }

    /** 每次開始播放前呼叫。外放一律先擋下並詢問，不沿用之前的同意。 */
    fun mayStart(speaker: Boolean): Boolean {
        reset()
        waiting.value = speaker
        return !speaker
    }

    /** 播放中輸出裝置有變動時呼叫。只有這次播放已同意外放才能繼續。 */
    fun mayContinue(speaker: Boolean): Boolean = confirmed && speaker || mayStart(speaker)

    fun approve() {
        if (!waiting.value) return
        confirmed = true
        waiting.value = false
        approved.tryEmit(Unit)
    }

    fun cancel() { waiting.value = false }

    /** 輸出裝置改變，先前的同意作廢。 */
    fun reset() {
        confirmed = false
        waiting.value = false
    }

    fun volume(context: Context): Volume {
        val audio = context.getSystemService(AudioManager::class.java)
        return Volume(audio.getStreamVolume(AudioManager.STREAM_MUSIC), audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
    }

    fun setVolume(context: Context, value: Int) = try {
        context.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
    } catch (_: SecurityException) {
        // 勿擾模式可能禁止調整音量，畫面會繼續顯示實際值
    }
}
