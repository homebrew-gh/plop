package com.plop.app.data.model

import java.net.URI
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

object Formatters {
    const val MAX_UPLOAD_BYTES: Long = 64L * 1024L * 1024L

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return if (kb >= 100.0) String.format(Locale.US, "%.0f KB", kb) else String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return if (mb >= 100.0) String.format(Locale.US, "%.0f MB", mb) else String.format(Locale.US, "%.1f MB", mb)
    }

    fun formatRelativeTime(iso: String?, nowMs: Long = System.currentTimeMillis()): String {
        if (iso.isNullOrBlank()) return "never"
        val parsedMs = runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull() ?: return iso
        val diffSec = (nowMs - parsedMs) / 1000L
        return when {
            diffSec < 10L -> "just now"
            diffSec < 60L -> "${diffSec}s ago"
            diffSec < 3600L -> "${diffSec / 60L}m ago"
            diffSec < 86_400L -> "${diffSec / 3600L}h ago"
            diffSec < 30L * 86_400L -> "${diffSec / 86_400L}d ago"
            else -> SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(parsedMs))
        }
    }

    fun slugify(input: String): String =
        input
            .lowercase(Locale.US)
            .trim()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)

    fun sanitizeFilename(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.map { ch ->
            if (ch.code < 32 || ch in "\"\\<>:|?*") '_' else ch
        }.joinToString("").trim().trim('.')
        return cleaned.ifEmpty { "file" }.take(180)
    }

    fun inferUploadMime(name: String, type: String?): String {
        val trimmed = type?.trim().orEmpty()
        if (trimmed.isNotEmpty()) return trimmed
        val lower = name.lowercase(Locale.US)
        return when {
            lower.endsWith(".md") || lower.endsWith(".markdown") -> "text/markdown"
            lower.endsWith(".csv") -> "text/csv"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".txt") || lower.endsWith(".log") -> "text/plain"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            else -> "application/octet-stream"
        }
    }

    fun hasPdfHeader(bytes: ByteArray): Boolean =
        bytes.size >= 5 &&
            bytes[0] == 0x25.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x44.toByte() &&
            bytes[3] == 0x46.toByte() &&
            bytes[4] == 0x2d.toByte()

    /**
     * D4 Option A: resolve target_app + relative target_path strictly against user-saved http(s)
     * base URLs. Rejects protocol-relative paths, embedded schemes, backslashes, and unsafe URIs.
     */
    fun resolveReviewUrl(
        appUrls: Map<String, String>?,
        targetApp: String?,
        targetPath: String?,
    ): String? {
        if (appUrls.isNullOrEmpty() || targetApp.isNullOrBlank() || targetPath.isNullOrBlank()) return null
        val baseRaw = appUrls[targetApp]?.trim().orEmpty()
        if (baseRaw.isEmpty()) return null
        val uri = runCatching { URI(baseRaw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        val host = uri.host ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (!targetPath.startsWith("/") || targetPath.startsWith("//")) return null
        if ("://" in targetPath || "\\" in targetPath) return null
        val lowerPath = targetPath.lowercase(Locale.US)
        if ("javascript:" in lowerPath || "data:" in lowerPath || "file:" in lowerPath) return null
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$portPart$targetPath"
    }

    /** RFC-4180 CSV parser supporting quoted fields, escaped quotes, and CRLF/LF newlines. */
    fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        row.add(cell.toString())
                        cell.clear()
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        row.add(cell.toString())
                        rows.add(row)
                        row = mutableListOf()
                        cell.clear()
                    }
                    '\n' -> {
                        row.add(cell.toString())
                        rows.add(row)
                        row = mutableListOf()
                        cell.clear()
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            rows.add(row)
        }
        return rows.filterNot { it.size == 1 && it[0].isEmpty() }
    }

    sealed interface MdInline {
        data class Text(val value: String) : MdInline
        data class Strong(val children: List<MdInline>) : MdInline
        data class Em(val children: List<MdInline>) : MdInline
        data class Code(val value: String) : MdInline
        data class Link(val label: String, val href: String) : MdInline
    }

    sealed interface MdBlock {
        data class Heading(val level: Int, val children: List<MdInline>) : MdBlock
        data class Paragraph(val children: List<MdInline>) : MdBlock
        data class BulletList(val items: List<List<MdInline>>) : MdBlock
        data class OrderedList(val items: List<List<MdInline>>) : MdBlock
        data class Quote(val children: List<MdInline>) : MdBlock
        data class CodeBlock(val lang: String, val value: String) : MdBlock
        data object Divider : MdBlock
    }

    private fun safeHttpUrl(raw: String): String? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        return if (scheme == "http" || scheme == "https") uri.toString() else null
    }

    fun parseInline(text: String): List<MdInline> {
        val nodes = mutableListOf<MdInline>()
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) {
                nodes.add(MdInline.Text(buf.toString()))
                buf.clear()
            }
        }
        var i = 0
        while (i < text.length) {
            if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    flush()
                    nodes.add(MdInline.Code(text.substring(i + 1, end)))
                    i = end + 1
                    continue
                }
            }
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    flush()
                    nodes.add(MdInline.Strong(parseInline(text.substring(i + 2, end))))
                    i = end + 2
                    continue
                }
            }
            if (text[i] == '*' && i + 1 < text.length && text[i + 1] != ' ' && text[i + 1] != '*') {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1) {
                    flush()
                    nodes.add(MdInline.Em(parseInline(text.substring(i + 1, end))))
                    i = end + 1
                    continue
                }
            }
            if (text[i] == '[') {
                val closeBracket = text.indexOf(']', i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                    val closeParen = text.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = text.substring(i + 1, closeBracket)
                        val rawHref = text.substring(closeBracket + 2, closeParen)
                        val safe = safeHttpUrl(rawHref)
                        flush()
                        if (safe != null) {
                            nodes.add(MdInline.Link(label, safe))
                        } else {
                            nodes.add(MdInline.Text(label))
                        }
                        i = closeParen + 1
                        continue
                    }
                }
            }
            buf.append(text[i])
            i++
        }
        flush()
        return nodes
    }

    /** Pure structured Markdown AST parser — never emits HTML or executes scripts. */
    fun parseSafeMarkdown(src: String): List<MdBlock> {
        val lines = src.replace("\r\n", "\n").split('\n')
        val blocks = mutableListOf<MdBlock>()
        val hrRegex = Regex("^(-{3,}|\\*{3,}|_{3,})$")
        val headingRegex = Regex("^(#{1,3})\\s+(.+)$")
        val ulRegex = Regex("^[-*]\\s+")
        val olRegex = Regex("^\\d+\\.\\s+")
        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            if (trimmed.isEmpty()) {
                i++
                continue
            }
            if (trimmed.startsWith("```")) {
                val lang = trimmed.removePrefix("```").trim()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                if (i < lines.size) i++
                blocks.add(MdBlock.CodeBlock(lang, codeLines.joinToString("\n")))
                continue
            }
            if (hrRegex.matches(trimmed)) {
                blocks.add(MdBlock.Divider)
                i++
                continue
            }
            val hm = headingRegex.find(trimmed)
            if (hm != null) {
                blocks.add(MdBlock.Heading(hm.groupValues[1].length, parseInline(hm.groupValues[2])))
                i++
                continue
            }
            if (trimmed.startsWith(">")) {
                val qLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    qLines.add(lines[i].trim().removePrefix(">").trimStart())
                    i++
                }
                blocks.add(MdBlock.Quote(parseInline(qLines.joinToString(" "))))
                continue
            }
            if (ulRegex.containsMatchIn(trimmed)) {
                val items = mutableListOf<List<MdInline>>()
                while (i < lines.size && ulRegex.containsMatchIn(lines[i].trim())) {
                    items.add(parseInline(lines[i].trim().replaceFirst(ulRegex, "")))
                    i++
                }
                blocks.add(MdBlock.BulletList(items))
                continue
            }
            if (olRegex.containsMatchIn(trimmed)) {
                val items = mutableListOf<List<MdInline>>()
                while (i < lines.size && olRegex.containsMatchIn(lines[i].trim())) {
                    items.add(parseInline(lines[i].trim().replaceFirst(olRegex, "")))
                    i++
                }
                blocks.add(MdBlock.OrderedList(items))
                continue
            }
            val para = mutableListOf<String>()
            while (i < lines.size) {
                val t = lines[i].trim()
                if (
                    t.isEmpty() ||
                    t.startsWith("```") ||
                    t.startsWith("#") ||
                    t.startsWith(">") ||
                    ulRegex.containsMatchIn(t) ||
                    olRegex.containsMatchIn(t) ||
                    hrRegex.matches(t)
                ) break
                para.add(t)
                i++
            }
            blocks.add(MdBlock.Paragraph(parseInline(para.joinToString(" "))))
        }
        return blocks
    }
}
