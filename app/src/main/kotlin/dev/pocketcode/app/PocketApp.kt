package dev.pocketcode.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.ErrorData
import dev.pocketcode.protocol.Event
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.SessionStatus
import dev.pocketcode.protocol.payload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PocketApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var store: Store; private set
    val clients = MutableStateFlow<Map<String, BridgeClient>>(emptyMap())

    /** Session whose chat is on screen; it gets no notifications while the app is in front. */
    @Volatile var visibleSession: String? = null

    private val wasBusy = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    @Volatile private var muted: Set<String> = emptySet()

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        createChannels()
        // Switching between Wi-Fi and mobile data: reconnect at once instead of waiting for the old socket to time out.
        var first = true
        getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                if (first) { first = false; return } // fires once on registering, for the network already up
                clients.value.values.forEach { it.reconnect() }
            }
        })
        scope.launch { store.marks("muted").collect { muted = it } }
        scope.launch {
            store.servers.collect { servers ->
                clients.update { before ->
                    // Gone, or re-paired with a new address or token: drop the old connection.
                    // A new public address alone isn't a change: the client already switched to it.
                    val changed = before.filter { (id, c) -> servers.firstOrNull { it.id == id }?.let { it.copy(remote = null) != c.server.copy(remote = null) } == true }
                    changed.values.forEach { it.stop() }
                    val old = before - changed.keys
                    old.filterKeys { id -> servers.none { it.id == id } }.values.forEach { it.stop(); cacheFor(it.server.id).delete(); java.io.File(filesDir, "cache/chats-${it.server.id}").deleteRecursively() }
                    servers.associate { s ->
                        s.id to (old[s.id] ?: BridgeClient(s, scope, cacheFor(s.id), onRemote = { store.setRemote(s.id, it) }).also { c ->
                            c.start()
                            scope.launch { c.events.collect { notify(c, it) } }
                        })
                    }
                }
            }
        }
    }

    private fun cacheFor(serverId: String) = java.io.File(filesDir, "cache/sessions-$serverId.json")

    fun connectAll() = clients.value.values.forEach { it.start() }
    fun disconnectAll() = clients.value.values.forEach { it.stop() }

    private fun notify(c: BridgeClient, e: Event) {
        val sid = e.sessionId ?: return
        if ("${c.server.id}/$sid" in muted) return
        val title = c.sessions.value.firstOrNull { it.id == sid }?.title?.ifBlank { null } ?: "Session"
        val inFront = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val looking = inFront && visibleSession == sid
        val (channel, head, body) = when (e.type) {
            EventType.APPROVAL_REQUESTED -> e.payload<ApprovalRequested>().let { Triple(CH_APPROVALS, "${it.title} · $title", it.detail) }
            // Answered on the computer or another phone: the notification has nothing left to ask.
            EventType.APPROVAL_RESOLVED -> { runCatching { NotificationManagerCompat.from(this).cancel(sid.hashCode()) }; return }
            EventType.SESSION_STATUS -> {
                val busy = e.payload<SessionStatus>().busy
                val finished = wasBusy.put(sid, busy) == true && !busy
                if (!finished) return
                // Finished while you weren't looking: it shows as unread in the list, like a new message.
                if (!looking) scope.launch { store.mark("unread", "${c.server.id}/$sid", true) }
                Triple(CH_ACTIVITY, "Agent finished", title)
            }
            // Plan approval and Claude's questions come as questions; they wait for you like an approval does.
            EventType.OC_EVENT -> {
                if (e.data["type"]?.jsonPrimitive?.content != "question.asked") return
                val q = e.data["properties"]?.jsonObject?.get("questions")?.jsonArray?.firstOrNull()?.jsonObject
                Triple(CH_APPROVALS, "${q?.get("header")?.jsonPrimitive?.contentOrNull ?: "Claude is asking"} · $title",
                    q?.get("question")?.jsonPrimitive?.contentOrNull?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim('#', '*', ' ') ?: "Waiting for your answer")
            }
            EventType.ERROR -> Triple(CH_ACTIVITY, "Agent error · $title", e.payload<ErrorData>().message)
            else -> return
        }
        if (looking) return
        val open = PendingIntent.getActivity(
            this,
            sid.hashCode(),
            Intent(this, MainActivity::class.java).putExtra(EXTRA_SERVER, c.server.id).putExtra(EXTRA_SESSION, sid)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(head)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(if (channel == CH_APPROVALS) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_STATUS)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(sid.hashCode(), n) } // no-op without POST_NOTIFICATIONS
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_APPROVALS, "Approvals", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_ACTIVITY, "Agent activity", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_LINK, "Connection", NotificationManager.IMPORTANCE_MIN))
    }

    companion object {
        const val CH_APPROVALS = "approvals"
        const val CH_ACTIVITY = "activity"
        const val CH_LINK = "link"
        const val EXTRA_SERVER = "server"
        const val EXTRA_SESSION = "session"
    }
}

val Context.app get() = applicationContext as PocketApp
