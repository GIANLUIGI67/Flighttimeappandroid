package it.grg.flighttimeapp.aletheia

/**
 * Client-side answer cleanup shared by Online (post-server) and Offline (post-GGUF).
 * Mirrors iOS product rules: no brand prefix spam, no markdown chrome, no system-prompt leaks.
 */
object AletheiaAnswerFormatter {

    private val brandPrefixRegex = Regex(
        """(?im)^\s*(?:sono\s+|i\s+am\s+|i'?m\s+|here'?s?\s+)?\*{0,2}aletheia\s+beta\*{0,2}(?:\s+here)?(?:\s*\((?:offline|online|faq)\))?\s*[.!,:—\-–]?\s*"""
    )
    private val markdownHeading = Regex("""(?m)^\s{0,3}#{1,6}\s+""")
    private val markdownBold = Regex("""\*\*(.+?)\*\*|__(.+?)__""")
    private val markdownItalic = Regex("""(?<!\w)\*(.+?)\*(?!\w)|(?<!\w)_(.+?)_(?!\w)""")
    private val markdownTableSep = Regex("""(?m)^\s*\|.+\|\s*$""")
    private val markdownCodeFence = Regex("""```[\s\S]*?```""")
    private val systemLeakRegex = Regex(
        """(?is)(?:/assistant\.system|example\s+system|\bsystem\s+system\b|\bc_limit\b|<\|.*?\|>)"""
    )
    private val vendorNames = Regex(
        """(?i)\b(?:qwen[\w.-]*|groq|claude|anthropic|openai|chatgpt|gpt-?\d[\w.]*|gemini|llama\.cpp|llama[\w.-]*|gguf|hugging\s?face|aviationqa)\b"""
    )
    private val CHAT_MARKERS = listOf(
        "<|im_end|>", "<|im_start|>", "<|endoftext|>", "<|end|>",
        "</think>", "<think>", "/no_think"
    )
    private val offlineStubWhileOnline = Regex(
        """(?is)(?:aviation/ftl\s+assistant\s+offline|switch\s+to\s+online|place\s+it\s+in\s+documents/models|temporary\s+faq)"""
    )

    /**
     * Strip brand intros, decorative markdown, and leaked system tokens.
     * Keeps plain numbered prose.
     */
    fun sanitize(raw: String, forOnline: Boolean = false): String {
        var text = raw.trim()
        if (text.isEmpty()) return text

        // Drop repeated brand / "Sono Aletheia Beta" lines at the start (and after blank lines).
        repeat(4) {
            val next = brandPrefixRegex.replaceFirst(text, "").trimStart()
            if (next == text) return@repeat
            text = next
        }

        if (systemLeakRegex.containsMatchIn(text) || text.contains("C_LIMIT", ignoreCase = true)) {
            return gracefulDegradedMessage(forOnline)
        }

        if (forOnline && offlineStubWhileOnline.containsMatchIn(text)) {
            return onlineModeMismatchMessage()
        }

        text = markdownCodeFence.replace(text, "")
        text = text.lines()
            .filterNot { markdownTableSep.matches(it) }
            .joinToString("\n")
        text = markdownHeading.replace(text, "")
        text = markdownBold.replace(text) { mr -> mr.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: "" }
        text = markdownItalic.replace(text) { mr -> mr.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: "" }

        // Collapse runaway identical short lines (GGUF garbage loops).
        text = collapseRepeatedLines(text)

        return text.trim().ifBlank { gracefulDegradedMessage(forOnline) }
    }

    /**
     * On-device model output (iOS AletheiaLocalGGUFRuntime.sanitizeBrand + isGarbageOutput):
     * never show upstream model / vendor / runtime names, strip leaked ChatML or think
     * markers and forced brand intros. Returns null when the text is unusable (decode loop,
     * role-token spill, placeholder tokens, empty) so the caller answers deterministically.
     */
    fun sanitizeLocalModelOutput(raw: String): String? {
        var text = raw
        for (marker in CHAT_MARKERS) text = text.replace(marker, "")
        if (looksLikeSystemLeak(text)) return null
        if (looksLikeDecodeLoop(text)) return null
        text = vendorNames.replace(text, "Aletheia")
        text = text.trim().removePrefix("assistant").trim()
        if (text.isBlank()) return null
        // PR-4: never show aircraft registrations (HZ-/VP-) or MSN numbers to users.
        var cleaned = sanitize(text, forOnline = false).let { FiltroMatricole.pulisci(it).first ?: it }
        cleaned = trimIncompleteTrailingSentence(cleaned)
        if (cleaned.isBlank() || cleaned == gracefulDegradedMessage(false)) return null
        if (looksLikeDecodeLoop(cleaned)) return null
        return cleaned
    }

