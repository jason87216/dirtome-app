package org.dirtome.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.*

data class Match(
    val light: String,
    val reason: String,
    val id: String? = null,
    val purpose: String = "",
    val inheritedFrom: String? = null,
)

private const val RED = "red"
private const val WHITE = "white"
private const val YELLOW = "yellow"
private const val GREEN = "green"
private const val MAX_GZIP_BYTES = 8 * 1024 * 1024
private const val MAX_RAW_BYTES = 64 * 1024 * 1024

private val REQUIRED_VALUES = setOf("system", "program", "none", "unknown")
private val USER_VALUES = setOf("true", "false", "unknown")
private val RECOVERY_VALUES = setOf("automatic", "manual", "impossible", "unknown")
private val RULE_KEYS =
    setOf("id", "applies_to", "match", "stop_descend", "facts", "text", "sources", "content_hash")
private val MATCH_KEYS = setOf("paths", "exclude_paths", "parent_contains", "self_contains")
private val FACT_KEYS = setOf("required_by", "user_data", "recovery")
private val RULE_ID = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+")
private val VARIABLE = Regex("\\{[A-Za-z0-9_]+\\}")
private const val INTERNAL_STORAGE = "{InternalStorage}"

fun derive(required: String, user: String, recovery: String): Match =
    when {
        required !in REQUIRED_VALUES || user !in USER_VALUES || recovery !in RECOVERY_VALUES ->
            Match(WHITE, "INVALID_FACTS")
        required == "system" -> Match(RED, "REQUIRED_SYSTEM")
        required == "program" -> Match(RED, "REQUIRED_PROGRAM")
        user == "true" && (recovery == "impossible" || recovery == "unknown") ->
            Match(RED, "USER_DATA_LOSS")
        required == "unknown" || user == "unknown" || recovery == "unknown" ->
            Match(WHITE, "INSUFFICIENT_FACTS")
        user == "false" && recovery == "automatic" -> Match(GREEN, "AUTO_REBUILD")
        user == "true" && recovery == "manual" -> Match(YELLOW, "RECOVERABLE_USER_DATA")
        user == "true" -> Match(YELLOW, "CONTRADICTORY_FACTS")
        recovery == "manual" -> Match(YELLOW, "MANUAL_REBUILD")
        else -> Match(YELLOW, "NOT_RECOVERABLE")
    }

private fun priority(light: String) =
    when (light) {
        RED -> 4
        WHITE -> 3
        YELLOW -> 2
        else -> 1
    }

private fun fold(s: String) = s.lowercase(Locale.ROOT)

/** Canonical absolute path, or null when the path is unsafe to evaluate. */
private fun normalize(raw: String): String? {
    val path = raw.trim().replace('\\', '/')
    if (!path.startsWith("/") || path.startsWith("//")) return null
    // "." must be dropped, otherwise "/storage/./emulated" would slip past the hard-protected
    // roots.
    val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
    if (".." in parts) return null
    return "/" + parts.joinToString("/")
}

private fun segments(path: String) = path.split('/').filter { it.isNotEmpty() }

private fun parentOf(path: String): String? =
    when {
        path == "/" -> null
        else -> path.substringBeforeLast('/').ifEmpty { "/" }
    }

private fun readLimited(input: InputStream, limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return out.toByteArray()
        require(count <= limit - out.size()) { "rule bundle exceeds $limit bytes" }
        out.write(buffer, 0, count)
    }
}

/**
 * One path segment with Python fnmatch semantics; wildcards are parsed once and matched without
 * backtracking blowup.
 */
private class Segment(val text: String, glob: Boolean) {
    /** Inclusive code point ranges; "?" is a negated empty set. */
    private class Token(
        val star: Boolean,
        val negated: Boolean = false,
        val ranges: IntArray = IntArray(0),
    ) {
        fun accepts(c: Int): Boolean {
            for (i in ranges.indices step 2) if (c >= ranges[i] && c <= ranges[i + 1])
                return !negated
            return negated
        }
    }

    val isWildcard = glob && ('*' in text || '?' in text)
    private val tokens: List<Token>? =
        if (glob && (isWildcard || '[' in text)) parse(text) else null
    val isLiteral
        get() = tokens == null

    fun matches(target: String): Boolean {
        val toks = tokens ?: return text == target
        val chars = target.codePoints().toArray()
        var c = 0
        var t = 0
        var starToken = -1
        var starChar = 0
        while (c < chars.size) {
            val token = toks.getOrNull(t)
            if (token != null && token.star) {
                starToken = t++
                starChar = c
            } else if (token != null && token.accepts(chars[c])) {
                t++
                c++
            } else if (starToken >= 0) {
                t = starToken + 1
                c = ++starChar
            } else {
                return false
            }
        }
        while (t < toks.size && toks[t].star) t++
        return t == toks.size
    }

