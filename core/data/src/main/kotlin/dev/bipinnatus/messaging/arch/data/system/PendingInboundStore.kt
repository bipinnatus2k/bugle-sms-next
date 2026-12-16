package dev.bipinnatus.messaging.arch.data.system

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** Minimal inbound event persisted in the device-protected spool while the CE DB is unavailable. */
data class PendingInbound(
    val id: String,
    val threadId: Long,
    val sender: String,
    val body: String,
    val receivedAt: Long,
    val subId: Int,
    val uri: String,
)

/**
 * File-backed device-protected spool simulation: durable and independent of the CE Room DB.
 * Each event is one file (named by the SHA-256 of its id) whose fields are Base64-encoded
 * lines, so delimiters/newlines in message bodies cannot corrupt the record. Writes land
 * via a temp file + rename; corrupt files are skipped by [list].
 */
class PendingInboundStore(private val directory: File) {

    init {
        ensureDirectory()
    }

    @Synchronized
    fun append(event: PendingInbound) {
        ensureDirectory()
        val target = fileFor(event.id)
        val temp = File(directory, "${target.name}.tmp-${UUID.randomUUID()}")
        try {
            temp.writeText(encode(event), Charsets.UTF_8)
            moveIntoPlace(temp, target)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    @Synchronized
    fun list(): List<PendingInbound> {
        val files = eventFiles() ?: return emptyList()
        return files.mapNotNull { readEvent(it) }
            .sortedWith(compareBy<PendingInbound> { it.receivedAt }.thenBy { it.id })
    }

    @Synchronized
    fun remove(id: String) {
        fileFor(id).delete()
    }

    @Synchronized
    fun clear() {
        val files = directory.listFiles() ?: return
        for (file in files) {
            if (!file.isFile) continue
            if (file.name.endsWith(EXTENSION) || file.name.contains(TEMP_MARKER)) {
                file.delete()
            }
        }
    }

    fun count(): Int = list().size

    private fun eventFiles(): Array<File>? = try {
        directory.listFiles { file -> file.isFile && file.name.endsWith(EXTENSION) }
    } catch (ignored: Exception) {
        null
    }

    private fun ensureDirectory() {
        if (directory.isDirectory) return
        if (!directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Unable to create pending inbound directory: ${directory.absolutePath}")
        }
    }

    private fun fileFor(id: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX_DIGITS[value ushr 4])
                append(HEX_DIGITS[value and 0x0F])
            }
        }
        return File(directory, "$hex$EXTENSION")
    }

    private fun encode(event: PendingInbound): String {
        val fields = listOf(
            event.id,
            event.threadId.toString(),
            event.sender,
            event.body,
            event.receivedAt.toString(),
            event.subId.toString(),
            event.uri,
        )
        val lines = ArrayList<String>(fields.size + 1)
        lines.add(FORMAT_VERSION)
        for (field in fields) lines.add(encodeField(field))
        return lines.joinToString("\n") + "\n"
    }

    private fun readEvent(file: File): PendingInbound? = try {
        val text = file.readText(Charsets.UTF_8).removeSuffix("\n")
        val lines = text.split("\n")
        if (lines.size != FIELD_COUNT || lines[0] != FORMAT_VERSION) {
            null
        } else {
            PendingInbound(
                id = decodeField(lines[1]),
                threadId = decodeField(lines[2]).toLong(),
                sender = decodeField(lines[3]),
                body = decodeField(lines[4]),
                receivedAt = decodeField(lines[5]).toLong(),
                subId = decodeField(lines[6]).toInt(),
                uri = decodeField(lines[7]),
            )
        }
    } catch (ignored: Exception) {
        null
    }

    private fun moveIntoPlace(temp: File, target: File) {
        try {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            return
        } catch (ignored: AtomicMoveNotSupportedException) {
            // Fall back to a plain replace below.
        } catch (ignored: IOException) {
            // Some filesystems (notably Windows when the target exists) reject ATOMIC_MOVE.
        }
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (ignored: IOException) {
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
    }

    private fun encodeField(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun decodeField(value: String): String =
        String(Base64.getUrlDecoder().decode(value), Charsets.UTF_8)

    private companion object {
        const val EXTENSION = ".evt"
        const val TEMP_MARKER = ".evt.tmp-"
        const val FORMAT_VERSION = "1"
        const val FIELD_COUNT = 8
        const val HEX_DIGITS = "0123456789abcdef"
    }
}
