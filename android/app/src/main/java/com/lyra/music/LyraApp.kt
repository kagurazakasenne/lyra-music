package com.lyra.music

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.Coil
import com.lyra.music.core.LyraApi

class LyraApp : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun newImageLoader(): ImageLoader =
        buildImageLoader(this, (container.session.value as? SessionState.LoggedIn)?.api)

    /** Replaces Coil's singleton so artwork is fetched with the pinned HTTPS client. */
    fun installImageLoader(api: LyraApi) {
        Coil.setImageLoader(buildImageLoader(this, api))
    }

    private fun buildImageLoader(context: Context, api: LyraApi?): ImageLoader {
        val builder = ImageLoader.Builder(context)
        if (api != null) builder.okHttpClient(api.client)
        return builder
            .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.2).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("covers"))
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .build()
    }
}
