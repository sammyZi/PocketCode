package dev.pocketcode.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** One JSON config for bridge and app, so both sides agree on unknown keys and defaults. */
val ProtocolJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

/**
 * Unified event (PRD §11). `id` is monotonic across the bridge, so it is also monotonic per session
 * and a client can resume with the last id it saw. History replays use id = 0.
 */
@Serializable
data class Event(
    val id: Long,
    val sessionId: String? = null,
    val agent: String = "opencode",
    val type: String,
    val ts: String,
    val data: JsonObject = JsonObject(emptyMap()),
)

object EventType {
    const val SESSION_STARTED = "session.started"
    const val SESSION_ENDED = "session.ended"
    const val SESSION_STATUS = "session.status"
    const val MESSAGE_DELTA = "message.delta"
    const val MESSAGE_FINAL = "message.final"
    const val TOOL_CALL = "tool.call"
    const val DIFF_UPDATED = "diff.updated"
    const val APPROVAL_REQUESTED = "approval.requested"
    const val APPROVAL_RESOLVED = "approval.resolved"
    const val USAGE_UPDATED = "usage.updated"
    const val ERROR = "error"
    const val HEARTBEAT = "heartbeat"
    /** Any other OpenCode event, passed through as `{type, properties}` (questions, todos, PTYs, MCP, LSP, ...). */
    const val OC_EVENT = "oc.event"
}

/**
 * `text` is the part's full text so far, not a fragment: replaying or dropping a frame can't corrupt it.
 * ponytail: resends the whole part each update; switch to true deltas if bandwidth on long replies matters.
 */
@Serializable
data class MessageDelta(val messageId: String, val partId: String, val role: String, val text: String, val reasoning: Boolean = false, val image: String? = null)

@Serializable
data class MessageFinal(val messageId: String, val role: String, val model: String? = null, val error: String? = null)

/** Sent inside `message.final` under the key `usage`, and on its own as `usage.updated`. */
@Serializable
data class Usage(val provider: String, val model: String, val inputTokens: Long, val outputTokens: Long, val cost: Double)

@Serializable
data class ToolCall(
    val messageId: String,
    val partId: String,
    val name: String,
    val title: String? = null,
    val input: String = "",
    val status: ToolStatus,
    val output: String? = null,
    /** For a file edit: what changed, as a unified diff (one hunk per edit), for "+3 −1" and the coloured lines. */
    val patch: String? = null,
)

@Serializable
enum class ToolStatus { PENDING, RUNNING, DONE, FAILED }

@Serializable
data class SessionStatus(val busy: Boolean, val message: String? = null)

@Serializable
data class DiffUpdated(val files: List<FileDiff>)

@Serializable
data class FileDiff(val path: String, val diff: String, val additions: Int, val deletions: Int)

@Serializable
data class ApprovalRequested(
    val approvalId: String,
    val kind: String,
    val title: String,
    /** Full, untruncated command or path list (FR-4.1). */
    val detail: String,
    val risk: Risk,
    val toolName: String? = null,
    val options: List<String> = listOf(Decision.ONCE, Decision.ALWAYS, Decision.REJECT),
    /** For a file edit: the change, as a unified diff, so it's seen before it's allowed. */
    val patch: String? = null,
)

@Serializable
data class ApprovalResolved(val approvalId: String, val decision: String, val source: String)

@Serializable
data class ErrorData(val code: String, val message: String, val retryable: Boolean = false)

/** `epoch` changes when the bridge restarts; `resync` = the client's ids are gone, reload history over REST. */
@Serializable
data class Heartbeat(val serverTime: String, val epoch: String, val resync: Boolean = false)

object Decision {
    const val ONCE = "once"
    const val ALWAYS = "always"
    const val REJECT = "reject"
}

/** Client → bridge over the WebSocket. Session CRUD goes over REST. */
@Serializable
data class Command(val type: String, val sessionId: String? = null, val data: JsonObject = JsonObject(emptyMap()))

object CommandType {
    const val RESUME = "session.resume"
    const val PROMPT = "prompt.send"
    const val INTERRUPT = "turn.interrupt"
    const val APPROVAL_RESPOND = "approval.respond"
    /** Claude Code: switch the session's permission mode (default, acceptEdits, plan, auto, bypassPermissions). */
    const val SET_MODE = "session.mode"
    const val SET_CONFIG = "session.config"
}

@Serializable data class SetMode(val modeId: String)
/** A Claude Code session setting other than model and mode: effort, fast mode, … */
@Serializable data class SetConfig(val configId: String, val value: String)

@Serializable data class Resume(val lastEventId: Long, val epoch: String? = null)

@Serializable data class Prompt(val text: String, val model: ModelRef? = null, val agent: String? = null, val files: List<Attachment> = emptyList())

/** A file sent with a prompt; [url] is a `data:` URL. */
@Serializable data class Attachment(val mime: String, val filename: String, val url: String)

@Serializable data class ApprovalRespond(val approvalId: String, val decision: String)

// ---- REST shapes ----

@Serializable
data class SessionInfo(val id: String, val title: String, val directory: String, val updatedAt: Long, val agent: String = "opencode")

/** [agent]: "opencode" (default), "claude" or "grok", from [BridgeInfo.agents]. */
/** [worktree]: start it in a new git worktree of the folder's repository (its own branch and files), like Claude Code. */
@Serializable data class CreateSession(val title: String? = null, val directory: String? = null, val agent: String? = null, val worktree: Boolean = false)

@Serializable data class RenameSession(val title: String)

@Serializable data class ModelRef(val providerId: String, val modelId: String)

/** [free]: the provider charges nothing for it ($0 in and out). */
@Serializable data class ModelInfo(val providerId: String, val modelId: String, val name: String, val free: Boolean = false)

@Serializable data class PairRequest(val pairToken: String, val deviceName: String)

@Serializable data class PairResponse(val deviceToken: String, val bridgeName: String)

/** [remote]: the computer's public address (a Cloudflare tunnel) while "away from Wi-Fi" is on; it changes each time it opens. */
@Serializable data class BridgeInfo(val name: String, val version: String, val agents: List<String>, val defaultDirectory: String, val remote: String? = null)

inline fun <reified T> Event.payload(): T = ProtocolJson.decodeFromJsonElement(data)

inline fun <reified T> Command.payload(): T = ProtocolJson.decodeFromJsonElement(data)

inline fun <reified T> toData(value: T): JsonObject = ProtocolJson.encodeToJsonElement(value).jsonObject

/** One approval decision, as the bridge appends it to ~/.pocketcode/audit.jsonl (FR-4.4). */
@Serializable
data class AuditEntry(
    val ts: String,
    val sessionId: String?,
    val approvalId: String,
    val kind: String,
    val title: String,
    val detail: String,
    val risk: Risk,
    val decision: String,
    /** phone, keyboard (answered on the computer) or rule (an allow rule answered it). */
    val source: String,
)

/** "Always allow" for one project: requests of [kind] whose patterns all match [pattern] are approved (FR-4.5). */
@Serializable
data class AllowRule(val directory: String, val kind: String, val pattern: String, val addedAt: String)
