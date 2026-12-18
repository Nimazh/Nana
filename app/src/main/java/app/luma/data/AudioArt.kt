package app.luma.data

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer
import java.io.IOException

/** Loads embedded cover art (or the MediaStore thumbnail) for an audio file. Coil caches results in memory. */
class AudioArtFetcher(private val context: Context, private val data: Art.Audio) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val uri = Uri.parse(data.uri)
        val bytes = runCatching {
            val r = MediaMetadataRetriever()
            try { r.setDataSource(context, uri); r.embeddedPicture } finally { runCatching { r.release() } }
        }.getOrNull()
        if (bytes != null && bytes.isNotEmpty()) {
            return@withContext SourceResult(ImageSource(Buffer().write(bytes), context), null, DataSource.DISK)
        }
        if (Build.VERSION.SDK_INT >= 29 && uri.scheme == "content") {
            val bmp = runCatching { context.contentResolver.loadThumbnail(uri, Size(512, 512), null) }.getOrNull()
            if (bmp != null) return@withContext DrawableResult(BitmapDrawable(context.resources, bmp), false, DataSource.DISK)
        }
        throw IOException("No artwork for ${data.uri}")
    }

    class Factory(private val context: Context) : Fetcher.Factory<Art.Audio> {
        override fun create(data: Art.Audio, options: Options, imageLoader: ImageLoader): Fetcher = AudioArtFetcher(context, data)
    }
}

class AudioArtKeyer : Keyer<Art.Audio> {
    override fun key(data: Art.Audio, options: Options): String = "audio-art:" + data.uri
}
