package dev.pocketcode.app

/**
 * Carrying a chat to another agent (Claude Code to Grok Build, say): the conversation so far, wrapped in a tag so the
 * next agent reads it as context and the app can fold it away in the chat.
 */
object Handoff {
    private const val CLOSE = "</previous-conversation>"
    private val block = Regex("""^<previous-conversation from="([^"]*)">\n(.*?)\n</previous-conversation>\n\n""", RegexOption.DOT_MATCHES_ALL)

    /** What the chat said and did, oldest first: messages in full, tools as one line each. Over [max] chars, the newest part. */
    fun transcript(items: List<Item>, max: Int = 40_000): String {
        val lines = items.mapNotNull { i ->
            when (i) {
                is TextItem -> if (i.reasoning || i.text.isBlank()) null else "${if (i.role == "user") "User" else "Assistant"}: ${split(i.text).second.trim()}"
                is ToolItem -> "[Tool ${i.call.name}${i.call.title?.let { ": $it" }.orEmpty()}]"
                else -> null
            }
        }
        val all = lines.joinToString("\n\n")
        return if (all.length <= max) all else "(earlier messages left out)\n\n" + all.takeLast(max)
    }

    /** The context block to put before the first message in the new session. */
    fun prefix(from: String, transcript: String) =
        "<previous-conversation from=\"${from.replace("\"", "'")}\">\n" +
            "This conversation began with $from. Here it is so far; carry on from it.\n\n" +
            transcript.replace(CLOSE, "") + "\n$CLOSE\n\n"

    /** A message's context block, if it has one: (where it came from, the block's text) and the message after it. */
    fun split(text: String): Pair<Pair<String, String>?, String> =
        block.find(text)?.let { m -> (m.groupValues[1] to m.groupValues[2]) to text.substring(m.range.last + 1) } ?: (null to text)
}
