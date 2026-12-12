package dev.pocketcode.protocol

import kotlinx.serialization.Serializable

/** FR-4.2: READ = one tap, WRITE/SHELL = confirm, DESTRUCTIVE = hold + biometric. */
@Serializable
enum class Risk { READ, WRITE, SHELL, DESTRUCTIVE }

private val readKinds = setOf("read", "glob", "grep", "list", "lsp", "codesearch", "websearch", "webfetch", "todoread")
private val writeKinds = setOf("edit", "write", "patch", "multiedit", "external_directory", "todowrite")

// ponytail: regex heuristic, not a shell parser. It errs toward DESTRUCTIVE; a real parser if it misfires.
private val destructive = listOf(
    """\brm\s+(-\w*[rf]|--recursive|--force)""",
    """\b(rmdir|shred|mkfs\S*|fdisk|diskpart|shutdown|reboot)\b""",
    """\b(del|erase)\s+.*(/s|/q)""",
    """\brd\s+.*/s""",
    """remove-item\b.*-recurse""",
    """\bgit\s+push\b.*(\s-f\b|--force)""",
    """\bgit\s+reset\s+--hard""",
    """\bgit\s+clean\s+-\w*f""",
    """\bgit\s+branch\s+-D\b""",
    """\bgit\s+checkout\s+--\s""",
    """\bdrop\s+(table|database|schema)\b""",
    """\btruncate\s+table\b""",
    """\bdd\s+if=""",
    """>\s*/dev/sd""",
    """\bchmod\s+-R\b""",
    """\bchown\s+-R\b""",
    """\b(curl|wget)\b[^|]*\|\s*(sudo\s+)?(ba|z)?sh\b""",
    """\bsudo\b""",
    """\bformat\s+[a-z]:""",
).map { Regex(it, RegexOption.IGNORE_CASE) }

fun isDestructive(command: String): Boolean = destructive.any { it.containsMatchIn(command) }

fun classifyRisk(kind: String, detail: String): Risk {
    val k = kind.lowercase()
    return when {
        k == "bash" || k == "shell" || k == "command" -> if (isDestructive(detail)) Risk.DESTRUCTIVE else Risk.SHELL
        k in readKinds -> Risk.READ
        k in writeKinds -> Risk.WRITE
        else -> if (isDestructive(detail)) Risk.DESTRUCTIVE else Risk.WRITE // unknown kinds never get one-tap
    }
}

/** Shell-style wildcard match where `*` is any run of characters; everything else is literal. */
fun globMatches(pattern: String, text: String): Boolean =
    Regex(pattern.split('*').joinToString(".*") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL).matches(text)
