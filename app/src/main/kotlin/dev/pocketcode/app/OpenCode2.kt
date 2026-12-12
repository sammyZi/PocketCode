package dev.pocketcode.app

import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.ApprovalResolved
import dev.pocketcode.protocol.ErrorData
import dev.pocketcode.protocol.Event
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.MessageFinal
import dev.pocketcode.protocol.SessionInfo
import dev.pocketcode.protocol.SessionStatus
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import dev.pocketcode.protocol.Usage
import dev.pocketcode.protocol.classifyRisk
import dev.pocketcode.protocol.toData
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * OpenCode 2.x, reached directly (no bridge): its sessions, messages and live events turned into the app's unified
 * events, so the chat screen works the same over either. Text and reasoning are keyed `<message>:t<n>` / `:r<n>` (the
 * n-th of that kind in the message, which is OpenCode's `ordinal`), tools by their call id, the same way in history and
 * live, so a chat opened mid-reply keeps updating the same rows.
 */
object OpenCode2 {
    fun session(o: JsonObject) = SessionInfo(
        id = o.str("id").orEmpty(),
        title = o.str("title").orEmpty(),
        directory = o.obj("location")?.str("directory").orEmpty(),
        updatedAt = o.obj("time")?.num("updated")?.toLong() ?: 0,
    )

    /** A session's messages (oldest first) as the events that rebuild its chat. */
    fun history(sessionId: String, messages: List<JsonObject>): List<Event> = messages.flatMap { m ->
        val id = m.str("id").orEmpty()
        when (m.str("type")) {
            "user" -> listOf(ev(sessionId, EventType.MESSAGE_DELTA, toData(MessageDelta(id, "$id:t0", "user", m.str("text").orEmpty()))))
            "assistant" -> {
                val seen = HashMap<String, Int>()
                val parts = m["content"]?.jsonArray.orEmpty().mapNotNull { c ->
                    val t = c.jsonObject.str("type").orEmpty()
                    val n = seen[t] ?: 0
                    seen[t] = n + 1
                    part(sessionId, id, n, c.jsonObject)
                }
                val model = m.obj("model")?.str("id")
                val error = m.obj("error")?.str("message")
                parts + ev(sessionId, EventType.MESSAGE_FINAL, finalData(id, model, error, m.obj("model"), m.num("cost"), m.obj("tokens")))
            }
            "shell" -> listOf(shellCall(sessionId, id, m.str("command").orEmpty(), m.str("status"), m.obj("output")?.str("output")))
            "synthetic" -> listOf(ev(sessionId, EventType.MESSAGE_DELTA, toData(MessageDelta(id, "$id:t0", "assistant", m.str("text").orEmpty()))))
            else -> emptyList()
        }
    }

    private fun part(sid: String, msg: String, i: Int, c: JsonObject): Event? = when (c.str("type")) {
        "text" -> ev(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(msg, "$msg:t$i", "assistant", c.str("text").orEmpty())))
        "reasoning" -> ev(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(msg, "$msg:r$i", "assistant", c.str("text").orEmpty(), reasoning = true)))
        "tool" -> {
            val st = c.obj("state")
            val status = when (st?.str("status")) {
                "completed" -> ToolStatus.DONE
                "error" -> ToolStatus.FAILED
                "running" -> ToolStatus.RUNNING
                else -> ToolStatus.PENDING
            }
            val output = if (status == ToolStatus.FAILED) st?.obj("error")?.str("message") else contentText(st?.get("content"))
            tool(sid, msg, c.str("id").orEmpty(), c.str("name") ?: "tool", st?.get("input"), status, output, st?.obj("metadata"))
        }
        else -> null
    }

    /** Pending approvals (`/permission`) as the requests the chat shows. */
    fun approval(p: JsonObject): Event {
        val kind = p.str("action") ?: "unknown"
        val resources = p["resources"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        // Edits come with their patch; show it, so the phone sees exactly what will change.
        val patches = p.obj("metadata")?.get("files")?.let { it as? JsonArray }?.mapNotNull { (it as? JsonObject)?.str("patch") }.orEmpty()
        val detail = p.obj("metadata")?.str("command") ?: patches.joinToString("\n").ifEmpty { resources.joinToString("\n").ifEmpty { p.str("message").orEmpty() } }
        val title = when (kind) {
            "bash", "shell" -> "Run a command"
            "edit", "write", "patch" -> "Edit files"
            "read" -> "Read files"
            "webfetch" -> "Fetch a web page"
            "external_directory" -> "Access a folder outside the project"
            else -> p.str("message") ?: "Allow $kind"
        }
        return ev(p.str("sessionID"), EventType.APPROVAL_REQUESTED, toData(ApprovalRequested(p.str("id").orEmpty(), kind, title, detail, classifyRisk(kind, detail), kind)))
    }

    /**
     * A form (2.x's way of asking the user) as the app's question card: one question per field, options from the
     * field's choices (yes/no for booleans). [Question.fields] keeps the keys and types to build the answer.
     */
    fun form(f: JsonObject): Question? {
        val fields = f["fields"]?.jsonArray?.map { it.jsonObject }?.filter { it.str("type") != "external" && it["hidden"]?.jsonPrimitive?.contentOrNull != "true" }.orEmpty()
        if (fields.isEmpty()) return null
        return Question(
            id = f.str("id").orEmpty(),
            sessionID = f.str("sessionID").orEmpty(),
            questions = fields.map { x ->
                val type = x.str("type").orEmpty()
                val options = when (type) {
                    "boolean" -> listOf(QuestionOption("Yes"), QuestionOption("No"))
                    else -> x["options"]?.jsonArray?.map { o -> QuestionOption(o.jsonObject.str("label").orEmpty(), o.jsonObject.str("description").orEmpty()) }.orEmpty()
                }
                QuestionInfo(
                    question = x.str("title") ?: x.str("key").orEmpty(),
                    header = x.str("description").orEmpty(),
                    options = options,
                    multiple = type == "multiselect",
                    custom = options.isEmpty() || x["custom"]?.jsonPrimitive?.contentOrNull == "true",
                )
            },
            fields = fields.map { x ->
                FormField(x.str("key").orEmpty(), x.str("type").orEmpty(), x["options"]?.jsonArray?.associate { o -> o.jsonObject.str("label").orEmpty() to o.jsonObject.str("value").orEmpty() }.orEmpty())
            },
        )
    }

    /** The app's answers (labels per question) as a 2.x form answer `{key: value}`. */
    fun formAnswer(q: Question, answers: List<List<String>>): JsonObject = buildJsonObject {
        q.fields.forEachIndexed { i, f ->
            val picked = answers.getOrNull(i).orEmpty()
            val value: JsonElement = when (f.type) {
                "boolean" -> JsonPrimitive(picked.firstOrNull() == "Yes")
                "number", "integer" -> JsonPrimitive(picked.firstOrNull()?.toDoubleOrNull() ?: return@forEachIndexed)
                "multiselect" -> JsonArray(picked.map { JsonPrimitive(f.values[it] ?: it) })
                else -> JsonPrimitive(picked.firstOrNull()?.let { f.values[it] ?: it } ?: return@forEachIndexed)
            }
            put(f.key, value)
        }
    }

    /** Turns OpenCode's live event stream into app events; keeps the text so far per part, since 2.x sends deltas. */
    class Live {
        private val text = HashMap<String, StringBuilder>()
        private val tools = HashMap<String, String>() // call id -> tool name
        private val inputs = HashMap<String, JsonElement>() // call id -> input, which only `called` carries
        private val models = HashMap<String, JsonObject>() // message id -> model ref

        /** Returns the app events for one 2.x event; [reload] is set when the session must be fetched again. */
        fun translate(e: JsonObject): Result {
            val type = e.str("type").orEmpty()
            val d = e.obj("data") ?: JsonObject(emptyMap())
            val sid = d.str("sessionID")
            val msg = d.str("assistantMessageID").orEmpty()
            fun one(t: String, data: JsonObject) = Result(listOf(ev(sid, t, data)))
            return when (type) {
                "session.text.delta", "session.reasoning.delta" -> {
                    val key = key(type, msg, d)
                    val sb = text.getOrPut(key) { StringBuilder() }.append(d.str("delta").orEmpty())
                    one(EventType.MESSAGE_DELTA, toData(MessageDelta(msg, key, "assistant", sb.toString(), reasoning = type.startsWith("session.reasoning"))))
                }
                "session.text.ended", "session.reasoning.ended" -> {
                    val key = key(type, msg, d)
                    val full = d.str("text") ?: text[key]?.toString().orEmpty()
                    text.remove(key)
                    one(EventType.MESSAGE_DELTA, toData(MessageDelta(msg, key, "assistant", full, reasoning = type.startsWith("session.reasoning"))))
                }
                "session.tool.input.started" -> {
                    tools[d.str("id").orEmpty()] = d.str("name") ?: "tool"
                    Result(listOf(tool(sid, msg, d.str("id").orEmpty(), d.str("name") ?: "tool", null, ToolStatus.PENDING, null, null)))
                }
                "session.tool.called" -> {
                    d["input"]?.let { inputs[d.str("id").orEmpty()] = it }
                    Result(listOf(tool(sid, msg, d.str("id").orEmpty(), toolName(d), d["input"], ToolStatus.RUNNING, null, null)))
                }
                "session.tool.success" -> Result(listOf(tool(sid, msg, d.str("id").orEmpty(), toolName(d), inputs.remove(d.str("id")), ToolStatus.DONE, contentText(d["content"]), d.obj("metadata"))))
                "session.tool.failed" -> Result(listOf(tool(sid, msg, d.str("id").orEmpty(), toolName(d), inputs.remove(d.str("id")), ToolStatus.FAILED, d.obj("error")?.str("message"), d.obj("metadata"))))
                "session.step.started" -> { d.obj("model")?.let { models[msg] = it }; Result(emptyList()) }
                "session.step.ended" -> one(EventType.MESSAGE_FINAL, finalData(msg, models[msg]?.str("id"), null, models[msg], d.num("cost"), d.obj("tokens")))
                "session.execution.started" -> one(EventType.SESSION_STATUS, toData(SessionStatus(true)))
                "session.execution.succeeded", "session.execution.interrupted", "session.idle" -> one(EventType.SESSION_STATUS, toData(SessionStatus(false)))
                "session.execution.failed" -> Result(listOf(
                    ev(sid, EventType.ERROR, toData(ErrorData(d.obj("error")?.str("type") ?: "failed", d.obj("error")?.str("message") ?: "The agent stopped with an error"))),
                    ev(sid, EventType.SESSION_STATUS, toData(SessionStatus(false))),
                ))
                "SessionStatusUpdated", "session.status" -> {
                    val st = d.obj("status")
                    one(EventType.SESSION_STATUS, toData(SessionStatus(st?.str("type") != "idle", st?.str("message"))))
                }
                "session.inbox.enqueued" -> {
                    val item = d.obj("item")
                    if (item?.str("type") != "user") Result(emptyList())
                    else one(EventType.MESSAGE_DELTA, toData(MessageDelta(d.str("inboxID").orEmpty(), "${d.str("inboxID")}:t0", "user", item.obj("payload")?.str("text").orEmpty())))
                }
                "session.shell.started", "session.shell.ended" -> {
                    val sh = d.obj("shell")
                    Result(listOf(shellCall(sid, sh?.str("id").orEmpty(), sh?.str("command").orEmpty(), sh?.str("status"), d.obj("output")?.str("output"))))
                }
                "permission.asked" -> Result(listOf(approval(d)))
                "permission.replied" -> one(EventType.APPROVAL_RESOLVED, toData(ApprovalResolved(d.str("requestID").orEmpty(), d.str("reply").orEmpty(), "computer")))
                "form.created" -> {
                    val q = d.obj("form")?.let(::form) ?: return Result(emptyList())
                    Result(listOf(ev(q.sessionID, EventType.OC_EVENT, buildJsonObject {
                        put("type", "question.asked")
                        put("properties", dev.pocketcode.protocol.ProtocolJson.encodeToJsonElement(Question.serializer(), q))
                    })))
                }
                "form.replied", "form.cancelled" -> one(EventType.OC_EVENT, buildJsonObject {
                    put("type", "question.replied")
                    put("properties", buildJsonObject { put("requestID", d.str("id") ?: d.obj("form")?.str("id")) })
                })
                "session.created", "session.deleted", "session.renamed", "session.forked", "session.archived", "session.moved" ->
                    Result(emptyList(), sessionsChanged = true)
                "session.revert.staged", "session.revert.cleared", "session.revert.committed", "session.compaction.ended" ->
                    Result(emptyList(), reload = sid)
                else -> Result(emptyList())
            }
        }

        private fun key(type: String, msg: String, d: JsonObject) =
            "$msg:${if (type.startsWith("session.reasoning")) "r" else "t"}${d.num("ordinal")?.toInt() ?: 0}"

        private fun toolName(d: JsonObject) = tools[d.str("id")] ?: d.str("name") ?: "tool"

        data class Result(val events: List<Event>, val reload: String? = null, val sessionsChanged: Boolean = false)
    }

    private fun tool(sid: String?, msg: String, id: String, name: String, input: JsonElement?, status: ToolStatus, output: String?, metadata: JsonObject?): Event {
        val i = input as? JsonObject
        val inputText = i?.str("command") ?: i?.str("filePath") ?: i?.str("path") ?: i?.str("pattern") ?: i?.str("url")
            ?: (input as? JsonPrimitive)?.contentOrNull ?: input?.toString().orEmpty()
        // ponytail: output capped at 4k chars per event, like the bridge; the file viewer is where full output belongs
        return ev(sid, EventType.TOOL_CALL, toData(ToolCall(msg, id, name, metadata?.str("title"), inputText, status, output?.take(4_000))))
    }

    private fun shellCall(sid: String?, id: String, command: String, status: String?, output: String?) = ev(
        sid, EventType.TOOL_CALL,
        toData(ToolCall(id, id, "bash", null, command, if (status == "running") ToolStatus.RUNNING else if (status == "exited") ToolStatus.DONE else ToolStatus.FAILED, output?.take(4_000))),
    )

    private fun finalData(id: String, model: String?, error: String?, modelRef: JsonObject?, cost: Double?, tokens: JsonObject?): JsonObject {
        val base = toData(MessageFinal(id, "assistant", model, error))
        if (modelRef == null || tokens == null) return base
        val usage = Usage(modelRef.str("providerID").orEmpty(), modelRef.str("id").orEmpty(), tokens.num("input")?.toLong() ?: 0, tokens.num("output")?.toLong() ?: 0, cost ?: 0.0)
        return JsonObject(base + ("usage" to dev.pocketcode.protocol.ProtocolJson.encodeToJsonElement(Usage.serializer(), usage)))
    }

    private fun contentText(c: JsonElement?): String? = (c as? JsonArray)?.mapNotNull { x ->
        val o = x.jsonObject
        if (o.str("type") == "text") o.str("text") else o.str("name") ?: o.str("uri")
    }?.joinToString("\n")?.ifEmpty { null }

    private fun ev(sid: String?, type: String, data: JsonObject) = Event(0, sid, type = type, ts = Instant.now().toString(), data = data)
}

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
internal fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
