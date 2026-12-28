package com.rabbitsong.player

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.text.Collator
import java.util.Locale

/** 掃描指定的音樂資料夾（含所有子資料夾）。 */
object Library {
    private val extensions = setOf(
        "mp3", "m4a", "aac", "flac", "wav", "ogg", "oga", "opus", "mka", "amr", "3gp",
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    val scanning = MutableStateFlow(false)

    fun setFolder(context: Context, uri: Uri) {
        val resolver = context.contentResolver
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        resolver.persistedUriPermissions.filter { it.uri != uri }.forEach {
            resolver.releasePersistableUriPermission(it.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Store.update { it.copy(folderUri = uri.toString(), library = emptyList()) }
        rescan(context)
    }

    fun rescan(context: Context) {
        val app = context.applicationContext
        val folder = Store.data.value.folderUri ?: return
        val previous = job
        previous?.cancel()
        job = scope.launch {
            previous?.join()
            scanning.value = true
            try {
                val known = Store.data.value.library.associateBy { it.id }
                val found = list(app, Uri.parse(folder)) { ensureActive() }.map { s ->
                    known[s.id]?.takeIf { it.lastModified == s.lastModified && it.size == s.size } ?: s
                }
                val collator = Collator.getInstance(Locale.TAIWAN)
                val sorted = found.sortedWith { a, b -> collator.compare(a.fileName, b.fileName) }
                Store.update { it.copy(library = sorted) }
                // 標籤讀取較慢，分批補上，讓列表先出現
                sorted.filter { !it.tagsRead || it.hasArt == null }.chunked(25).forEach { chunk ->
                    val tagged = chunk.map { ensureActive(); readTags(app, it) }.associateBy { it.id }
                    Store.update { d -> d.copy(library = d.library.map { tagged[it.id] ?: it }) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Store.messages.tryEmit("無法讀取音樂資料夾，請重新選擇（${e.message}）")
            } finally {
                scanning.value = false
            }
        }
    }

    private fun list(context: Context, tree: Uri, checkActive: () -> Unit): List<Song> {
        val out = mutableListOf<Song>()
        val pending = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree) to ""))
        val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE,
        )
        while (pending.isNotEmpty()) {
            checkActive()
            val (dirId, path) = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId)
            val cursor = context.contentResolver.query(children, columns, null, null, null)
                ?: error("查詢失敗")
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2).orEmpty()
                    if (mime == Document.MIME_TYPE_DIR) {
                        pending += id to if (path.isEmpty()) name else "$path/$name"
                    } else if (isAudio(name, mime)) {
                        out += Song(
                            id = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(),
                            fileName = name, folder = path,
                            lastModified = c.getLong(3), size = c.getLong(4),
                        )
                    }
                }
            }
        }
        return out
    }

    fun isAudio(name: String, mime: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in extensions) return true
        return mime.startsWith("audio/") && "mpegurl" !in mime && "scpls" !in mime && "midi" !in mime
    }

    private fun readTags(context: Context, song: Song): Song = try {
        MediaMetadataRetriever().use { r ->
            r.setDataSource(context, Uri.parse(song.id))
            song.copy(
                artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                tagsRead = true,
                hasArt = r.embeddedPicture != null,
            )
        }
    } catch (_: Exception) {
        song.copy(tagsRead = true, hasArt = false)
    }
}
