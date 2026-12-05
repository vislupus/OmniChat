package com.vislupus.omnichat.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Small memory cache for downsampled thumbnails (bounded to 1/8 of the heap budget). */
private object ThumbCache {
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceAtMost(48 * 1024)
    val cache = object : LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
}

fun decodeSampled(file: File, maxPx: Int): Bitmap? {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxPx || bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** Decodes (or takes from the cache) a downsampled bitmap on the IO dispatcher. */
private suspend fun loadThumb(file: File?, maxPx: Int, key: String): ImageBitmap? {
    if (file == null) return null
    return withContext(Dispatchers.IO) {
        ThumbCache.cache.get(key) ?: decodeSampled(file, maxPx)?.also { ThumbCache.cache.put(key, it) }
    }?.asImageBitmap()
}

/** Displays an app-private image file, decoded off the main thread at display size. */
@Composable
fun LocalImage(
    file: File?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    maxPx: Int = 720,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val key = file?.path + "@" + maxPx
    var bitmap by remember(key) { mutableStateOf(ThumbCache.cache.get(key)?.asImageBitmap()) }
    LaunchedEffect(key) {
        if (bitmap == null) bitmap = loadThumb(file, maxPx, key)
    }
    val b = bitmap
    if (b != null) {
        Image(bitmap = b, contentDescription = contentDescription, modifier = modifier, contentScale = contentScale)
    } else {
        Box(
            modifier
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
        )
    }
}
