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

internal fun isPrivateName(name: String): Boolean = privateName.containsMatchIn(name)

private const val SUMMARY_LIMIT = 20

/** 只列前 20 個；[more] 用來說明還有幾個沒有列出。 */
fun childSummary(children: List<String>, more: (Int) -> String = { "" }): String {
    val names =
        children
            .map { it.substringAfterLast('/').substringAfterLast('\\') }
            .filterNot { it.isBlank() || isPrivateName(it) }
    val lines = names.take(SUMMARY_LIMIT).map { "- " + mask(it).take(120) }
    val rest = if (names.size > SUMMARY_LIMIT) more(names.size - SUMMARY_LIMIT) else ""
    return (lines + rest).filter { it.isNotEmpty() }.joinToString("\n")
}

/** 只看相對路徑：自己或任一上層是敏感名稱，或位於 Android/ 內，就不讀取也不列舉。空字串代表儲存空間根目錄。 */
fun previewPathAllowed(relative: String): Boolean {
    val parts = relative.split('/').filter { it.isNotEmpty() }
    return parts.none(::isPrivateName) &&
        !parts.firstOrNull().equals("Android", ignoreCase = true)
}

/** 只看路徑與副檔名，不碰檔案；徵求同意前可用來計算會讀取的檔案數。 */
fun textPreviewAllowed(root: Path, file: Path): Boolean =
    root.isAbsolute &&
        file.startsWith(root) &&
        root != file &&
        file.normalize() == file &&
        previewPathAllowed(root.relativize(file).joinToString("/")) &&
        file.fileName.toString().substringAfterLast('.', "").lowercase(Locale.ROOT) in
            setOf("txt", "md")

/** L3 only. Never follows links, opens a provider URI, or falls back to guessing a charset. */
fun localPreview(root: Path, file: Path, maxLines: Int = 3): String? {
    if (!textPreviewAllowed(root, file)) return null
    val relative = root.relativize(file)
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
        val lines = maxLines.coerceIn(1, 50)
        val preview = text.lineSequence().take(lines).joinToString("\n") { mask(it) }.take(4000)
        preview.dropLastWhile { it.isHighSurrogate() }.takeIf { it.isNotBlank() }
    } catch (_: java.io.IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: UnsupportedOperationException) {
        null
    }
}
