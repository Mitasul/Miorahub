package me.rerere.rikkahub.data.model

private val fence = Regex("""^ {0,3}(\x60{3,}|~{3,})(.*)$""")
private val htmlStart = Regex("""(?i)^\s*(?:<!doctype\s+html\b|<html(?:\s|>))""")
private val htmlEnd = Regex("""(?i)</html\s*>\s*$""")

internal fun htmlOutputs(text: String): List<String> {
    if (htmlStart.containsMatchIn(text) && htmlEnd.containsMatchIn(text)) return listOf(text)
    val outputs = mutableListOf<String>()
    var marker: String? = null
    var language = ""
    val body = StringBuilder()
    for (line in text.lineSequence()) {
        val match = fence.matchEntire(line)
        val active = marker
        if (active == null) {
            if (match == null) continue
            marker = match.groupValues[1]
            language = match.groupValues[2].trim().takeWhile { !it.isWhitespace() }.lowercase()
        } else if (match != null && match.groupValues[1].startsWith(active) && match.groupValues[2].isBlank()) {
            if (body.isNotBlank() && (language == "html" || language == "htm" ||
                    (language.isBlank() && htmlStart.containsMatchIn(body)))
            ) {
                outputs += body.toString()
            }
            marker = null
            body.clear()
        } else {
            body.appendLine(line)
        }
    }
    return outputs
}

internal fun relativeProjectFolder(root: String, cwd: String?): String? {
    val base = root.trimEnd('/')
    val current = cwd?.trimEnd('/') ?: base
    if (current == base) return ""
    if (!current.startsWith("$base/")) return null
    val folder = current.removePrefix("$base/")
    return folder.takeIf {
        '\\' !in it && '\u0000' !in it && it.split('/').none { part -> part == ".." || part == "." || part.isBlank() }
    }
}

internal fun relativeHtmlPath(root: String, path: String): String? =
    relativeHtmlFilePath(root, path)?.takeIf(ProjectPaths::visible)

internal fun relativeHtmlFilePath(root: String, path: String): String? {
    if (path.substringAfterLast('.', "").lowercase() !in setOf("html", "htm")) return null
    val relative = relativeProjectFolder(root, path) ?: return null
    return relative.takeIf { it.split('/').all(ProjectPaths::allowed) }
}