    /**
     * Drop a trailing fragment that was cut mid-sentence (no terminal punctuation and
     * ends mid-word-ish). Prefer a slightly shorter complete answer over a stump.
     */
    internal fun trimIncompleteTrailingSentence(text: String): String {
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return trimmed
        val last = trimmed.last()
        // Quotes / closing paren count as finished terminals (common in model output).
        // Still strip a trailing orphan numbered marker such as "\n3." before returning.
        if (last == '.' || last == '!' || last == '?' || last == ':' || last == '…' ||
            last == ')' || last == '"' || last == '\'' || last == '\u2019' || last == '\u201d'
        ) {
            return stripOrphanListMarker(trimmed)
        }
        // Split on sentence end after a letter (not after "3." list markers).
        val parts = trimmed.split(Regex("(?<=[A-Za-z][.!?])(?:\\s+|\\n+)"))
        if (parts.size < 2) return stripOrphanListMarker(trimmed)
        val trailing = parts.last().trim()
        // Keep a long trailing clause that looks finished even without terminal punctuation.
        if (trailing.split(Regex("\\s+")).size >= 8) return stripOrphanListMarker(trimmed)
        val kept = parts.dropLast(1)
        // Prefer the original newline separation between kept sentences when present.
        val withoutLast = if (trimmed.contains('\n')) {
            val cutAt = trimmed.lastIndexOf(parts[parts.lastIndex - 1]).let { idx ->
                if (idx < 0) -1 else idx + parts[parts.lastIndex - 1].length
            }
            if (cutAt > 0) trimmed.substring(0, cutAt).trimEnd()
            else kept.joinToString("\n").trim()
        } else {
            kept.joinToString(" ").trim()
        }
        return stripOrphanListMarker(withoutLast.ifBlank { trimmed })
    }

    /** Drop a trailing lone "3." left when a numbered item was cut mid-line. */
    private fun stripOrphanListMarker(text: String): String =
        text.replace(Regex("""(?:\n|^)\s*\d+\.\s*$"""), "").trimEnd()

    /** True when one short line repeats so often the answer is a decode loop. */
    fun looksLikeDecodeLoop(text: String): Boolean {
        val lines = text.lines().map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (lines.size < 6) return false
        val top = lines.groupingBy { it }.eachCount().maxByOrNull { it.value }?.value ?: 0
        return top * 2 > lines.size
    }

    fun looksLikeSystemLeak(raw: String): Boolean =
        systemLeakRegex.containsMatchIn(raw) || raw.contains("C_LIMIT", ignoreCase = true)

    fun looksLikeOfflineStub(raw: String): Boolean =
        offlineStubWhileOnline.containsMatchIn(raw)

    private fun collapseRepeatedLines(text: String): String {
        val out = ArrayList<String>()
        var prev: String? = null
        var streak = 0
        for (line in text.lines()) {
            val key = line.trim()
            if (key.isNotEmpty() && key.equals(prev, ignoreCase = true)) {
                streak++
                if (streak >= 3) continue
            } else {
                streak = 0
            }
            prev = key
            out.add(line)
        }
        return out.joinToString("\n")
    }

    internal fun gracefulDegradedMessage(forOnline: Boolean): String {
        return if (forOnline) {
            "I could not produce a clean answer for that turn. Please rephrase the aviation question, or ask again in a moment."
        } else {
            "Offline could not answer that cleanly. Ask an aviation / FTL / procedures study question, or switch to Online for general topics."
        }
    }

    private fun onlineModeMismatchMessage(): String =
        "You are already in Online mode. Please rephrase your question — I will answer here without asking you to switch modes."
}
