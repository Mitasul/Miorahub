package me.rerere.rikkahub.data.model

import java.io.File
import java.nio.file.Files

internal object ProjectPaths {
    fun visible(relative: String): Boolean = relative.split('/').none { it.startsWith('.') }

    fun allowed(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it.isISOControl() }

    fun relative(path: String, directory: String = "", writing: Boolean = false): String {
        require(path.isNotBlank() && '\\' !in path && path.none { it.isISOControl() }) {
            "Invalid project file path"
        }
        val combined = when {
            path == "/workspace" -> ""
            path.startsWith("/workspace/") -> path.removePrefix("/workspace/")
            path.startsWith("/") -> throw IllegalArgumentException("Path must be inside /workspace")
            directory.isEmpty() -> path
            else -> "$directory/$path"
        }
        val stack = mutableListOf<String>()
        for (segment in combined.split('/')) {
            when (segment) {
                "", "." -> continue
                ".." -> {
                    require(stack.isNotEmpty()) { "Path escapes /workspace" }
                    stack.removeAt(stack.lastIndex)
                }
                else -> {
                    require(allowed(segment)) { "Invalid project file name: $segment" }
                    stack += segment
                }
            }
        }
        require(stack.isNotEmpty()) { "Choose a project file inside /workspace" }
        return stack.joinToString("/")
    }

    fun check(root: File, relative: String) {
        check(root.isDirectory && !Files.isSymbolicLink(root.toPath()))
        var target = root
        for (name in relative.split('/')) {
            require(allowed(name))
            target = File(target, name)
            require(!Files.isSymbolicLink(target.toPath())) { "Project links are not supported" }
        }
        require(target.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
    }
}
