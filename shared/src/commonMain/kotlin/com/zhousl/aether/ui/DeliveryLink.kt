package com.zhousl.aether.ui

private val deliveryScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
private val deliveryDomain = Regex("""^(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,63}(?::\d+)?(?:/.*)?$""")
private val deliveryExtensions = setOf(
    "md", "markdown", "txt", "csv", "tsv", "log", "pdf", "json", "jsonl", "xml", "html", "htm",
    "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "heic", "bmp", "mp4", "mp3", "wav", "m4a",
    "doc", "docx", "xls", "xlsx", "ppt", "pptx", "zip", "apk", "tar", "gz", "sh", "py", "js", "css",
    "kt", "java", "cpp", "patch", "diff", "yaml", "yml", "toml", "ini", "sql", "rs", "swift", "ts",
)

/** These are local-only namespaces: never forward settings/actions to an external application. */
fun isWorkspaceNamespace(target: String): Boolean =
    target.startsWith("minis:", true) || target.startsWith("twoagent:", true)

/** Distinguish a bare domain from a relative link such as report.md before invoking the OS. */
fun isDeliveryLink(raw: String): Boolean {
    val target = raw.trim().removeSurrounding("<", ">").substringBefore('#').substringBefore('?')
    if (target.isEmpty() || target.startsWith("www.", true)) return false
    if (target.startsWith("minis://workspace/", true) || target.startsWith("twoagent://workspace/", true) ||
        target.startsWith("file:", true) || target.startsWith("sandbox:/", true) ||
        target.startsWith("aether-local-file://", true)) return true
    if (deliveryScheme.containsMatchIn(target)) return false
    return !deliveryDomain.matches(target) || ('/' !in target && target.substringAfterLast('.').lowercase() in deliveryExtensions)
}

/** Decode exactly once; a plus in a path is not a form-encoded space. The runtime also checks symlinks. */
fun deliveryFilePath(raw: String, workspace: String, otherWorkspace: String? = null): String? {
    if (!isDeliveryLink(raw)) return null
    val link = raw.trim().removeSurrounding("<", ">").substringBefore('#').substringBefore('?')
    // URL aliases refer only to this app's Alpine workspace, never another app or a device action.
    val encoded = when {
        link.startsWith("minis://workspace/", true) || link.startsWith("twoagent://workspace/", true) -> {
            val relative = link.substringAfter("://").substringAfter('/')
            if (relative.isEmpty() || relative.startsWith('/')) return null
            "/workspace/$relative"
        }
        link.startsWith("aether-local-file://", true) -> link.substringAfter("://")
        link.startsWith("sandbox:/", true) -> link.substringAfter(':')
        link.startsWith("file://localhost/", true) -> link.drop("file://localhost".length)
        link.startsWith("file:///", true) -> link.drop("file://".length)
        link.startsWith("file://", true) -> return null
        link.startsWith("file:/", true) -> link.substringAfter(':')
        link.startsWith("file:", true) -> return null
        else -> link
    }
    val path = decodeDeliveryPath(encoded) ?: return null
    if (path.isBlank() || path.startsWith("//") || path.startsWith('~') || path.endsWith('/') ||
        path.any { it < ' ' || it == '\\' } || deliveryScheme.containsMatchIn(path)) return null
    val absolute = if (path.startsWith('/')) path else "${workspace.trimEnd('/')}/$path"
    val root = listOfNotNull(workspace, otherWorkspace, "/workspace").map { it.trimEnd('/') }
        .filter { it.startsWith('/') && absolute.startsWith("$it/") }.maxByOrNull { it.length } ?: return null
    val parts = mutableListOf<String>()
    for (part in absolute.drop(root.length + 1).split('/')) when (part) {
        "", "." -> Unit
        ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
        else -> parts.add(part)
    }
    return if (parts.isEmpty()) null else "$root/${parts.joinToString("/")}"
}

private fun decodeDeliveryPath(value: String): String? {
    if ('%' !in value) return value
    val bytes = value.encodeToByteArray()
    var i = 0
    var n = 0
    while (i < bytes.size) {
        if (bytes[i].toInt() == 37 && i + 2 < bytes.size) {
            val high = bytes[i + 1].toInt().toChar().digitToIntOrNull(16)
            val low = bytes[i + 2].toInt().toChar().digitToIntOrNull(16)
            if (high != null && low != null) {
                bytes[n++] = (high * 16 + low).toByte()
                i += 3
                continue
            }
        }
        bytes[n++] = bytes[i++]
    }
    return runCatching { bytes.decodeToString(endIndex = n, throwOnInvalidSequence = true) }.getOrNull()
}

fun isDeliveryAssetPath(relative: String): Boolean = relative.split('/').all { part ->
    part.isNotEmpty() && !part.startsWith('.') && part.none { it == '\\' || it < ' ' }
}
