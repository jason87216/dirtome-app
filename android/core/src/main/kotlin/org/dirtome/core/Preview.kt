package org.dirtome.core

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import java.util.Locale

private val privateName =
    Regex(
        """(?i)(?:^\.|id_(?:rsa|ed25519|ecdsa|dsa)|known_hosts|authorized_keys|credent|secret|password|passwd|token|oauth|api[_-]?key|private[_-]?key|keystore|wallet|seed|recovery|cookie|account|密碼|金鑰|私鑰|帳號)"""
    )
private val secretText =
    Regex(
        """(?i)(?:BEGIN [^\n]*PRIVATE KEY|bearer\s|authorization|api[_-]?key|secret|password|passwd|token|[a-z]+://[^/\s]+@|密碼|私鑰|金鑰)"""
    )

fun childSummary(children: List<String>): String =
    children
        .asSequence()
        .map { it.substringAfterLast('/').substringAfterLast('\\') }
        .filterNot { it.isBlank() || privateName.containsMatchIn(it) }
        .take(20)
        .joinToString("\n") { "- " + mask(it).take(120) }

/** L3 only. Never follows links, opens a provider URI, or falls back to guessing a charset. */
fun localPreview(root: Path, file: Path): String? {
    if (!root.isAbsolute || !file.startsWith(root) || root == file || file.normalize() != file)
        return null
    val relative = root.relativize(file)
    if (relative.any { privateName.containsMatchIn(it.toString()) }) return null
    if (relative.first().toString().equals("Android", ignoreCase = true)) return null
    if (
        file.fileName.toString().substringAfterLast('.', "").lowercase(Locale.ROOT) !in
            setOf("txt", "md")
    )
        return null
    return try {
        var current = root
        for (part in relative) {
            current = current.resolve(part)
            if (Files.isSymbolicLink(current)) return null
        }
        if (
            root.toRealPath() != root ||
                file.toRealPath() != file ||
                !Files.isRegularFile(file, NOFOLLOW_LINKS)
        )
            return null
        val buffer = ByteBuffer.allocate(16 * 1024)
        val complete =
            Files.newByteChannel(file, READ, NOFOLLOW_LINKS).use { channel ->
                while (buffer.hasRemaining() && channel.read(buffer) > 0) {
                    /* bounded */
                }
                channel.position() >= channel.size()
            }
        buffer.flip()
        val chars = java.nio.CharBuffer.allocate(buffer.remaining())
        val result = StandardCharsets.UTF_8.newDecoder().decode(buffer, chars, complete)
        if (result.isError) return null
        chars.flip()
        val text = chars.toString()
        if (text.any { it.isISOControl() && it !in "\n\r\t" } || secretText.containsMatchIn(text))
            return null
        val preview = text.lineSequence().take(3).joinToString("\n") { mask(it) }.take(4000)
        preview.dropLastWhile { it.isHighSurrogate() }.takeIf { it.isNotBlank() }
    } catch (_: java.io.IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: UnsupportedOperationException) {
        null
    }
}
