package com.glyphkit.observability.api

/** Removes private values before anything is stored. Applied to every record, local or remote. */
interface RedactionPolicy {
    fun value(key: String, value: String): String
    fun text(text: String): String

    fun attributes(raw: Map<String, Any?>): Map<String, String> = buildMap {
        for ((key, value) in raw) if (value != null) put(key, value(key, value.toString()))
    }

    fun exception(info: ExceptionInfo) = info.copy(
        message = info.message?.let(::text),
        stack = info.stack.map(::text),
        cause = info.cause?.let(::text),
    )
}

object DefaultRedaction : RedactionPolicy {
    const val REDACTED = "[redacted]"
    private const val MAX_LENGTH = 600

    private val SENSITIVE_KEY = Regex(
        "token|secret|passw|api[_-]?key|authori[sz]ation|credential|cookie|prompt|transcript|command|environ|^env$|source[_-]?code|pairing[_-]?code|cwd|file[_-]?path|directory",
        RegexOption.IGNORE_CASE,
    )

    private val PATTERNS = listOf(
        Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{8,}""") to "$1 $REDACTED",
        Regex("""(?i)\b([a-z0-9_-]*(?:token|secret|password|passwd|api[_-]?key))\b(["']?\s*[:=]\s*["']?)[^\s"',;}]+""") to "$1$2$REDACTED",
        Regex("""\b(?:sk|pk|rk)-[A-Za-z0-9_-]{16,}""") to REDACTED,
        Regex("""\bgh[pousr]_[A-Za-z0-9]{20,}""") to REDACTED,
        Regex("""\bAIza[A-Za-z0-9_-]{30,}""") to REDACTED,
        Regex("""\bAKIA[A-Z0-9]{16}\b""") to REDACTED,
        Regex("""\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""") to REDACTED,
        // Trace ids are 32 hex digits, so only longer runs count as keys.
        Regex("""\b[0-9a-fA-F]{40,}\b""") to REDACTED,
        Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""") to "[email]",
        Regex("""(?:file:)?(?:/Users|/home|/root|/private/var/folders|/var/folders|/storage/emulated)/[^\s"':;,)\]}]*""") to "[path]",
        Regex("""(?i)\b[A-Z]:\\Users\\[^\s"':;,)\]}]*""") to "[path]",
    )

    override fun value(key: String, value: String) = if (SENSITIVE_KEY.containsMatchIn(key)) REDACTED else text(value)

    override fun text(text: String): String {
        val clean = scrub(text)
        return if (clean.length <= MAX_LENGTH) clean else clean.take(MAX_LENGTH) + "…"
    }

    /** Pattern removal without the length limit, for whole documents. */
    fun scrub(text: String): String = PATTERNS.fold(text) { current, (pattern, replacement) -> pattern.replace(current, replacement) }
}
