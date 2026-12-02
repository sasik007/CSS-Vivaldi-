package pl.iconchanger

import android.graphics.Bitmap
import android.util.LruCache
import android.widget.ImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** Proste, asynchroniczne ładowanie ikon do list z pamięcią podręczną. */
object IconLoader {
    private val dispatcher = Executors.newFixedThreadPool(4).asCoroutineDispatcher()

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 6).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    fun load(view: ImageView, scope: CoroutineScope, key: String, loader: () -> Bitmap?) {
        view.tag = key
        val cached = cache.get(key)
        if (cached != null) {
            view.setImageBitmap(cached)
            return
        }
        view.setImageDrawable(null)
        scope.launch {
            val bmp = withContext(dispatcher) {
                if (view.tag != key) null else runCatching(loader).getOrNull()
            }
            if (bmp != null) {
                cache.put(key, bmp)
                if (view.tag == key) view.setImageBitmap(bmp)
            }
        }
    }
}
