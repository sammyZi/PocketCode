package dev.pocketcode.bridge

import dev.pocketcode.protocol.Event
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.time.Instant

/**
 * Stamps drafts with a monotonic id and keeps the latest ones for replay (FR-10.3).
 * ponytail: in-memory ring of 5,000 events, lost on bridge restart; clients then reload history over REST.
 */
class Hub(private val capacity: Int = 5_000) {
    private val ring = ArrayDeque<Event>()
    private var nextId = 1L
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 1_024)
    val events: SharedFlow<Event> = _events

    suspend fun publish(d: Draft) {
        val e = synchronized(ring) {
            Event(nextId++, d.sessionId, type = d.type, ts = Instant.now().toString(), data = d.data).also {
                ring.addLast(it)
                if (ring.size > capacity) ring.removeFirst()
            }
        }
        _events.emit(e)
    }

    /** This run's recent live events for one session (what's running, approvals waiting), for someone joining late. */
    fun recent(sessionId: String): List<Event> = synchronized(ring) { ring.filter { it.sessionId == sessionId } }

    /** Random per bridge run: ids from another run mean nothing here. */
    val epoch: String = java.util.UUID.randomUUID().toString()

    /**
     * Events after [lastId] from this [clientEpoch], or null when the client must reload history over REST
     * (events fell out of the ring, or the bridge restarted). lastId 0 = fresh client, live events only.
     */
    fun since(lastId: Long, clientEpoch: String?): List<Event>? = synchronized(ring) {
        if (lastId <= 0) return@synchronized emptyList()
        if (clientEpoch != epoch) return@synchronized null
        val oldest = ring.firstOrNull()?.id ?: return@synchronized emptyList()
        if (lastId < oldest - 1) null else ring.filter { it.id > lastId }
    }
}
