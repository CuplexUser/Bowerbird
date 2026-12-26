package se.cuplex.bowerbird.youtube

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import kotlin.math.min

/**
 * Reads a file of known length in pieces. YouTube slows down requests for a whole file to about
 * playback speed, but answers smaller ranges at full speed.
 */
@UnstableApi
internal class RangedDataSource(
    private val upstream: DataSource,
    private val fileLength: Long,
) : DataSource {
    private lateinit var spec: DataSpec
    private var position = 0L
    private var end = 0L

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        position = dataSpec.position
        end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            fileLength
        } else {
            min(fileLength, position + dataSpec.length)
        }
        openPiece()
        return end - position
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (position < end) {
            val count = upstream.read(buffer, offset, length)
            if (count != C.RESULT_END_OF_INPUT) {
                position += count
                return count
            }
            upstream.close()
            openPiece()
        }
        return C.RESULT_END_OF_INPUT
    }

    private fun openPiece() {
        upstream.open(
            spec.buildUpon().setPosition(position).setLength(min(PIECE, end - position)).build(),
        )
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() = upstream.close()

    override fun addTransferListener(listener: TransferListener) =
        upstream.addTransferListener(listener)

    private companion object {
        const val PIECE = 2L * 1024 * 1024
    }
}
