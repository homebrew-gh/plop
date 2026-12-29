package com.plop.app

import com.plop.app.data.model.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlopFormatTest {

    @Test
    fun resolveReviewUrl_allowsValidRelativePaths() {
        val urls = mapOf(
            "fiatlife" to "https://fiatlife.local:8443/some/ignored/path",
            "cypherlog" to "http://192.168.1.10:3000",
        )
        assertEquals(
            "https://fiatlife.local:8443/paychecks/draft/123?tab=review",
            Formatters.resolveReviewUrl(urls, "fiatlife", "/paychecks/draft/123?tab=review"),
        )
        assertEquals(
            "http://192.168.1.10:3000/warranties/abc",
            Formatters.resolveReviewUrl(urls, "cypherlog", "/warranties/abc"),
        )
    }

    @Test
    fun resolveReviewUrl_rejectsUnsafeTargets() {
        val urls = mapOf(
            "fiatlife" to "https://fiatlife.local",
            "bad" to "javascript:alert(1)",
        )
        assertNull(Formatters.resolveReviewUrl(urls, "unknown", "/ok"))
        assertNull(Formatters.resolveReviewUrl(urls, "bad", "/ok"))
        assertNull(Formatters.resolveReviewUrl(urls, "fiatlife", "//evil.example/x"))
        assertNull(Formatters.resolveReviewUrl(urls, "fiatlife", "https://evil.example/x"))
        assertNull(Formatters.resolveReviewUrl(urls, "fiatlife", "/ok\\..\\evil"))
        assertNull(Formatters.resolveReviewUrl(urls, "fiatlife", "javascript:alert(1)"))
        assertNull(Formatters.resolveReviewUrl(urls, "fiatlife", "relative/no-slash"))
    }

    @Test
    fun parseSafeMarkdown_buildsAstAndStripsUnsafeLinks() {
        val md = """
            # Paycheck Summary

            Net pay was **\$3,450.00** (`2026-12-15`).
            See [FiatLife](https://fiatlife.local/review) or [bad](javascript:alert(1)).

            - Gross: \$4,500
            - Taxes: \$1,050

            > Double-check 401k match.

            ```json
            {"ok": true}
            ```
            ---
        """.trimIndent()
        val blocks = Formatters.parseSafeMarkdown(md)
        assertTrue(blocks[0] is Formatters.MdBlock.Heading)
        assertEquals(1, (blocks[0] as Formatters.MdBlock.Heading).level)

        val para = blocks[1] as Formatters.MdBlock.Paragraph
        val links = para.children.filterIsInstance<Formatters.MdInline.Link>()
        assertEquals(1, links.size)
        assertEquals("https://fiatlife.local/review", links[0].href)
        val texts = para.children.filterIsInstance<Formatters.MdInline.Text>().joinToString("") { it.value }
        assertTrue("unsafe link label should remain plain text", "bad" in texts)
        assertFalse("javascript scheme must not appear as href", links.any { "javascript" in it.href })

        assertTrue(blocks[2] is Formatters.MdBlock.BulletList)
        assertEquals(2, (blocks[2] as Formatters.MdBlock.BulletList).items.size)
        assertTrue(blocks[3] is Formatters.MdBlock.Quote)
        assertTrue(blocks[4] is Formatters.MdBlock.CodeBlock)
        assertTrue(blocks[5] is Formatters.MdBlock.Divider)
    }

    @Test
    fun parseCsv_handlesQuotesEscapesAndCrlf() {
        val csv = "Item,Note,Amount\r\n\"Widget, Pro\",\"He said \"\"hi\"\"\",42.50\r\nLamp,Simple,19.00\r\n"
        val rows = Formatters.parseCsv(csv)
        assertEquals(3, rows.size)
        assertEquals(listOf("Item", "Note", "Amount"), rows[0])
        assertEquals(listOf("Widget, Pro", "He said \"hi\"", "42.50"), rows[1])
        assertEquals(listOf("Lamp", "Simple", "19.00"), rows[2])
    }

    @Test
    fun hasPdfHeader_checksMagicBytes() {
        assertTrue(Formatters.hasPdfHeader("%PDF-1.7\n...".toByteArray()))
        assertFalse(Formatters.hasPdfHeader("<html>error</html>".toByteArray()))
        assertFalse(Formatters.hasPdfHeader("%PD".toByteArray()))
    }

    @Test
    fun slugify_normalizesLabels() {
        assertEquals("paycheck-stub-2026", Formatters.slugify("  Paycheck Stub #2026!  "))
        assertEquals("warranty", Formatters.slugify("Warranty"))
        assertEquals("", Formatters.slugify("!!!"))
    }

    @Test
    fun inferUploadMime_usesExplicitOrExtension() {
        assertEquals("application/pdf", Formatters.inferUploadMime("doc.bin", "application/pdf"))
        assertEquals("text/markdown", Formatters.inferUploadMime("summary.md", null))
        assertEquals("text/csv", Formatters.inferUploadMime("export.CSV", ""))
        assertEquals("application/json", Formatters.inferUploadMime("data.json", null))
        assertEquals("image/jpeg", Formatters.inferUploadMime("photo.JPG", null))
        assertEquals("application/octet-stream", Formatters.inferUploadMime("mystery.xyz", null))
    }

    @Test
    fun formatBytes_and_sanitizeFilename() {
        assertEquals("0 B", Formatters.formatBytes(0))
        assertEquals("512 B", Formatters.formatBytes(512))
        assertEquals("2.0 KB", Formatters.formatBytes(2048))
        assertEquals("5.0 MB", Formatters.formatBytes(5L * 1024 * 1024))
        assertEquals("evil.pdf", Formatters.sanitizeFilename("../../foo/bar\\evil.pdf"))
        assertEquals("a_b_c.txt", Formatters.sanitizeFilename("a:b*c.txt"))
        assertEquals("file", Formatters.sanitizeFilename("..."))
    }
}
