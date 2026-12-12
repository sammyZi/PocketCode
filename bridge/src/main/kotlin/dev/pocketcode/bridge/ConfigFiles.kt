package dev.pocketcode.bridge

import java.io.File
import kotlinx.serialization.Serializable

@Serializable data class ConfigFile(val path: String, val global: Boolean, val text: String)

/**
 * OpenCode's own config files, as text, for editing from the phone. (OpenCode 1.19's PATCH /config writes a
 * `config.json` it never reads back, so the bridge edits opencode.json(c) itself.)
 */
object ConfigFiles {
    private fun globalDir() = File(System.getenv("XDG_CONFIG_HOME") ?: File(System.getProperty("user.home"), ".config").path, "opencode")

    /** Existing config files for [directory] and the global ones; a project opencode.json to create if it has none. */
    fun list(directory: String): List<ConfigFile> {
        val project = listOf("opencode.jsonc", "opencode.json", ".opencode/opencode.jsonc", ".opencode/opencode.json").map { File(directory, it) }
        val global = listOf("opencode.jsonc", "opencode.json", "config.json").map { File(globalDir(), it) }
        val found = project.filter { it.isFile }.ifEmpty { listOf(File(directory, "opencode.json")) }.map { it to false } +
            global.filter { it.isFile }.map { it to true }
        return found.map { (f, g) -> ConfigFile(f.path, g, if (f.isFile) f.readText() else "") }
    }

    /** Writes [text] to [path], which must be one of [list]'s files: nothing else on disk is reachable this way. */
    fun write(directory: String, path: String, text: String) {
        require(list(directory).any { it.path == path }) { "Not an OpenCode config file" }
        File(path).apply { parentFile.mkdirs() }.writeText(text)
    }
}
