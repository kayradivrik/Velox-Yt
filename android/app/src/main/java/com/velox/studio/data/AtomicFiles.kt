package com.velox.studio.data

import com.velox.studio.core.VeloxLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Crash-safe atomic file persistence with fsync (fd.sync()) and .bak backup recovery.
 * Prevents truncated/half-written JSON or media files on sudden power loss or kill.
 */
object AtomicFiles {

    /**
     * Writes UTF-8 text atomically:
     * 1. Write full bytes to `<target>.tmp` and call `fd.sync()`.
     * 2. Copy existing `<target>` to `<target>.bak` as last-known-good snapshot.
     * 3. Atomically move `<target>.tmp` -> `<target>` via `ATOMIC_MOVE` + `REPLACE_EXISTING`.
     */
    @Throws(IOException::class)
    fun writeTextAtomic(target: File, text: String) {
        writeBytesAtomic(target, text.toByteArray(Charsets.UTF_8))
    }

    @Throws(IOException::class)
    fun writeBytesAtomic(target: File, bytes: ByteArray) {
        val parent = target.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw IOException("Failed to create directory: ${parent.absolutePath}")
        }

        val tmp = File.createTempFile("${target.name}.", ".tmp", parent)
        val bak = File(parent, "${target.name}.bak")

        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }

            if (target.exists() && target.length() > 0L) {
                try {
                    Files.copy(
                        target.toPath(),
                        bak.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                } catch (e: Throwable) {
                    VeloxLog.warn("AtomicFiles", "Backup copy failed for ${target.name}", "BAK_WARN", e)
                }
            }

            promoteFileAtomic(tmp, target)
        } catch (t: Throwable) {
            runCatching { if (tmp.exists()) tmp.delete() }
            throw t
        }
    }

    /**
     * Atomically promotes a verified staging `.part` / `.tmp` file to its final destination.
     */
    @Throws(IOException::class)
    fun promoteFileAtomic(stagingFile: File, finalFile: File) {
        val parent = finalFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        try {
            Files.move(
                stagingFile.toPath(),
                finalFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (atomicEx: Throwable) {
            // Fallback when crossing filesystems (e.g., cacheDir -> filesDir on some devices)
            try {
                Files.move(
                    stagingFile.toPath(),
                    finalFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (moveEx: Throwable) {
                throw IOException(
                    "Atomic promote failed (${stagingFile.name} -> ${finalFile.name}): ${moveEx.message}",
                    moveEx
                )
            }
        }
    }

    /**
     * Reads and parses a JSON file using [parser].
     * If primary file is corrupt/truncated, quarantines it as `.corrupt.<ts>`, logs an ERROR,
     * and recovers cleanly from `<target>.bak` if valid.
     */
    fun <T> readWithBackupRecovery(
        target: File,
        tag: String,
        parser: (String) -> T
    ): T? {
        val bak = File(target.parentFile, "${target.name}.bak")
        if (target.exists()) {
            try {
                return parser(target.readText(Charsets.UTF_8))
            } catch (primaryErr: Throwable) {
                VeloxLog.error(
                    tag,
                    "Primary file ${target.name} is corrupted; attempting .bak recovery",
                    "JSON_CORRUPT",
                    primaryErr
                )
                quarantineCorruptFile(target)
            }
        }

        if (bak.exists()) {
            try {
                val recovered = parser(bak.readText(Charsets.UTF_8))
                VeloxLog.warn(tag, "Recovered ${target.name} from ${bak.name}", "BAK_RECOVERED")
                try {
                    Files.copy(bak.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } catch (copyErr: Throwable) {
                    VeloxLog.warn(tag, "Could not restore ${target.name} from backup", "BAK_COPY_ERR", copyErr)
                }
                return recovered
            } catch (bakErr: Throwable) {
                VeloxLog.error(
                    tag,
                    "Backup file ${bak.name} is also unreadable",
                    "BAK_CORRUPT",
                    bakErr
                )
            }
        }
        return null
    }

    private fun quarantineCorruptFile(target: File) {
        try {
            val quarantine = File(
                target.parentFile,
                "${target.name}.corrupt.${System.currentTimeMillis()}"
            )
            Files.move(
                target.toPath(),
                quarantine.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (e: Throwable) {
            VeloxLog.error("AtomicFiles", "Failed to quarantine ${target.name}", "QUARANTINE_ERR", e)
        }
    }
}
