package com.zhousl.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatDeliveriesTest {
    private fun files(vararg replies: String) = chatDeliveries(replies.toList(), "/workspace")

    @Test fun latestReplyWinsWithoutMixingDirectories() {
        val index = files("[报告](./q1/a.pdf) [表](q2/a.pdf)", "[old](/workspace/q1/a.pdf?x=3) [other](b.md)")
        assertEquals(listOf("报告", "表", "other"), index.files.map { it.label })
        assertEquals(listOf("/workspace/q1/a.pdf", "/workspace/q2/a.pdf", "/workspace/b.md"), index.files.map { it.path })
        assertFalse(index.limited)
    }

    @Test fun readsImagesTitlesEscapesAndNamesWithSpaces() {
        val index = files("![图](图%201.png) [log](<a b.txt> \"title\") [a](a(b).csv) [z](z\\(2\\).tsv)")
        assertEquals(listOf("图 1.png", "a b.txt", "a(b).csv", "z(2).tsv"), index.files.map { it.name })
    }

    @Test fun ignoresExamplesAndExternalTargets() {
        val text = """
            ```markdown
            [a](a.pdf)
            ````
            ~~~
            [b](b.png)
            ~~~
            `[c](c.apk)` [d](https://example.com/d.pdf) [e](../e.csv)
            \[f](f.md) [g](//cdn.invalid/g) [ok](a.md)
        """.trimIndent()
        assertEquals(listOf("ok"), files(text).files.map { it.label })
    }

    @Test fun aliasesOnlyMapToTheLocalAlpineWorkspace() {
        for (scheme in listOf("minis", "twoagent", "MINIS")) {
            val url = "$scheme://workspace/%E5%9B%BE%20+%2520.png#p"
            assertTrue(isDeliveryLink(url))
            assertEquals("/workspace/图 +%20.png", deliveryFilePath(url, "/termux"))
            for (other in listOf("settings/x", "attachments/a", "workspace/../x", "workspace/%2e%2e/x", "workspace//etc/x", "workspace/", "workspace/a%00")) {
                assertNull(deliveryFilePath("$scheme://$other", "/termux"))
            }
        }
    }

    @Test fun localActionsAreNotExternalOrPreviewable() {
        for (url in listOf("minis://settings/x", "MINIS://open_terminal", "twoagent://views/x")) {
            assertTrue(isWorkspaceNamespace(url))
            assertNull(deliveryFilePath(url, "/workspace"))
        }
        assertFalse(isWorkspaceNamespace("https://example.org"))
        assertFalse(isWorkspaceNamespace("minis.example.org"))
    }

    @Test fun originalLinkAndAliasPointToOneFile() {
        val index = files("[source](minis://workspace/a%23b.md) [link](twoagent://workspace/a%23b.md) [doc](/workspace/a%23b.md)")
        assertEquals("a#b.md", index.files.single().name)
    }

    @Test fun searchesPathAndLabelWithoutCaseSensitivity() {
        val row = files("[结算](Work/Report.csv)").files.single()
        assertTrue(row.matches("算"))
        assertTrue(row.matches("  work/rep "))
        assertTrue(row.matches("CSV"))
        assertFalse(row.matches("PDF"))
    }

    @Test fun recentResultsAreBoundedAndIndicateTruncation() {
        val hundred = (1..100).joinToString(" ") { "[a]($it.csv)" }
        assertFalse(files(hundred).limited)
        val many = files(hundred, "[extra](a.csv)")
        assertTrue(many.limited)
        assertEquals(100, many.files.size)
        assertTrue(files("x".repeat(1_000_001), "[older](b.pdf)").limited)
    }

    @Test fun malformedOrOversizeLinksDoNotHideLaterLinks() {
        assertEquals("good.pdf", files("[bad](" + "a".repeat(5000) + ") [ok](good.pdf)").files.single().name)
        assertTrue(files("[bad](a(b.md)", "[bad](<a.pdf)", "[x](mailto:x@y.test)").files.isEmpty())
    }

    @Test fun termuxAndAlpinePathsStayDistinct() {
        val index = chatDeliveries(listOf("[1](a.txt) [2](/workspace/a.txt) [3](/other/a.txt) [4](/x/a.txt)"), "/term", "/other")
        assertEquals(listOf("/term/a.txt", "/workspace/a.txt", "/other/a.txt"), index.files.map { it.path })
    }

    @Test fun escapedQuotesCannotOverrunTableCellLimit() {
        val csv = "\"" + "\"\"".repeat(5000) + "\",tail"
        val table = deliveryRows(csv, ',')
        assertTrue(table.truncated)
        assertEquals(listOf("\"".repeat(4096), "tail"), table.rows.single())
    }
}
