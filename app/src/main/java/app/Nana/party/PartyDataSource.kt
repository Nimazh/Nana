package app.Nana.party

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.EOFException
import java.io.IOException

/** The current guest session's media link, or null. Clearing it makes every new party request fail at once. */
object PartyMediaRouter {
    @Volatile var link: PartyMediaOpener? = null
}

/**
 * Media3 DataSource for nanaparty://item/<id>?g=<generation>. Each open() is one authenticated range request to the
 * host, over the LAN or a data channel; bytes go into ExoPlayer's memory buffer only, never to storage. Seeks and the
 * M4A tail read simply open a new range. close() cancels the transfer.
 */
@UnstableApi
class PartyDataSource(private val linkProvider: () -> PartyMediaOpener? = { PartyMediaRouter.link }) : BaseDataSource(true) {
    private var spec: DataSpec? = null
    private var stream: PartyMediaStream? = null
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        transferInitializing(dataSpec)
        val u = dataSpec.uri
        val id = u.pathSegments.firstOrNull()
        val gen = u.getQueryParameter("g")?.toIntOrNull()
        if (u.scheme != PartyProtocol.SCHEME || u.host != "item" || id == null || gen == null) throw DataSourceException(PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE)
        val link = linkProvider() ?: throw DataSourceException(IOException("Not in a Nana Party"), PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        try {
            val s = link.open(id, gen, dataSpec.position, if (dataSpec.length == C.LENGTH_UNSET.toLong()) -1L else dataSpec.length)
            stream = s
            remaining = s.length
        } catch (e: PartyMediaRefused) {
            closeQuietly()
            throw DataSourceException(e, when (e.reason) {
                "range" -> PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                "auth" -> PlaybackException.ERROR_CODE_IO_NO_PERMISSION
                else -> PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
            })
        } catch (e: IOException) { closeQuietly(); throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val n = try { stream!!.read(buffer, offset, minOf(length.toLong(), remaining).toInt()) }
        catch (e: IOException) { throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) }
        if (n == -1) throw DataSourceException(EOFException("host closed the transfer"), PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = spec?.uri

    override fun close() {
        closeQuietly()
        if (opened) { opened = false; transferEnded() }
        spec = null
    }

    private fun closeQuietly() { runCatching { stream?.close() }; stream = null }
}

/** Routes nanaparty:// to [PartyDataSource] and everything else to Nana's normal data source. */
@UnstableApi
class PartyAwareDataSource(private val normal: DataSource, private val party: DataSource) : DataSource {
    private var current: DataSource? = null
    override fun addTransferListener(transferListener: TransferListener) { normal.addTransferListener(transferListener); party.addTransferListener(transferListener) }
    override fun open(dataSpec: DataSpec): Long {
        val ds = if (dataSpec.uri.scheme == PartyProtocol.SCHEME) party else normal
        current = ds
        return ds.open(dataSpec)
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = current!!.read(buffer, offset, length)
    override fun getUri(): Uri? = current?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
    override fun close() { current?.close(); current = null }

    class Factory(private val normal: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = PartyAwareDataSource(normal.createDataSource(), PartyDataSource())
    }
}
