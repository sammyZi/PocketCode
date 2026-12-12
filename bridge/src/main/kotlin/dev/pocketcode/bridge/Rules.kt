package dev.pocketcode.bridge

import dev.pocketcode.protocol.AllowRule
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.globMatches
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.time.Instant

/**
 * Per-project allow rules (FR-4.5), kept in ~/.pocketcode/rules.json rather than in the repo.
 * Destructive requests are never auto-approved; the caller checks that before [allows].
 */
class Rules(private val file: File) {
    private val serializer = ListSerializer(AllowRule.serializer())

    @Volatile var all: List<AllowRule> = if (file.exists()) ProtocolJson.decodeFromString(serializer, file.readText()) else emptyList()
        private set

    /** True when every pattern of the request is covered by a rule for this project and kind. */
    fun allows(directory: String, kind: String, patterns: List<String>): Boolean {
        val mine = all.filter { it.directory == directory && it.kind == kind }
        return patterns.isNotEmpty() && patterns.all { p -> mine.any { globMatches(it.pattern, p) } }
    }

    @Synchronized
    fun add(directory: String, kind: String, patterns: List<String>) {
        val fresh = patterns.filter { p -> all.none { it.directory == directory && it.kind == kind && it.pattern == p } }
        if (fresh.isEmpty()) return
        save(all + fresh.map { AllowRule(directory, kind, it, Instant.now().toString()) })
    }

    @Synchronized
    fun remove(rule: AllowRule) = save(all.filterNot { it.directory == rule.directory && it.kind == rule.kind && it.pattern == rule.pattern })

    private fun save(rules: List<AllowRule>) {
        all = rules
        file.writeText(ProtocolJson.encodeToString(serializer, rules))
    }
}
