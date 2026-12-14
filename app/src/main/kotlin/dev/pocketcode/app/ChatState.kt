package dev.pocketcode.app

import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.ApprovalResolved
import dev.pocketcode.protocol.DiffUpdated
import dev.pocketcode.protocol.ErrorData
import dev.pocketcode.protocol.Event
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.FileDiff
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.MessageFinal
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.SessionStatus
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.Usage
import dev.pocketcode.protocol.payload
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

@kotlinx.serialization.Serializable sealed interface Item { val key: String }
@kotlinx.serialization.Serializable data class TextItem(override val key: String, val role: String, val text: String, val reasoning: Boolean = false, val local: Boolean = false, val messageId: String = "") : Item
@kotlinx.serialization.Serializable data class ToolItem(override val key: String, val call: ToolCall) : Item
/** An image in the chat, as a `data:` URL: what the user attached, here or in Claude Desktop. */
@kotlinx.serialization.Serializable data class ImageItem(override val key: String, val role: String, val url: String) : Item
@kotlinx.serialization.Serializable data class NoticeItem(override val key: String, val text: String) : Item

/** Everything one chat screen shows, rebuilt from unified events by [reduce]. */
data class ChatState(
    val items: List<Item> = emptyList(),
    val busy: Boolean = false,
    val approvals: List<ApprovalRequested> = emptyList(),
    val diff: List<FileDiff> = emptyList(),
    val usage: Usage? = null,
    val questions: List<Question> = emptyList(),
    val todos: List<Todo> = emptyList(),
    /** Claude Code only: the session's permission mode and the ones it offers. */
    val mode: String? = null,
    val modes: List<AgentMode> = emptyList(),
    /** Claude Code: effort, fast mode and other settings; its slash commands; context window used of size. */
    val config: List<ConfigOption> = emptyList(),
    val commands: List<OcCommand> = emptyList(),
    val context: Pair<Long, Long>? = null,
    /** Claude Code's suggested next prompt, offered under the chat when it's idle. */
    val suggestion: String? = null,
    /** Claude Code's background tasks in this session. */
    val tasks: List<BgTask> = emptyList(),
    /** When the current turn started, for the activity line's seconds (one count per turn, like Claude Code). */
    val busySince: Long = 0,
)