    private fun parse(pattern: String): List<Token> {
        val p = pattern.codePoints().toArray()
        val out = ArrayList<Token>()
        var i = 0
        while (i < p.size) {
            val c = p[i++]
            when (c) {
                '*'.code -> out.add(Token(star = true))
                '?'.code -> out.add(Token(star = false, negated = true))
                '['.code -> {
                    val negated = i < p.size && p[i] == '!'.code
                    val start = if (negated) i + 1 else i
                    var end = start
                    if (end < p.size && p[end] == ']'.code) end++
                    while (end < p.size && p[end] != ']'.code) end++
                    if (end >= p.size) {
                        out.add(Token(false, false, intArrayOf(c, c)))
                    } else {
                        val ranges = ArrayList<Int>()
                        var k = start
                        while (k < end) {
                            if (k + 2 < end && p[k + 1] == '-'.code) {
                                ranges.add(p[k])
                                ranges.add(p[k + 2])
                                k += 3
                            } else {
                                ranges.add(p[k])
                                ranges.add(p[k])
                                k++
                            }
                        }
                        out.add(Token(false, negated, ranges.toIntArray()))
                        i = end + 1
                    }
                }
                else -> out.add(Token(false, false, intArrayOf(c, c)))
            }
        }
        return out
    }
}

private class Pattern(val anchored: Boolean, val segments: List<Segment>) {
    val wildcards = segments.count { it.isWildcard }
    val literals = segments.size - wildcards

    /** Matches the first [size] entries of [target]. */
    fun matches(target: List<String>, size: Int): Boolean {
        val offset = size - segments.size
        if (offset < 0 || (anchored && offset != 0)) return false
        for (i in segments.indices) if (!segments[i].matches(target[offset + i])) return false
        return true
    }

    companion object {
        val SPECIFICITY: Comparator<Pattern> =
            compareByDescending<Pattern> { it.anchored }
                .thenByDescending { it.literals }
                .thenBy { it.wildcards }

        /** Returns null when the pattern is not valid for the Android platform. */
        fun parse(raw: String, root: List<String>): Pattern? {
            val path = raw.replace('\\', '/')
            if (raw.isBlank() || path.startsWith("//")) return null
            val parts = segments(path)
            for ((i, part) in parts.withIndex()) {
                if (part == "..") return null
                if ("**" in part && (part != "**" || i != 0)) return null
                if (VARIABLE.containsMatchIn(part) && (part != INTERNAL_STORAGE || i != 0))
                    return null
            }
            val first = parts.firstOrNull() ?: return null
            val globstar = first == "**"
            val variable = first == INTERNAL_STORAGE
            val rest =
                (if (globstar || variable) parts.drop(1) else parts).map { Segment(fold(it), true) }
            val all = if (variable) root.map { Segment(it, false) } + rest else rest
            return if (all.isEmpty()) null else Pattern(!globstar, all)
        }
    }
}

private class Rule(
    val id: String,
    val purpose: String,
    val subtree: Boolean,
    val disabled: Boolean,
    val paths: List<Pattern>,
    val excludes: List<Pattern>,
    val parentContains: List<String>,
    val selfContains: List<String>,
    val verdict: Match,
)

private class Candidate(
    val rule: Rule,
    val pattern: Pattern,
    val light: String,
    val reason: String,
) {
    fun toMatch() = Match(light, reason, rule.id, rule.purpose)

    companion object {
        val BEST_FIRST: Comparator<Candidate> =
            compareBy<Candidate, Pattern>(Pattern.SPECIFICITY) { it.pattern }.thenBy { it.rule.id }
    }
}

/**
 * Looks patterns up by their final segment so a file only touches the few rules that could match.
 */
private class Index(rules: List<Rule>) {
    private class Entry(val rule: Rule, val pattern: Pattern)

    private val byName = HashMap<String, MutableList<Entry>>()
    private val wildcard = ArrayList<Entry>()

    init {
        for (rule in rules) for (pattern in rule.paths) {
            val last = pattern.segments.last()
            val bucket =
                if (last.isLiteral) byName.getOrPut(last.text) { ArrayList() } else wildcard
            bucket.add(Entry(rule, pattern))
        }
    }

