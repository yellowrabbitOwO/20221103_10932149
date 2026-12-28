package com.rabbitsong.player

import android.app.Application
import android.content.Context
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File

class RabbitApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }
}

/** 整個 App 的持久化狀態（單一 JSON 檔）。播放列表依企劃不儲存，因此不在這裡。 */
object Store {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val state = MutableStateFlow(AppData())
    val data: StateFlow<AppData> = state

    /** 要用 Snackbar 顯示給使用者看的訊息。 */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private var ready = false

    @OptIn(FlowPreview::class)
    fun init(context: Context) {
        if (ready) return
        ready = true
        val raw = File(context.filesDir, "data.json")
        val file = AtomicFile(raw)
        try {
            state.value = json.decodeFromString(String(file.readFully()))
        } catch (_: java.io.FileNotFoundException) {
            // 第一次啟動
        } catch (e: Exception) {
            Log.e("Store", "data.json unreadable, keeping a copy", e)
            raw.renameTo(File(context.filesDir, "data.broken.json"))
        }
        scope.launch {
            state.drop(1).debounce(300).collect { write(file, it) }
        }
    }

    private fun write(file: AtomicFile, value: AppData) {
        try {
            val out = file.startWrite()
            try {
                out.write(json.encodeToString(AppData.serializer(), value).toByteArray())
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        } catch (e: Exception) {
            Log.e("Store", "save failed", e)
            messages.tryEmit("設定儲存失敗：${e.message}")
        }
    }

    fun update(f: (AppData) -> AppData) = state.update(f)
}
