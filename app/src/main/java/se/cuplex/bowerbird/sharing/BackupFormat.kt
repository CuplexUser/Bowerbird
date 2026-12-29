package se.cuplex.bowerbird.sharing

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipException

/** Something is wrong with a backup file. The message is for the user. */
internal class BackupException(message: String) : IOException(message)

/**
 * Bowerbird's own file format. A file starts with the word BOWERBIRD and one byte with the version
 * of the format. In version 2, the rest is JSON text packed with gzip, which also has a checksum.
 *
 * Something new in the JSON needs no new version, as long as a backup without it can still be read.
 * The version only goes up when older apps can't make sense of a file anymore.
 *
 * Version 1 was only the packed JSON, without a start of its own. Those files can still be read.
 */
internal object BackupFormat {
    const val EXTENSION = "bowerbird"
    private const val VERSION = 2
    private const val GZIP = 0x1F
    private val START = "BOWERBIRD".toByteArray()

    fun write(content: String, output: OutputStream) {
        output.write(START)
        output.write(VERSION)
        GZIPOutputStream(output).use { it.write(content.toByteArray()) }
    }

    /** Throws a [BackupException] when this isn't a complete backup that this app understands. */
    fun read(input: InputStream): String {
        val file = input.buffered()
        file.mark(1)
        val first = file.read()
        file.reset()
        if (first != GZIP) {
            val start = ByteArray(START.size)
            // One read can return less than there is.
            val length = generateSequence(0) { done ->
                file.read(start, done, start.size - done).takeIf { it > 0 }?.let { done + it }
            }.last()
            if (length < start.size || !start.contentEquals(START)) {
                throw BackupException("This file is not a Bowerbird backup.")
            }
            if (file.read() > VERSION) {
                throw BackupException(
                    "This backup was made by a newer version of Bowerbird. Update the app first.",
                )
            }
        }
        return try {
            GZIPInputStream(file).use { it.readBytes().decodeToString() }
        } catch (_: ZipException) {
            throw BackupException(DAMAGED)
        } catch (_: EOFException) {
            throw BackupException(DAMAGED)
        }
    }

    private const val DAMAGED = "This backup file is damaged or incomplete."
}
