package com.vega.media.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.vega.media.core.VegaApi
import java.io.IOException

/**
 * Routes Media3 requests through the pinned HTTPS client. "vega://stream/{id}"
 * first asks the server to prepare the stream (transcoding / remuxing when
 * needed) and then opens the resulting URL; plain http(s) URIs (subtitle files)
 * go straight to the pinned client.
 */
@OptIn(UnstableApi::class)
class VegaDataSource(private val apiProvider: () -> VegaApi?) : DataSource {

    private val listeners = mutableListOf<TransferListener>()
    private var delegate: DataSource? = null
    private var uri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val api = apiProvider() ?: throw IOException("尚未登录")
        val d: DataSource = OkHttpDataSource.Factory(api.client).createDataSource()
        listeners.forEach { d.addTransferListener(it) }
        delegate = d
        val spec: DataSpec = if (dataSpec.uri.scheme == SCHEME) {
            val id = dataSpec.uri.lastPathSegment?.toLongOrNull() ?: throw IOException("无效的媒体地址")
            val info = try {
                api.prepareBlocking(id)
            } catch (e: Exception) {
                throw IOException(e.message ?: "准备播放流失败", e)
            }
            val abs = api.absoluteUrl(info.streamUrl) ?: api.streamUrl(id)
            dataSpec.buildUpon().setUri(Uri.parse(abs)).build()
        } else {
            dataSpec
        }
        return d.open(spec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = uri

    override fun close() {
        delegate?.close()
        delegate = null
    }

    companion object {
        const val SCHEME = "vega"
        const val HOST_STREAM = "stream"

        /** Synthetic URI that makes Media3 ask Vega for a prepared stream of [mediaId]. */
        fun streamUri(mediaId: Long): Uri =
            Uri.Builder().scheme(SCHEME).authority(HOST_STREAM).appendPath(mediaId.toString()).build()
    }
}

@OptIn(UnstableApi::class)
class VegaDataSourceFactory(private val apiProvider: () -> VegaApi?) : DataSource.Factory {
    override fun createDataSource(): DataSource = VegaDataSource(apiProvider)
}
