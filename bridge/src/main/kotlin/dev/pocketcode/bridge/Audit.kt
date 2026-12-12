package dev.pocketcode.bridge

import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.ApprovalResolved
import dev.pocketcode.protocol.AuditEntry
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.Risk
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** Appends every approval decision to a JSON-lines file (FR-4.4): what was asked, the answer, and who gave it. */
class Audit(private val file: File) {
    private val asked = ConcurrentHashMap<String, Pair<String?, ApprovalRequested>>()

    fun observe(d: Draft) {
        when (d.type) {
            EventType.APPROVAL_REQUESTED -> ProtocolJson.decodeFromJsonElement<ApprovalRequested>(d.data).let { asked[it.approvalId] = d.sessionId to it }
            EventType.APPROVAL_RESOLVED -> {
                val r = ProtocolJson.decodeFromJsonElement<ApprovalResolved>(d.data)
                val (sid, q) = asked.remove(r.approvalId) ?: (d.sessionId to null)
                append(
                    AuditEntry(
                        Instant.now().toString(), sid, r.approvalId, q?.kind ?: "unknown", q?.title ?: "Approval",
                        q?.detail.orEmpty(), q?.risk ?: Risk.WRITE, r.decision, r.source,
                    ),
                )
            }
        }
    }

    @Synchronized
    private fun append(e: AuditEntry) = file.appendText(ProtocolJson.encodeToString(AuditEntry.serializer(), e) + "\n")

    /** Newest first. ponytail: reads the whole file; rotate it when it outgrows a few MB. */
    @Synchronized
    fun recent(limit: Int): List<AuditEntry> {
        if (!file.exists()) return emptyList()
        return file.readLines().asReversed().asSequence()
            .mapNotNull { runCatching { ProtocolJson.decodeFromString(AuditEntry.serializer(), it) }.getOrNull() }
            .take(limit).toList()
    }
}