    /** Matching rules, each with its most specific matching pattern. */
    fun find(target: List<String>, size: Int): Map<Rule, Pattern> {
        if (size == 0) return emptyMap()
        val found = LinkedHashMap<Rule, Pattern>()
        fun scan(entries: List<Entry>) {
            for (entry in entries) {
                if (!entry.pattern.matches(target, size)) continue
                val current = found[entry.rule]
                if (current == null || Pattern.SPECIFICITY.compare(entry.pattern, current) < 0) {
                    found[entry.rule] = entry.pattern
                }
            }
        }
        byName[target[size - 1]]?.let { scan(it) }
        scan(wildcard)
        return found.filterKeys { rule -> rule.excludes.none { it.matches(target, size) } }
    }
}

/** Reads each directory at most once per evaluation, and only when a matching rule needs it. */
private class Listing(private val children: (String) -> Set<String>?) {
    private val cache = HashMap<String, Set<String>?>()

    /** null means the directory could not be read. */
    fun containsAll(dir: String?, required: List<String>): Boolean? {
        if (required.isEmpty()) return true
        if (dir == null) return false
        if (dir !in cache) {
            cache[dir] =
                try {
                    children(dir)?.mapTo(HashSet()) { fold(it) }
                } catch (e: IOException) {
                    null
                } catch (e: SecurityException) {
                    null
                }
        }
        return cache[dir]?.containsAll(required)
    }
}

class Rules private constructor(rules: List<Rule>, root: String) {
    private val direct = Index(rules)
    private val inheritable =
        Index(rules.filter { it.subtree && !it.disabled && it.verdict.light == RED })
    private val hardRoots = listOf("/", "/system", "/data", fold(root))

    companion object {
        /** Throws IllegalArgumentException when the bundle must be rejected as a whole. */
        fun load(gzip: InputStream, root: String): Rules {
            val base = requireNotNull(normalize(root)) { "invalid internal storage root" }
            val packed = readLimited(gzip, MAX_GZIP_BYTES)
            val text =
                try {
                    GZIPInputStream(ByteArrayInputStream(packed))
                        .use { readLimited(it, MAX_RAW_BYTES) }
                        .decodeToString(throwOnInvalidSequence = true)
                } catch (e: IOException) {
                    throw IllegalArgumentException("corrupt rule bundle", e)
                }
            val bundle = Json.parseToJsonElement(text) as? JsonObject
            requireNotNull(bundle) { "rule bundle must be an object" }
            val schema = bundle["schema"] as? JsonPrimitive
            require(schema != null && !schema.isString && schema.intOrNull == 1) {
                "unsupported rule schema"
            }
            require(bundle["platform"].string() == "android") { "rule bundle is not for android" }
            val entries = requireNotNull(bundle["rules"] as? JsonArray) { "rules must be a list" }
            val rootSegments = segments(fold(base))
            return Rules(entries.map { parseRule(it, rootSegments) }, base)
        }

        private fun JsonElement?.string(): String? =
            (this as? JsonPrimitive)?.takeIf { it.isString }?.content

        /** null when the value is not a list of non-blank strings. */
        private fun JsonElement?.strings(): List<String>? {
            val items = (this as? JsonArray)?.map { it.string() } ?: return null
            return items.filterNotNull().takeIf {
                it.size == items.size && it.none(String::isBlank)
            }
        }

        /** Unusable paths reject the bundle; any other defect only disables this rule. */
        private fun parseRule(element: JsonElement, root: List<String>): Rule {
            val raw = requireNotNull(element as? JsonObject) { "rule must be an object" }
            val match =
                requireNotNull(raw["match"] as? JsonObject) { "rule match must be an object" }
            val rawPaths = match["paths"].strings()
            require(!rawPaths.isNullOrEmpty()) { "rule paths must be a non-empty list" }
            val paths =
                rawPaths.map { requireNotNull(Pattern.parse(it, root)) { "invalid rule path" } }

            var valid = RULE_KEYS.containsAll(raw.keys) && MATCH_KEYS.containsAll(match.keys)
            fun optionalList(key: String): List<String> {
                val value = match[key]
                if (value == null || value is JsonNull) return emptyList()
                return value.strings() ?: emptyList<String>().also { valid = false }
            }

            val id = raw["id"].string()
            if (id == null || !RULE_ID.matches(id)) valid = false
            val appliesTo = if ("applies_to" in raw) raw["applies_to"].string() else "self"
            if (appliesTo != "self" && appliesTo != "subtree") valid = false
            val stop = raw["stop_descend"]
            if (
                stop != null &&
                    (stop !is JsonPrimitive || stop.isString || stop.booleanOrNull == null)
            )
                valid = false

            val rawExcludes = optionalList("exclude_paths")
            val excludes = rawExcludes.mapNotNull { Pattern.parse(it, root) }
            if (excludes.size != rawExcludes.size) valid = false
            val parentContains = optionalList("parent_contains").map(::fold)
            val selfContains = optionalList("self_contains").map(::fold)

            val facts = raw["facts"] as? JsonObject
            if (facts == null || facts.keys != FACT_KEYS) valid = false
            val verdict =
                derive(
                    facts?.get("required_by").string().orEmpty(),
                    facts?.get("user_data").string().orEmpty(),
                    facts?.get("recovery").string().orEmpty(),
                )
            // Contradictions are checked on the raw facts because required_by can mask them in the
            // verdict.
            if (
                verdict.reason == "INVALID_FACTS" ||
                    (facts?.get("user_data").string() == "true" &&
                        facts?.get("recovery").string() == "automatic")
            )
                valid = false
            if (appliesTo == "subtree" && verdict.light != RED) valid = false

            val purpose = (raw["text"] as? JsonObject)?.get("purpose").string().orEmpty()
            return Rule(
                id ?: "<missing-id>",
                purpose,
                appliesTo == "subtree",
                !valid,
                paths,
                excludes,
                parentContains,
                selfContains,
                verdict,
            )
        }
    }

