package com.vega.media

import android.app.Application
import android.content.Context
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.vega.media.core.VegaApi

class VegaApp : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun newImageLoader(): ImageLoader =
        buildImageLoader(this, (container.session.value as? SessionState.LoggedIn)?.api)

    /** Replaces Coil's singleton so artwork is fetched with the pinned HTTPS client. */
    fun installImageLoader(api: VegaApi) {
        Coil.setImageLoader(buildImageLoader(this, api))
    }

    private fun buildImageLoader(context: Context, api: VegaApi?): ImageLoader {
        val builder = ImageLoader.Builder(context)
        if (api != null) builder.okHttpClient(api.client)
        return builder
            .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.2).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("covers"))
                    .maxSizeBytes(96L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .build()
    }
}
