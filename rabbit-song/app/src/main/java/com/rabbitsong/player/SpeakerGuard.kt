package com.rabbitsong.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** 避免忘了連藍牙時直接從手機喇叭放出聲音：外放前一定要先確認。只在主執行緒使用。 */
object SpeakerGuard {
    /** 停止播放超過這段時間後，下次外放要重新確認。 */
    const val VALID_AFTER_PAUSE_MS = 10 * 60_000L

    /** 有一次播放正在等使用者確認。 */
    val waiting = MutableStateFlow(false)

    /** 使用者同意外放。 */
    val approved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    var appVisible = false
    private var confirmed = false
    private var stoppedAt = 0L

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

    /** 開始播放前呼叫。回傳 false 表示先不要播，等待確認。 */
    fun mayPlay(speaker: Boolean, now: Long = SystemClock.elapsedRealtime()): Boolean {
        if (!speaker) {
            reset()
            return true
        }
        if (confirmed && (stoppedAt == Long.MAX_VALUE || now - stoppedAt < VALID_AFTER_PAUSE_MS)) return true
        confirmed = false
        waiting.value = true
        return false
    }

    /** 播放期間同意不會過期。 */
    fun onStarted() { stoppedAt = Long.MAX_VALUE }

    fun onStopped(now: Long = SystemClock.elapsedRealtime()) { stoppedAt = now }

    fun approve() {
        if (!waiting.value) return
        confirmed = true
        stoppedAt = SystemClock.elapsedRealtime()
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
