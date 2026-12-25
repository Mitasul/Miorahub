package me.rerere.rikkahub.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.files.FileFolders
import java.net.URLDecoder

internal class PortableAttachment(
    private val filesDir: String,
    private val onReference: (String) -> Unit = {},
) {
    fun rebase(value: String): String {
        val file = LOCAL_REGEX.matchEntire(value)
        val content = PROVIDER_REGEX.matchEntire(value)
        val relative = file?.groupValues?.get(2) ?: content?.groupValues?.get(1) ?: value
        if (relative.substringBefore('/') !in folders || '/' !in relative) return value
        val uri = content != null || file?.groupValues?.get(1)?.isNotEmpty() == true
        val decoded = if (uri) {
            runCatching { URLDecoder.decode(relative.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return value
        } else {
            relative
        }
        if (decoded.split('/').any { it == "." || it == ".." || it.isEmpty() || '\\' in it || '\u0000' in it }) return value
        onReference(decoded)
        return when {
            uri -> "file://$filesDir/$relative"
            file != null -> "$filesDir/$relative"
            else -> value
        }
    }

    fun rewriteJson(source: String): String {
        if ("/files/" !in source && ".fileprovider/" !in source && folders.none { "$it/" in source }) return source
        val original = runCatching { Json.parseToJsonElement(source) }.getOrNull() ?: return source
        val updated = rewrite(original)
        return if (updated == original) source else updated.toString()
    }

    private fun rewrite(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> JsonObject(value.mapValues { (key, child) ->
            if (key in FIELDS && child is JsonPrimitive && child.isString) JsonPrimitive(rebase(child.content))
            else rewrite(child)
        })
        is JsonArray -> JsonArray(value.map(::rewrite))
        else -> value
    }

    companion object {
        private const val APP_ID_PATTERN = """(?:me\.rerere\.rikkahub|com\.mitasul\.miorahub)(?:\.debug)?"""
        private val LOCAL_REGEX = Regex("""^(file:(?://)?)?/data/(?:user/\d+|data)/$APP_ID_PATTERN/files/(.+)$""")
        private val PROVIDER_REGEX = Regex("""^content://$APP_ID_PATTERN\.fileprovider/upload/(.+)$""")
        private val FIELDS = setOf("url", "uri", "path", "posterPath", "lastFramePath", "background", "chatCustomFontPath")

        val folders = setOf(
            FileFolders.UPLOAD, FileFolders.SKILLS, FileFolders.FONTS, FileFolders.MEDIA_CREATION, FileFolders.IMAGES,
        )
    }
}
