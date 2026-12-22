package app.Nana.party

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.common.PlaybackException
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import javax.net.ssl.SSLSocket

/** The current guest session's media link, or null. Clearing it makes every new party request fail at once. */
object PartyMediaRouter {
    @Volatile var link: MediaLink? = null
}

/**
 * Media3 DataSource for nanaparty://item/<id>?g=<generation>. Each open() is one authenticated TLS range request to
 * the host (pinned certificate, session token); bytes are streamed into ExoPlayer's memory buffer only, never written
 * to storage. Seeks and the M4A tail read simply open a new range. close() cancels the transfer.
 */
@UnstableApi
class PartyDataSource(private val linkProvider: () -> MediaLink? = { PartyMediaRouter.link }) : BaseDataSource(true) {
    private var spec: DataSpec? = null
    private var socket: SSLSocket? = null
    private var input: InputStream? = null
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
            val s = PartyTls.connect(link.host, link.port, link.fingerprint)
            socket = s
            val o = s.outputStream
            val len = if (dataSpec.length == C.LENGTH_UNSET.toLong()) -1L else dataSpec.length
            PartyProtocol.write(o, PartyProtocol.msg(PartyProtocol.RANGE) {
                put("tok", link.token); put("item", id); put("gen", gen); put("pos", dataSpec.position); put("len", len)
            })
            val inp = BufferedInputStream(s.inputStream, PartyProtocol.CHUNK)
            input = inp
            val header = PartyProtocol.readJson(inp) ?: throw EOFException("no response")
            if (!header.optBoolean("ok")) {
                val code = when (header.optString("err")) {
                    "range" -> PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                    "auth" -> PlaybackException.ERROR_CODE_IO_NO_PERMISSION
                    else -> PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
                }
                throw DataSourceException(IOException("Nana Party: " + header.optString("err")), code)
            }
            remaining = header.getLong("len")
        } catch (e: DataSourceException) { closeQuietly(); throw e
        } catch (e: IOException) { closeQuietly(); throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val n = try { input!!.read(buffer, offset, minOf(length.toLong(), remaining).toInt()) }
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

    private fun closeQuietly() { runCatching { socket?.close() }; socket = null; input = null }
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