    /**
     * [children] lists the names directly inside a directory. It must return null when the
     * directory is unreadable, a link, or a cloud placeholder, so that conditional rules fail
     * closed.
     */
    fun forMutation(path: String, children: (String) -> Set<String>? = { null }): Match? {
        if (normalize(path) != path) return null
        val segments = segments(fold(path))
        val cache = mutableMapOf<String, Set<String>?>()
        fun read(dir: String): Set<String>? {
            if (!cache.containsKey(dir)) cache[dir] = children(dir)
            return cache[dir]
        }
        val listing = Listing(::read)
        var parent = parentOf(path)
        var size = segments.size - 1
        while (parent != null && size > 0) {
            val uncertain =
                candidates(direct, parent, segments, size, listing).any {
                    it.rule.subtree &&
                        it.reason in setOf("FAIL_CLOSED_RULE", "CONDITION_UNREADABLE")
                }
            if (uncertain) return null
            parent = parentOf(parent)
            size--
        }
        return evaluate(path, children = ::read)
    }

    fun evaluate(
        path: String,
        link: Boolean = false,
        children: (String) -> Set<String>? = { null },
    ): Match {
        val norm = normalize(path) ?: return Match(WHITE, "INVALID_PATH")
        if (link) return Match(WHITE, "REPARSE_SKIPPED")

        val key = fold(norm)
        val target = segments(key)
        val listing = Listing(children)
        val own = candidates(direct, norm, target, target.size, listing)

        if (isHardProtected(key)) {
            val rule = own.minWithOrNull(Candidate.BEST_FIRST)?.rule
            return Match(RED, "HARD_PROTECTED", rule?.id, rule?.purpose.orEmpty())
        }

        val top = own.maxOfOrNull { priority(it.light) }
        val winner = own.filter { priority(it.light) == top }.minWithOrNull(Candidate.BEST_FIRST)
        if (winner?.light == RED) return winner.toMatch()

        var ancestor = parentOf(norm)
        var size = target.size - 1
        while (ancestor != null && size > 0) {
            val inherited =
                candidates(inheritable, ancestor, target, size, listing)
                    .filter { it.light == RED }
                    .minWithOrNull(Candidate.BEST_FIRST)
            if (inherited != null) {
                val rule = inherited.rule
                return Match(RED, "INHERITED_RED_SUBTREE", rule.id, rule.purpose, rule.id)
            }
            ancestor = parentOf(ancestor)
            size--
        }
        return winner?.toMatch() ?: Match(WHITE, "NO_RULE")
    }

    private fun isHardProtected(key: String): Boolean {
        val prefix = if (key == "/") key else "$key/"
        return hardRoots.any { it == key || it.startsWith(prefix) }
    }

    private fun candidates(
        index: Index,
        path: String,
        target: List<String>,
        size: Int,
        listing: Listing,
    ): List<Candidate> =
        index.find(target, size).mapNotNull { (rule, pattern) ->
            if (rule.disabled) return@mapNotNull Candidate(rule, pattern, WHITE, "FAIL_CLOSED_RULE")
            val parent = listing.containsAll(parentOf(path), rule.parentContains)
            val self = listing.containsAll(path, rule.selfContains)
            when {
                parent == false || self == false -> null
                parent == null || self == null ->
                    Candidate(rule, pattern, WHITE, "CONDITION_UNREADABLE")
                else -> Candidate(rule, pattern, rule.verdict.light, rule.verdict.reason)
            }
        }
}
