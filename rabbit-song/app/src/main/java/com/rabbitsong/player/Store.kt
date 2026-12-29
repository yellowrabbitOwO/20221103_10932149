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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

class RabbitApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }
}

/** 整個 App 的持久化狀態：設定與群組、目前播放列表、播放位置各一個 JSON 檔。 */
object Store {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val state = MutableStateFlow(AppData())
    val data: StateFlow<AppData> = state
    val queue = MutableStateFlow(SavedQueue())
    val position = MutableStateFlow(SavedPosition())

    /** 要用 Snackbar 顯示給使用者看的訊息。 */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private var ready = false

    fun init(context: Context) {
        if (ready) return
        ready = true
        persist(context, "data", state, AppData.serializer())
        persist(context, "queue", queue, SavedQueue.serializer())
        persist(context, "position", position, SavedPosition.serializer())
    }

    /** 讀回上次的內容，之後每次改變都寫回檔案。 */
    @OptIn(FlowPreview::class)
    private fun <T> persist(context: Context, name: String, flow: MutableStateFlow<T>, serializer: KSerializer<T>) {
        val file = AtomicFile(File(context.filesDir, "$name.json"))
        try {
            flow.value = json.decodeFromString(serializer, String(file.readFully()))
        } catch (_: java.io.FileNotFoundException) {
            // 第一次啟動
        } catch (e: Exception) {
            Log.e("Store", "$name.json unreadable, keeping a copy", e)
            file.baseFile.renameTo(File(context.filesDir, "$name.broken.json"))
        }
        scope.launch {
            flow.drop(1).debounce(300).collect { write(file, json.encodeToString(serializer, it)) }
        }
    }

    private fun write(file: AtomicFile, value: String) {
        try {
            val out = file.startWrite()
            try {
                out.write(value.toByteArray())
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
