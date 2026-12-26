package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.DiffMetadata
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.toMetadata
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.ProjectPaths
import me.rerere.rikkahub.data.model.WorkDocument
import me.rerere.rikkahub.data.model.WorkTarget
import me.rerere.rikkahub.data.model.relativeProjectFolder
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.utils.generateUnifiedDiff

internal fun localProjectTools(
    workspace: WorkspaceEntity,
    repository: WorkspaceRepository,
    cwd: String?,
    includeHidden: Boolean = true,
): List<Tool> {
    val id = workspace.id
    val directory = relativeProjectFolder(workspace.workspaceDir(), cwd) ?: return emptyList()
    if (directory.isNotEmpty() && directory.split('/').any { !ProjectPaths.allowed(it) }) return emptyList()
    val current = cwd ?: workspace.workspaceDir()
    val overrides = workspace.toolApprovalOverrides()
    fun needsApproval(name: String) = resolveWorkspaceToolApproval(name, overrides)
    val path = buildJsonObject {
        put("type", "string")
        put("description", "Path under /workspace. Relative paths start in $current.")
    }
    val file = buildJsonObject { put("path", path) }
    return listOf(
        Tool(
            name = "workspace_list_files",
            description = "List a local project folder. The default is $current.",
            parameters = { InputSchema.Obj(file) },
            needsApproval = { needsApproval("workspace_list_files") },
            execute = { arguments ->
                val input = arguments.jsonObject["path"]?.jsonPrimitive?.contentOrNull.orEmpty().trimEnd('/')
                val folder = when (input) {
                    "", "." -> directory
                    "/workspace" -> ""
                    else -> ProjectPaths.relative(input, directory)
                }
                val files = repository.projectFiles(id, folder).filter { includeHidden || !it.name.startsWith('.') }
                val result = buildJsonArray {
                    files.forEach { add(buildJsonObject {
                        put("path", "/workspace/${it.path}")
                        put("isDirectory", it.isDirectory)
                        put("sizeBytes", it.sizeBytes)
                    }) }
                }
                listOf(UIMessagePart.Text(result.toString()))
            },
        ),
        Tool(
            name = "workspace_search_files",
            description = "Search text files under /workspace (default folder: $current) by keyword or regex.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("query", buildJsonObject {
                            put("type", "string")
                            put("description", "Keyword or regular expression to search for")
                        })
                        put("path", path)
                        put("use_regex", buildJsonObject {
                            put("type", "boolean")
                            put("description", "Treat query as a regular expression (default: false)")
                        })
                        put("case_sensitive", buildJsonObject {
                            put("type", "boolean")
                            put("description", "Case-sensitive matching (default: false)")
                        })
                        put("limit", buildJsonObject {
                            put("type", "integer")
                            put("description", "Maximum matches to return (default: 50, max: 200)")
                        })
                    },
                    required = listOf("query"),
                )
            },
            needsApproval = { needsApproval("workspace_search_files") },
            execute = { arguments ->
                val args = arguments.jsonObject
                val query = args.getValue("query").jsonPrimitive.content
                val input = args["path"]?.jsonPrimitive?.contentOrNull.orEmpty().trimEnd('/')
                val folder = when (input) {
                    "", "." -> directory
                    "/workspace" -> ""
                    else -> ProjectPaths.relative(input, directory)
                }
                val useRegex = args.flag("use_regex", default = false)
                val caseSensitive = args.flag("case_sensitive", default = false)
                val limit = args["limit"]?.jsonPrimitive?.intOrNull ?: 50
                val matches = repository.searchProjectFiles(id, folder, query, useRegex, caseSensitive, limit, includeHidden)
                val result = buildJsonArray {
                    matches.forEach { hit ->
                        add(buildJsonObject {
                            put("path", "/workspace/${hit.path}")
                            put("line", hit.line)
                            put("text", hit.text)
                        })
                    }
                }
                listOf(UIMessagePart.Text(result.toString()))
            },
        ),
        Tool(
            name = "workspace_read_file",
            description = "Read a UTF-8 project file.",
            parameters = { InputSchema.Obj(file, listOf("path")) },
            needsApproval = { needsApproval("workspace_read_file") },
            execute = { arguments ->
                val relative = ProjectPaths.relative(arguments.jsonObject.getValue("path").jsonPrimitive.content, directory)
                val content = repository.projectText(id, relative)
                val result = buildJsonObject {
                    put("path", "/workspace/$relative")
                    put("text", content.take(64 * 1024))
                    put("truncated", content.length > 64 * 1024)
                }
                listOf(UIMessagePart.Text(result.toString()))
            },
        ),
        Tool(
            name = "workspace_write_file",
            description = "Create or update a UTF-8 file under /workspace (default folder: $current). " +
                "Set overwrite=false to keep existing files intact and save a numbered copy instead.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", path)
                        put("text", buildJsonObject { put("type", "string") })
                        put("overwrite", buildJsonObject {
                            put("type", "boolean")
                            put("description", "Whether to overwrite an existing file (HTML keeps a backup version automatically). Defaults to true.")
                        })
                    },
                    required = listOf("path", "text"),
                )
            },
            needsApproval = { needsApproval("workspace_write_file") },
            execute = { arguments ->
                val args = arguments.jsonObject
                val relative = ProjectPaths.relative(
                    args.getValue("path").jsonPrimitive.content, directory, writing = true,
                )
                val text = args.getValue("text").jsonPrimitive.content
                val overwrite = args.flag("overwrite", default = true)
                val entry = repository.writeProjectFile(id, relative, text, overwrite = overwrite)
                val result = buildJsonObject {
                    put("path", "/workspace/${entry.path}")
                    put("name", entry.name)
                    put("sizeBytes", entry.sizeBytes)
                }
                val metadata = if (entry.path.isHtmlFile()) {
                    buildJsonObject { put("projectOutput", entry.path) }
                } else null
                listOf(UIMessagePart.Text(result.toString(), metadata))
            },
        ),
        Tool(
            name = "workspace_edit_file",
            description = "Edit an existing UTF-8 project file under /workspace by replacing old_text with new_text.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", path)
                        put("old_text", buildJsonObject {
                            put("type", "string")
                            put("description", "Existing text to replace")
                        })
                        put("new_text", buildJsonObject {
                            put("type", "string")
                            put("description", "Replacement text")
                        })
                        put("replace_all", buildJsonObject {
                            put("type", "boolean")
                            put("description", "Replace every occurrence instead of requiring a unique match (default: false)")
                        })
                    },
                    required = listOf("path", "old_text", "new_text"),
                )
            },
            needsApproval = { needsApproval("workspace_edit_file") },
            execute = { arguments ->
                val args = arguments.jsonObject
                val relative = ProjectPaths.relative(args.getValue("path").jsonPrimitive.content, directory, writing = true)
                val oldText = args.getValue("old_text").jsonPrimitive.content
                val newText = args.getValue("new_text").jsonPrimitive.content
                val replaceAll = args.flag("replace_all", default = false)
                val original = repository.projectText(id, relative)
                val replaced = replaceText(original, oldText, newText, replaceAll)
                val fullPath = "/workspace/$relative"
                val entry = repository.writeProjectFile(
                    id, relative, replaced.updated, overwrite = true, expectedText = original,
                )
                val diff = generateUnifiedDiff(original, replaced.updated, fullPath)?.let { DiffMetadata(diff = it).toMetadata() }
                val metadata = if (relative.isHtmlFile()) {
                    buildJsonObject {
                        diff?.forEach { (k, v) -> put(k, v) }
                        put("projectOutput", relative)
                    }
                } else diff
                val result = buildJsonObject {
                    put("path", fullPath)
                    put("replacements", replaced.replacements)
                    put("occurrences", replaced.occurrences)
                    put("strategy", replaced.strategy)
                    put("sizeBytes", entry.sizeBytes)
                }
                listOf(UIMessagePart.Text(result.toString(), metadata))
            },
        ),
        Tool(
            name = "workspace_mkdir",
            description = "Create a folder (including missing parent folders) under /workspace.",
            parameters = { InputSchema.Obj(file, listOf("path")) },
            needsApproval = { needsApproval("workspace_mkdir") },
            execute = { arguments ->
                val relative = ProjectPaths.relative(
                    arguments.jsonObject.getValue("path").jsonPrimitive.content, directory, writing = true,
                )
                val entry = repository.createProjectDirectory(id, relative)
                val result = buildJsonObject {
                    put("path", "/workspace/${entry.path}")
                    put("isDirectory", true)
                }
                listOf(UIMessagePart.Text(result.toString()))
            },
        ),
        Tool(
            name = "workspace_move_file",
            description = "Move or rename a file or folder inside /workspace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("source", path)
                        put("target", path)
                        put("overwrite", buildJsonObject {
                            put("type", "boolean")
                            put("description", "Overwrite target if it already exists (default: true)")
                        })
                    },
                    required = listOf("source", "target"),
                )
            },
            needsApproval = { needsApproval("workspace_move_file") },
            execute = { arguments ->
                val args = arguments.jsonObject
                val source = ProjectPaths.relative(args.getValue("source").jsonPrimitive.content, directory)
                val target = ProjectPaths.relative(args.getValue("target").jsonPrimitive.content, directory, writing = true)
                val overwrite = args.flag("overwrite", default = true)
                val entry = repository.moveProjectFile(id, source, target, overwrite)
                val result = buildJsonObject {
                    put("source", "/workspace/$source")
                    put("path", "/workspace/${entry.path}")
                    put("isDirectory", entry.isDirectory)
                }
                val metadata = if (entry.path.isHtmlFile()) {
                    buildJsonObject { put("projectOutput", entry.path) }
                } else null
                listOf(UIMessagePart.Text(result.toString(), metadata))
            },
        ),
        Tool(
            name = "workspace_delete_file",
            description = "Delete a file or folder inside /workspace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", path)
                        put("recursive", buildJsonObject {
                            put("type", "boolean")
                            put("description", "Required when deleting a non-empty folder (default: false)")
                        })
                    },
                    required = listOf("path"),
                )
            },
            needsApproval = { needsApproval("workspace_delete_file") },
            execute = { arguments ->
                val args = arguments.jsonObject
                val relative = ProjectPaths.relative(args.getValue("path").jsonPrimitive.content, directory)
                val recursive = args.flag("recursive", default = false)
                val deleted = repository.deleteProjectFile(id, relative, recursive)
                val result = buildJsonObject {
                    put("path", "/workspace/$relative")
                    put("deleted", deleted)
                }
                listOf(UIMessagePart.Text(result.toString()))
            },
        ),
    )
}

private fun kotlinx.serialization.json.JsonObject.flag(key: String, default: Boolean): Boolean =
    this[key]?.jsonPrimitive?.booleanOrNull
        ?: this[key]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
        ?: default

private fun String.isHtmlFile(): Boolean =
    substringAfterLast('.', "").lowercase() in setOf("html", "htm") && ProjectPaths.visible(this)

internal fun UIMessage.projectDocument(target: WorkTarget): WorkDocument? {
    for (tool in getTools().asReversed()) {
        if (tool.toolName !in WorkspaceFileWriteToolNames && tool.toolName != "workspace_move_file" || !tool.isExecuted) continue
        val value = tool.output.firstOrNull()?.metadata?.get("projectOutput") as? JsonPrimitive ?: continue
        val path = value.contentOrNull ?: continue
        if (!path.isHtmlFile()) continue
        if (path.split('/').all(ProjectPaths::allowed)) return WorkDocument(target.workspaceId, id, path)
    }
    return null
}
