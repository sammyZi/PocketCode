package dev.pocketcode.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

/**
 * Pages of this computer's own servers for the phone's browser. Only loopback addresses: the bridge is not a way
 * into the rest of the network.
 */
object Preview {
    class Page(val status: Int, val type: String?, val headers: List<Pair<String, String>>, val body: ByteArray)

    /** Request headers passed on to the page's server. */
    val forwarded = setOf("accept", "accept-language", "content-type", "cookie", "x-requested-with", "range", "if-none-match", "if-modified-since")
    /** Response headers passed back, besides the type. */
    private val returned = setOf("set-cookie", "cache-control", "etag", "last-modified", "location", "content-range", "accept-ranges")

    fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): Page {
        val u = URI(url)
        require(u.scheme == "http" || u.scheme == "https") { "Only web addresses" }
        require(u.host?.lowercase()?.trim('[', ']') in setOf("localhost", "127.0.0.1", "::1", "0.0.0.0")) { "Only this computer's own servers (localhost)" }
        val c = URI(u.scheme, u.userInfo, if (u.host == "0.0.0.0") "127.0.0.1" else u.host, u.port, u.path, u.query, null).toURL().openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 5_000; c.readTimeout = 60_000
        c.requestMethod = method
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (body != null && method != "GET") { c.doOutput = true; c.outputStream.use { it.write(body) } }
        val status = c.responseCode
        val bytes = (if (status >= 400) c.errorStream else c.inputStream)?.use { it.readBytes() } ?: ByteArray(0)
        val back = c.headerFields.filterKeys { it != null && it.lowercase() in returned }.flatMap { (k, vs) -> vs.map { k to it } }
        return Page(status, c.contentType, back, bytes)
    }

    /** The project's dev servers from `.claude/launch.json` (as Claude Code Desktop reads them): name and address. */
    fun servers(folder: String): JsonArray = buildJsonArray {
        val f = File(folder, ".claude/launch.json").takeIf { it.isFile } ?: return@buildJsonArray
        val root = runCatching { Json.parseToJsonElement(f.readText()) as JsonObject }.getOrNull() ?: return@buildJsonArray
        (root["configurations"] as? JsonArray)?.forEach { c ->
            val o = c as? JsonObject ?: return@forEach
            val url = (o["url"] as? JsonPrimitive)?.content ?: (o["port"] as? JsonPrimitive)?.content?.let { "http://localhost:$it" } ?: return@forEach
            add(buildJsonObject { put("name", (o["name"] as? JsonPrimitive)?.content ?: url); put("url", url) })
        }
    }
}
