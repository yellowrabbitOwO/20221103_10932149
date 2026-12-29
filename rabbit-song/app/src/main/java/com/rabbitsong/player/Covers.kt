package com.rabbitsong.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max

/** 歌曲圖片：上傳的圖片與純色都存成 App 內的圖檔，通知欄與畫面共用同一份。 */
object Covers {
    private const val MAX_SIZE = 1080

    /** 存在 [SongPrefs.cover] 的特殊值：即使音檔有內嵌封面也用 App 預設圖片。 */
    const val APP_DEFAULT = "app-default"
    private val none = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private val cache = object : LruCache<String, Bitmap>(48 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = max(1, value.byteCount / 1024)
    }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(3)

    fun file(context: Context, name: String) = File(File(context.filesDir, "covers").apply { mkdirs() }, name)

    suspend fun setImage(context: Context, songId: String, source: Uri) = withContext(io) {
        val bitmap = ImageDecoder.decodeBitmap(
            ImageDecoder.createSource(context.contentResolver, source)
        ) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = MAX_SIZE.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1) decoder.setTargetSize(
                max(1, (info.size.width * scale).toInt()), max(1, (info.size.height * scale).toInt()),
            )
        }
        save(context, songId, bitmap)
    }

    suspend fun setColor(context: Context, songId: String, argb: Int) = withContext(io) {
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(argb) }
        save(context, songId, bitmap)
    }

    suspend fun useAppDefault(context: Context, songId: String) =
        withContext(io) { replace(context, songId, APP_DEFAULT) }

    /** 通知欄用的圖片位置；null 表示交給播放器讀取內嵌封面。 */
    fun artworkUri(context: Context, song: Song, cover: String?): Uri? = when {
        cover != null && cover != APP_DEFAULT -> Uri.fromFile(file(context, cover))
        cover == APP_DEFAULT || song.hasArt == false ->
            Uri.parse("android.resource://${context.packageName}/drawable/default_cover")
        else -> null
    }

    /** App 預設圖片（res/drawable-nodpi/default_cover.png）。 */
    fun appDefault(context: Context, size: Int): Bitmap {
        val key = "$APP_DEFAULT@$size"
        return cache.get(key) ?: context.resources.openRawResource(R.drawable.default_cover)
            .use { decode(it.readBytes(), size)!! }.also { cache.put(key, it) }
    }

    suspend fun remove(context: Context, songId: String) = withContext(io) { replace(context, songId, null) }

    private fun save(context: Context, songId: String, bitmap: Bitmap) {
        val name = "${UUID.randomUUID()}.png"
        file(context, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        replace(context, songId, name)
    }

    private fun replace(context: Context, songId: String, name: String?) {
        val old = Store.data.value.prefsOf(songId).cover
        Store.update { d -> d.withPrefs(songId) { it.copy(cover = name) } }
        old?.takeIf { it != APP_DEFAULT }?.let { file(context, it).delete() }
    }

    /** 自訂圖片優先，其次是音檔內嵌封面；該用 App 預設圖片時回傳 null。 */
    suspend fun load(context: Context, songId: String, cover: String?, size: Int): Bitmap? {
        if (cover == APP_DEFAULT) return null
        val key = "${cover ?: songId}@$size"
        cache.get(key)?.let { return it.takeIf { b -> b !== none } }
        val bitmap = withContext(io) {
            try {
                if (cover != null) decode(file(context, cover).readBytes(), size)
                else MediaMetadataRetriever().use { r ->
                    r.setDataSource(context, Uri.parse(songId))
                    r.embeddedPicture?.let { decode(it, size) }
                }
            } catch (_: Exception) {
                null
            }
        }
        cache.put(key, bitmap ?: none)
        return bitmap
    }

    private fun decode(bytes: ByteArray, size: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= size) sample *= 2
        return BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }
}
