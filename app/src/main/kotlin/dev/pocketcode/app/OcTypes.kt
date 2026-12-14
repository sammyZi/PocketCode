package dev.pocketcode.app

import kotlinx.serialization.Serializable

// OpenCode's own shapes (1.19.6 OpenAPI), only the fields the app reads. Reached through the bridge's /oc passthrough.

@Serializable data class QuestionOption(val label: String, val description: String = "")
@Serializable data class QuestionInfo(val question: String, val header: String = "", val options: List<QuestionOption> = emptyList(), val multiple: Boolean = false, val custom: Boolean = true,
    /** Claude's plan, waiting to be approved: markdown, and "not yet" means keep planning. */
    val plan: Boolean = false)
/** The agent asking the user something (the `question` tool). Answered with one list of labels per question. */
@Serializable data class Question(val id: String, val sessionID: String, val questions: List<QuestionInfo>, val fields: List<FormField> = emptyList())
/** OpenCode 2.x asks with forms: each question's field key, type, and option label -> value, to build the answer. */
@Serializable data class FormField(val key: String, val type: String, val values: Map<String, String> = emptyMap())

@Serializable data class Todo(val content: String, val status: String, val priority: String = "")
/** A Claude Code permission mode (Manual, Accept edits, Plan, Auto, Bypass), as the bridge reports it. */
/** A Claude Code setting besides model and mode (effort, fast mode, …): its choices and current value. */
/** Claude Code background work (a shell, an agent, a monitor): state is running, completed, failed or stopped. */
@Serializable data class BgTask(val id: String, val name: String? = null, val description: String? = null, val state: String = "running",
    val summary: String? = null, val canStop: Boolean = true, val taskType: String? = null, val lastToolName: String? = null)
@Serializable data class ConfigOption(val id: String, val name: String = id, val currentValue: String? = null, val options: List<ConfigChoice> = emptyList())
@Serializable data class ConfigChoice(val value: String, val name: String = value)
@Serializable data class AgentMode(val id: String, val name: String = id, val description: String? = null)
@Serializable data class OcCommand(val name: String, val description: String? = null, val source: String? = null)
@Serializable data class OcAgent(val name: String, val description: String? = null, val mode: String? = null, val hidden: Boolean = false)
@Serializable data class FileNode(val name: String, val path: String, val type: String, val ignored: Boolean = false)
@Serializable data class FileContent(val type: String, val content: String = "", val diff: String? = null)
@Serializable data class FileStatus(val path: String, val added: Int = 0, val removed: Int = 0, val status: String)
@Serializable data class Pty(val id: String, val title: String, val command: String = "", val cwd: String = "", val status: String = "running",
    /** A terminal already open on the computer (Claude Desktop's, Windows Terminal), not one the phone started. */
    val desktop: Boolean = false)
@Serializable data class OcTime(val created: Long = 0, val updated: Long = 0)
@Serializable data class OcShare(val url: String)
@Serializable data class OcSession(val id: String, val title: String = "", val directory: String = "", val parentID: String? = null, val share: OcShare? = null, val time: OcTime = OcTime())

/** Commands the app handles itself, like the TUI's built-ins; everything else in `/` goes to OpenCode's `/command`. */
val builtinCommands = listOf(
    OcCommand("compact", "Summarize the session to free up context"),
    OcCommand("undo", "Revert the last message and its file changes"),
    OcCommand("redo", "Restore what undo reverted"),
    OcCommand("share", "Share the session and copy the link"),
    OcCommand("unshare", "Stop sharing the session"),
    OcCommand("models", "Pick a model"),
    OcCommand("agents", "Pick an agent"),
)
