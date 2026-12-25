package me.rerere.rikkahub.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class PortableAttachmentTest {
    private val destination = "/data/user/10/com.mitasul.miorahub/files"
    private val paths = PortableAttachment(destination)

    @Test fun relocationKeepsTextPromptsAndExternalReferences() {
        val old = "file:///data/user/0/me.rerere.rikkahub/files/upload/photo%201.jpg"
        val input = """{"text":"$old","url":"$old","model":{"url":"https://example.com/a"},"version":3}"""
        val updated = Json.parseToJsonElement(paths.rewriteJson(input)).jsonObject
        assertEquals(old, updated.getValue("text").jsonPrimitive.content)
        assertEquals("file://$destination/upload/photo%201.jpg", updated.getValue("url").jsonPrimitive.content)
        assertEquals("https://example.com/a", updated.getValue("model").jsonObject.getValue("url").jsonPrimitive.content)
        assertEquals("3", updated.getValue("version").jsonPrimitive.content)
    }

    @Test fun legacyFontsDebugUploadsAndMediaRetainNames() {
        val names = mutableListOf<String>()
        val mapper = PortableAttachment(destination) { names.add(it) }
        assertEquals("$destination/fonts/font.ttf", mapper.rebase("/data/data/me.rerere.rikkahub/files/fonts/font.ttf"))
        assertEquals(
            "file://$destination/upload/%E5%9B%BE+1.png",
            mapper.rebase("content://me.rerere.rikkahub.debug.fileprovider/upload/upload/%E5%9B%BE+1.png"),
        )
        assertEquals(
            "file://$destination/media_creation/a/movie.mp4",
            mapper.rebase("file:///data/user/3/com.mitasul.miorahub.debug/files/media_creation/a/movie.mp4"),
        )
        assertEquals(listOf("fonts/font.ttf", "upload/图+1.png", "media_creation/a/movie.mp4"), names)
    }

    @Test fun relativeMediaAndThumbnailsAreReportedWithoutChangingPathsOrDescriptions() {
        val names = mutableListOf<String>()
        val mapper = PortableAttachment(destination) { names.add(it) }
        val media = """[{"path":"media_creation/v/a.mp4","posterPath":"media_creation/v/a.jpg","lastFramePath":"media_creation/v/b.png","text":"upload/unrelated"}]"""
        assertEquals(media, mapper.rewriteJson(media))
        assertEquals("images/old.png", mapper.rebase("images/old.png"))
        assertEquals("upload/../other", mapper.rebase("upload/../other"))
        assertEquals(
            listOf("media_creation/v/a.mp4", "media_creation/v/a.jpg", "media_creation/v/b.png", "images/old.png"),
            names,
        )
    }

    @Test fun unrelatedOrEscapingPathsAreNotRebound() {
        listOf(
            "file:///data/data/other.app/files/upload/test",
            "file:///data/data/me.rerere.rikkahub/files/upload/%2e%2e/private",
            "/data/user/0/me.rerere.rikkahub/files/datastore/file",
            "content://some.other.provider/upload/upload/image",
        ).forEach { assertEquals(it, paths.rebase(it)) }
    }
}
