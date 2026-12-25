package me.rerere.rikkahub.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectPathsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun relativeFilesAndDotfilesStayInsideWorkspace() {
        val file = ProjectPaths.relative("/workspace/方案/index.html")
        assertEquals("方案/index.html", file)
        ProjectPaths.check(folder.root, file)
        assertEquals("readme.md", ProjectPaths.relative("readme.md"))
        assertEquals(".env", ProjectPaths.relative("/workspace/.env"))
        assertEquals("方案/.gitignore", ProjectPaths.relative(".gitignore", "方案", writing = true))
        assertEquals("app/key.properties", ProjectPaths.relative("app/key.properties"))
    }

    @Test fun relativePathsDefaultToCurrentFolderAndAllowSiblingFoldersInsideWorkspace() {
        assertEquals("方案/index.html", ProjectPaths.relative("index.html", "方案", writing = true))
        assertEquals("方案/index.html", ProjectPaths.relative("/workspace/方案/index.html", "方案", writing = true))
        assertEquals("images/logo.png", ProjectPaths.relative("/workspace/images/logo.png", "方案", writing = true))
        assertEquals("images/logo.png", ProjectPaths.relative("../images/logo.png", "方案", writing = true))
    }

    @Test fun pathsEscapingWorkspaceRootAreRejected() {
        listOf(
            "/workspace/../app/private", "../../outside", "/etc/passwd", "a\\b", "/workspace",
        ).forEach { path ->
            assertThrows(path, IllegalArgumentException::class.java) { ProjectPaths.relative(path, "方案", writing = true) }
        }
    }
}
