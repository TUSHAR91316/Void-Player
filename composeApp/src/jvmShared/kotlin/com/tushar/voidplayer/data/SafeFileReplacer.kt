package com.tushar.voidplayer.data

import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Overwrites a file that can only be reached as a stream, without ever losing the last good copy. */
internal object SafeFileReplacer {

    class DamagedOriginalException(val copy: File, cause: Throwable) :
        IOException("The original may be damaged; a good copy is in $copy", cause)

    /**
     * Writes [source] to the stream from [openOutput], which empties the original when it opens.
     * If the write fails twice the call throws, and [DamagedOriginalException.copy] is the good
     * copy: [recovered], or [source] itself when there is no room for another copy.
     */
    fun replace(source: File, recovered: File, openOutput: () -> OutputStream) {
        // A failure to open leaves the original as it was, so it needs no recovery.
        val output = openOutput()
        try {
            writeAll(source, output)
        } catch (_: Exception) {
            try {
                writeAll(source, openOutput())
            } catch (second: Exception) {
                val copy = try {
                    source.copyTo(recovered, overwrite = true)
                } catch (_: IOException) {
                    recovered.delete()
                    source
                }
                throw DamagedOriginalException(copy, second)
            }
        }
    }

    private fun writeAll(source: File, output: OutputStream) =
        output.use { out -> source.inputStream().use { it.copyTo(out) } }
}
