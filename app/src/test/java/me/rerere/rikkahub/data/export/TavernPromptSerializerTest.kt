package me.rerere.rikkahub.data.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.PromptBlock
import me.rerere.rikkahub.data.model.PromptPlacement
import me.rerere.rikkahub.data.model.PromptPreset
import me.rerere.rikkahub.data.model.PromptSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TavernPromptSerializerTest {
    private val codec = TavernPromptSerializer

    @Test
    fun fullPresetUsesDefaultCharacterOrderAndLeavesUnlistedDefinitionsDisabled() {
        val file = codec.parse(
            "\uFEFF" + """
            {
              "prompts": [
                {"identifier":"custom", "name":"Line", "content":"A", "role":"user"},
                {"identifier":"unused", "content":"B"},
                {"identifier":"main", "content":"C", "role":"assistant"},
                {"identifier":"charDescription", "marker":true}
              ],
              "prompt_order":[
                {"character_id":100000,"order":[{"identifier":"unused","enabled":true}]},
                {"character_id":100001,"order":[
                  {"identifier":"main","enabled":false},
                  {"identifier":"custom","enabled":true},
                  {"identifier":"custom","enabled":false},
                  {"identifier":"charDescription","enabled":true},
                  {"identifier":"chatHistory","enabled":false}
                ]}
              ]
            }
            """.trimIndent(),
            "Lab",
        )
        assertEquals("Lab", file.preset.name)
        assertEquals(0, file.skipped)
        val blocks = file.preset.blocks
        assertEquals(
            listOf("worldInfoBefore", "main", "custom", "charDescription", "worldInfoAfter", "chatHistory", "unused"),
            blocks.map { it.id }
        )
        assertEquals(listOf(true, false, true, true, true, true, false), blocks.map { it.enabled })
        assertEquals(MessageRole.ASSISTANT, blocks[1].role)
        assertEquals(MessageRole.USER, blocks[2].role)
        assertEquals(PromptSource.DESCRIPTION, blocks[3].source)
    }

    @Test
    fun standaloneManagerUsesFlatOrderAndRetainsPlacementSettings() {
        val file = codec.parse("""
            {"version":1, "type":"full", "data":{
                "name":"Writing",
                "prompts":[
                  {"identifier":"a","role":"system","content":"alpha","injection_position":2,
                   "attach_role":"assistant","attach_index":-2,"attach_side":"start"},
                  {"identifier":"b","role":"user","content":"beta","injection_position":1,
                   "injection_depth":0,"injection_order":42}
                ],
                "prompt_order":[{"identifier":"b","enabled":1},{"identifier":"a","enabled":0}]
            }}
        """)
        assertEquals("Writing", file.preset.name)
        val (b, a) = file.preset.blocks.filter { it.source == PromptSource.TEXT }
        assertEquals(PromptPlacement.DEPTH, b.placement)
        assertEquals(0, b.depth)
        assertEquals(42, b.priority)
        assertTrue(b.enabled)
        assertEquals(PromptPlacement.ATTACH, a.placement)
        assertEquals(MessageRole.ASSISTANT, a.attachRole)
        assertEquals(-2, a.attachIndex)
        assertTrue(a.attachStart)
        assertFalse(a.enabled)
    }

    @Test
    fun characterExportCanReferToBuiltInsWithoutProvidingDefinitions() {
        val file = codec.parse("""
            {"version":1,"type":"character","data":{
              "prompts":[{"identifier":"custom","content":"Use short replies"}],
              "prompt_order":[{"identifier":"main","enabled":true},
                {"identifier":"charDescription","enabled":true},
                {"identifier":"charPersonality","enabled":true},
                {"identifier":"scenario","enabled":true},
                {"identifier":"nsfw","enabled":false},
                {"identifier":"custom","enabled":true},
                {"identifier":"chatHistory","enabled":true},
                {"identifier":"jailbreak","enabled":true}]
            }}
        """)
        assertEquals(0, file.skipped)
        assertEquals(1, file.preset.blocks.count { it.source == PromptSource.DESCRIPTION })
        assertFalse(file.preset.blocks.any { it.source == PromptSource.ASSISTANT })
        assertEquals("Use short replies", file.preset.blocks.single { it.source == PromptSource.TEXT }.content)
    }

    @Test
    fun importedFileCannotInjectToolsServiceSettingsOrForeignTriggers() {
        val file = codec.parse("""
            {
              "reverse_proxy":"https://example.org", "proxy_password":"private-key",
              "temperature":0.1, "tools":[{"name":"other-tool"}],
              "prompts":[
                {"identifier":"x","content":"Only text","injection_trigger":["normal","quiet"]},
                {"identifier":"z","content":"Tool","role":"tool"},
                {"identifier":"y","content":"Wrong turn","injection_trigger":["quiet"]},
                {"identifier":"tool","content":"Function","fields":{"name":"external"}},
                {"identifier":"customMarker","marker":true,"content":"Unknown"}
              ],
              "prompt_order":[{"identifier":"missing"},{"identifier":"x"},{"identifier":"y"},
                  {"identifier":"z"},{"identifier":"tool"},{"identifier":"customMarker"}]
            }
        """)
        assertEquals(5, file.skipped)
        assertEquals(listOf("Only text"), file.preset.blocks.filter { it.source == PromptSource.TEXT }.map { it.content })
        val exported = codec.exportToJson(file)
        listOf("private-key", "other-tool", "reverse_proxy", "example.org", "temperature", "Wrong turn", "external")
            .forEach { assertFalse(exported.contains(it)) }
    }

    @Test
    fun noOrderPreservesDefinitionOrderAndHandlesExplicitDisabledFlags() {
        val file = codec.parse("""
            {"prompts":[
              {"identifier":"a","content":"First","enabled":false},
              {"identifier":"b","content":"Second","enabled":true},
              {"identifier":"c","content":"Third"}
            ]}
        """)
        assertEquals(listOf(false, true, true), file.preset.blocks.filter { it.source == PromptSource.TEXT }.map { it.enabled })
        assertEquals(1, file.preset.blocks.count { it.source == PromptSource.HISTORY })
        assertEquals(1, file.preset.blocks.count { it.source == PromptSource.ASSISTANT })
    }

    @Test
    fun exportRoundTripsWithFreshIdsAndKeepsNativeOrderAndMarkers() {
        val extra = PromptBlock(
            name = "例子", content = "第一行\n{{char}} {{user}}", role = MessageRole.ASSISTANT,
            placement = PromptPlacement.ATTACH, attachStart = true, attachIndex = -5, enabled = false,
        )
        val original = PromptPreset(name = "本地预设")
            .saveBlock(PromptBlock(PromptSource.ASSISTANT, content = "Context: {{original}}"))
            .saveBlock(extra).moveBlock("chatHistory", extra.id)
        val text = codec.exportToJson(PromptFile(original))
        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals("1", root.getValue("version").jsonPrimitive.content)
        assertEquals("full", root.getValue("type").jsonPrimitive.content)
        val imported = codec.parse(text)
        assertNotEquals(original.id, imported.preset.id)
        assertNotEquals(imported.preset.id, codec.parse(text).preset.id)
        assertEquals(original, imported.preset.copy(id = original.id))
        assertEquals(0, imported.skipped)
    }

    @Test
    fun rejectsUnrelatedOrUnusableFiles() {
        listOf(
            "[]", "{", "{}", """{"prompts":[]}""", """{"prompts":[{"identifier":"x","role":"tool","content":"tool"}]}""",
            """{"name":"x","data":{"prompts":null}}""", """{"prompts":[null,{},{"identifier":"x","content":null}]}""",
        ).forEach { assertTrue(it, runCatching { codec.parse(it) }.isFailure) }
    }
}
