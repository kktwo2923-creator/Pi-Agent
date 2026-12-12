package com.zhousl.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DeliveryLinkTest {
    @Test fun workspaceFilesUseTheChatDirectory() {
        assertEquals("/workspace/报告 + 1.md", deliveryFilePath("报告%20+%201.md", "/workspace"))
        assertEquals("/workspace/sub/a.html", deliveryFilePath("./sub/a.html#top", "/workspace"))
        assertEquals("/workspace/图.png", deliveryFilePath("file://localhost/workspace/%E5%9B%BE.png", "/workspace"))
        assertEquals("/workspace/a%20b.txt", deliveryFilePath("aether-local-file://%2Fworkspace%2Fa%2520b.txt", "/workspace"))
        assertEquals("/workspace/a.pdf", deliveryFilePath("sandbox:/workspace/a.pdf", "/workspace"))
        assertEquals("/workspace/a.csv", deliveryFilePath("/workspace/a.csv", "/other"))
    }

    @Test fun externalLinksAreNotFiles() {
        for (url in listOf("https://example.org/a.pdf", "www.example.org", "example.org/page", "mailto:a@example.org")) {
            assertNull(deliveryFilePath(url, "/workspace"))
        }
    }

    @Test fun rejectsUnrelatedFilesAndMalformedLinks() {
        for (path in listOf("file://host/workspace/report.md", "../secret", "%2e%2e/secret", "/workspace/../secret", "/etc/passwd", "//server/a.pdf", "/workspace/a%00.txt", "#fragment", "data:text/plain,hi")) {
            assertNull(deliveryFilePath(path, "/workspace"), path)
        }
    }

    @Test fun previewAssetsStayUnderDocumentFolder() {
        assertEquals(true, isDeliveryAssetPath("assets/图 1.png"))
        for (path in listOf("/a.png", "../a.png", "x/.hidden/data.json", "a\\b.js", ".profile", "a//b.css")) {
            assertEquals(false, isDeliveryAssetPath(path))
        }
    }

    @Test fun csvPreservesQuotedFieldsAndLineBreaks() {
        val table = deliveryRows("a,b,c\r\n\"y,z\",\"x\"\"q\n1\",\n", ',')
        assertEquals(listOf(listOf("a", "b", "c"), listOf("y,z", "x\"q\n1", "")), table.rows)
        assertEquals(false, table.truncated)
        assertEquals(listOf(listOf("A", "B")), deliveryRows("A\tB", '\t').rows)
        assertEquals(true, deliveryRows("x\n".repeat(1001), ',').truncated)
    }
}