fun ChatState.reduce(e: Event): ChatState = when (e.type) {
    EventType.MESSAGE_DELTA -> {
        val d = e.payload<MessageDelta>()
        if (d.image != null) return upsert(ImageItem(d.partId, d.role, d.image!!))
        val base = if (d.role == "user") dropLocal(d.text) else this
        base.upsert(TextItem(d.partId, d.role, d.text, d.reasoning, messageId = d.messageId))
    }
    EventType.TOOL_CALL -> e.payload<ToolCall>().let { upsert(ToolItem(it.partId, it)) }
    EventType.MESSAGE_FINAL -> {
        val f = e.payload<MessageFinal>()
        val usage = e.data["usage"]?.let { ProtocolJson.decodeFromJsonElement(Usage.serializer(), it) } ?: usage
        val withUsage = copy(usage = usage)
        if (f.error != null) withUsage.upsert(NoticeItem("final-${f.messageId}", f.error!!)) else withUsage
    }
    EventType.SESSION_STATUS -> e.payload<SessionStatus>().busy.let { b -> copy(busy = b, busySince = if (b && !busy) System.currentTimeMillis() else busySince) }
    EventType.APPROVAL_REQUESTED -> e.payload<ApprovalRequested>().let { a -> copy(approvals = approvals.filterNot { it.approvalId == a.approvalId } + a) }
    EventType.APPROVAL_RESOLVED -> e.payload<ApprovalResolved>().let { r -> copy(approvals = approvals.filterNot { it.approvalId == r.approvalId }) }
    EventType.DIFF_UPDATED -> copy(diff = e.payload<DiffUpdated>().files)
    // An error ends what was going on (a prompt the computer refused): not busy, no prompt left waiting for its echo.
    EventType.ERROR -> withoutLocal().upsert(NoticeItem("error-${e.id}-${e.ts}", e.payload<ErrorData>().message))
    EventType.OC_EVENT -> {
        val p = e.data["properties"]?.jsonObject ?: JsonObject(emptyMap())
        when (e.data["type"]?.jsonPrimitive?.content) {
            "question.asked" -> ProtocolJson.decodeFromJsonElement(Question.serializer(), p).let { q -> copy(questions = questions.filterNot { it.id == q.id } + q) }
            "question.replied", "question.rejected" -> copy(questions = questions.filterNot { it.id == p["requestID"]?.jsonPrimitive?.content })
            "claude.mode" -> copy(
                mode = p["modeId"]?.jsonPrimitive?.content,
                modes = p["modes"]?.let { ProtocolJson.decodeFromJsonElement(ListSerializer(AgentMode.serializer()), it) } ?: modes,
            )
            "claude.tasks" -> copy(tasks = p["tasks"]?.let { runCatching { ProtocolJson.decodeFromJsonElement(ListSerializer(BgTask.serializer()), it) }.getOrNull() } ?: tasks)
            "claude.suggestion" -> copy(suggestion = p["text"]?.jsonPrimitive?.contentOrNull?.ifBlank { null })
            "claude.config" -> copy(config = p["options"]?.let { ProtocolJson.decodeFromJsonElement(ListSerializer(ConfigOption.serializer()), it) } ?: config)
            "claude.commands" -> copy(commands = p["commands"]?.let { ProtocolJson.decodeFromJsonElement(ListSerializer(OcCommand.serializer()), it) } ?: commands)
            "claude.context" -> copy(context = (p["used"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L) to (p["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L))
            "todo.updated" -> copy(todos = p["todos"]?.let { ProtocolJson.decodeFromJsonElement(ListSerializer(Todo.serializer()), it) } ?: todos)
            else -> this
        }
    }
    else -> this
}

/** Prompts still waiting for their echo, taken back, and not busy: the prompt didn't go through. */
fun ChatState.withoutLocal() = copy(items = items.filterNot { it is TextItem && it.local }, busy = false)

fun ChatState.withLocalPrompt(text: String) = copy(items = items + TextItem("local-${System.nanoTime()}", "user", text, local = true), busy = true,
    busySince = if (busy) busySince else System.currentTimeMillis())

/** Removes the optimistic copy of a prompt once the agent echoes it back. */
private fun ChatState.dropLocal(text: String): ChatState {
    val i = items.indexOfFirst { it is TextItem && it.local && it.text.trim() == text.trim() }
    return if (i < 0) this else copy(items = items.toMutableList().apply { removeAt(i) })
}

// ponytail: linear search from the end; updates land near the end, so this stays cheap until sessions get huge.
private fun ChatState.upsert(item: Item): ChatState {
    val i = items.indexOfLast { it.key == item.key }
    return copy(items = if (i < 0) items + item else items.toMutableList().also { it[i] = item })
}

// ---- unified diff ----

enum class LineKind { ADD, DEL, CTX, HUNK }

/** [hl] is the changed span inside the line, for word-level highlighting (FR-3.1). */
data class DiffLine(val kind: LineKind, val text: String, val hl: IntRange? = null)

fun parseDiff(patch: String): List<DiffLine> {
    val lines = patch.lines().dropWhile { !it.startsWith("@@") }.filterNot { it.startsWith("\\ No newline") }
    val out = lines.map {
        when {
            it.startsWith("@@") -> DiffLine(LineKind.HUNK, it)
            it.startsWith("+") -> DiffLine(LineKind.ADD, it.drop(1))
            it.startsWith("-") -> DiffLine(LineKind.DEL, it.drop(1))
            else -> DiffLine(LineKind.CTX, it.drop(1))
        }
    }.toMutableList()
    // Pair each run of deletions with the additions right after it, line by line.
    var i = 0
    while (i < out.size) {
        if (out[i].kind != LineKind.DEL) { i++; continue }
        val delStart = i
        while (i < out.size && out[i].kind == LineKind.DEL) i++
        val addStart = i
        while (i < out.size && out[i].kind == LineKind.ADD) i++
        for (k in 0 until minOf(addStart - delStart, i - addStart)) {
            val (a, b) = changedSpans(out[delStart + k].text, out[addStart + k].text)
            out[delStart + k] = out[delStart + k].copy(hl = a)
            out[addStart + k] = out[addStart + k].copy(hl = b)
        }
    }
    return out
}

/** Common prefix/suffix trim: what is left in each line is what changed. */
fun changedSpans(old: String, new: String): Pair<IntRange?, IntRange?> {
    var p = 0
    while (p < old.length && p < new.length && old[p] == new[p]) p++
    var s = 0
    while (s < old.length - p && s < new.length - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
    fun span(len: Int) = (p until len - s).takeUnless { it.isEmpty() }
    return span(old.length) to span(new.length)
}
