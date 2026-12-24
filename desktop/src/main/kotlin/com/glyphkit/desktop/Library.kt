package com.glyphkit.desktop

import com.glyphkit.engine.library.Feedback
import com.glyphkit.engine.library.ItemStatus
import com.glyphkit.engine.library.LibraryAction
import com.glyphkit.engine.library.RuleAction
import com.glyphkit.engine.library.LibraryItem
import com.glyphkit.engine.library.Revision
import com.glyphkit.engine.playback.Priority
import com.glyphkit.engine.rules.DefaultRules
import com.glyphkit.engine.rules.Rule
import com.glyphkit.engine.rules.endsOf
import com.glyphkit.glyphscript.BuiltInPatterns
import com.glyphkit.glyphscript.Compilation
import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.glyphscript.GlyphScripts
import com.glyphkit.glyphscript.Problem
import com.glyphkit.observability.Observability
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventContext
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.storage.writeAtomically
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A request that can't be carried out, with a reason a person or an agent can act on. */
class Refusal(val errorCode: ErrorCode, message: String, val problems: List<Problem> = emptyList()) : Exception(message)

/** Saved patterns and suggestions, one file each. Built-in patterns are never changed; changing one makes a copy. */
class Library(private val home: Home, private val observability: Observability) {
    private val directory = File(home.directory, "library")
    private val items = LinkedHashMap<String, LibraryItem>()
    private val _version = MutableStateFlow(0L)
    /** Goes up with every change, to patterns or rules, so the phone can be told. */
    val version: StateFlow<Long> = _version.asStateFlow()

    init {
        for (file in directory.listFiles { file -> file.extension == "json" }.orEmpty().sorted()) {
            runCatching { GlyphJson.decodeFromString<LibraryItem>(file.readText()) }.getOrNull()?.takeIf { it.revisions.isNotEmpty() }?.let { items[it.id] = it }
        }
    }

    @Synchronized fun all(): List<LibraryItem> = items.values.sortedByDescending { it.revisions.last().at }
    @Synchronized fun item(id: String): LibraryItem? = items[id]
    fun script(id: String): GlyphScript? = item(id)?.script ?: BuiltInPatterns.byId[id]
    fun require(id: String): GlyphScript = script(id) ?: throw Refusal(ErrorCode.PATTERN_NOT_FOUND, "There is no pattern called \"$id\"")

    fun compile(text: String): Compilation = GlyphScripts.compile(text, parents = ::script)

    /** The compiled script with everything it inherits filled in, or a [Refusal] that lists the problems. */
    fun checked(script: GlyphScript): GlyphScript {
        val result = compile(GlyphScripts.encode(script))
        if (!result.ok) throw refusal(result)
        return result.script!!.copy(extends = null)
    }

    fun refusal(result: Compilation) = Refusal(
        if (result.analysis == null) ErrorCode.PATTERN_INVALID else ErrorCode.PATTERN_UNSAFE,
        result.errors.firstOrNull()?.let { "${it.path}: ${it.message}".removePrefix(": ") } ?: "The pattern isn't valid", result.problems,
    )

    @Synchronized
    fun add(script: GlyphScript, author: String, status: ItemStatus, note: String, batch: String? = null, trace: EventContext = EventContext()): LibraryItem {
        val id = freeId(script.id?.takeIf { it !in BuiltInPatterns.byId } ?: script.name)
        val item = LibraryItem(id, author, status, listOf(Revision(1, Instant.now(), author, note, checked(script).copy(id = id))), batch)
        // Old suggestions nobody kept would otherwise pile up for ever.
        items.values.filter { it.status != ItemStatus.SAVED && !it.favourite }.sortedByDescending { it.revisions.last().at }.drop(MAX_SUGGESTIONS - 1).forEach { remove(it.id) }
        store(item)
        observability.analytics.track(EventType.PATTERN_CREATED, trace, properties = mapOf("patternId" to id, "author" to author))
        return item
    }

    /** Adds a revision, or a copy when [id] is built in. */
    @Synchronized
    fun revise(id: String, script: GlyphScript, author: String, note: String): LibraryItem {
        val item = items[id] ?: if (id in BuiltInPatterns.byId) return add(script.copy(id = null), author, ItemStatus.SAVED, note) else throw Refusal(ErrorCode.PATTERN_NOT_FOUND, "There is no pattern called \"$id\"")
        val next = Revision(item.current + 1, Instant.now(), author, note.take(120), checked(script).copy(id = id))
        val feedback = if (author == USER) item.feedback else item.feedback.map { it.copy(answered = true) }
        return item.copy(revisions = (item.revisions + next).takeLast(MAX_REVISIONS), feedback = feedback).also {
            store(it)
            observability.analytics.track(EventType.PATTERN_UPDATED, properties = mapOf("patternId" to id, "author" to author, "revision" to next.number))
        }
    }

    @Synchronized
    fun setStatus(id: String, status: ItemStatus): LibraryItem = existing(id).copy(status = status).also(::store)

    /** Carries out what the phone asked for. */
    @Synchronized
    fun act(action: LibraryAction) {
        val id = action.id
        when (action) {
            is LibraryAction.Save -> setStatus(id, ItemStatus.SAVED)
            is LibraryAction.Reject -> setStatus(id, ItemStatus.REJECTED)
            is LibraryAction.Delete -> {
                val used = home.rules.filter { it.patternId == id }
                if (used.isNotEmpty()) throw Refusal(ErrorCode.RULE_INVALID, "${used.joinToString { it.name }} still uses this pattern")
                existing(id); remove(id); changed()
                observability.analytics.track(EventType.PATTERN_DELETED, properties = mapOf("patternId" to id))
            }
            is LibraryAction.Rename -> revise(id, require(id).copy(name = action.name.trim()), USER, "Renamed")
            is LibraryAction.Duplicate -> require(id).let { add(it.copy(id = null, name = "${it.name} copy".take(60)), USER, ItemStatus.SAVED, "Copy of ${it.name}") }
            is LibraryAction.Favourite -> store(existing(id).copy(favourite = action.on))
            is LibraryAction.Edit -> revise(id, action.script, USER, action.note)
            is LibraryAction.Restore -> {
                val old = existing(id).revisions.firstOrNull { it.number == action.revision } ?: throw Refusal(ErrorCode.PATTERN_NOT_FOUND, "Version ${action.revision} is gone")
                revise(id, old.script, USER, "Back to version ${old.number}")
            }
            is LibraryAction.Ask -> existing(id).let { store(it.copy(feedback = (it.feedback + Feedback(Instant.now(), action.change, action.text?.trim()?.take(200)?.ifEmpty { null })).takeLast(20))) }
            is LibraryAction.Assign -> assign(id, setOf(action.event), action.source, null, null, USER)
            is RuleAction -> act(action)
        }
    }

    /**
     * Makes [patternId] answer [events]. It takes over the timing and priority of the rule that
     * answered them so far, so an agent's work still ends when the agent does.
     */
    @Synchronized
    fun assign(patternId: String, events: Set<EventType>, source: String?, project: String?, minSeconds: Double?, author: String): Rule {
        val script = require(patternId)
        if (events.isEmpty()) throw Refusal(ErrorCode.RULE_INVALID, "Name at least one event")
        val rules = home.rules
        val same = rules.firstOrNull { it.events == events && it.source.equals(source, true) && it.project == project }
        val model = same ?: rules.firstOrNull { it.events.any(events::contains) && it.source == null && it.project == null } ?: DefaultRules.all.firstOrNull { it.events.any(events::contains) }
        val until = model?.until ?: events.flatMapTo(mutableSetOf(), ::endsOf)
        if (script.repeatCount == 0 && until.isEmpty()) throw Refusal(ErrorCode.RULE_INVALID, "This pattern repeats until something stops it, and nothing marks the end of ${events.joinToString()}. Give it a repeatCount above 0")
        if (until.isNotEmpty()) checked(script.copy(repeatCount = 0))
        val rule = Rule(
            id = same?.id ?: slug(listOfNotNull(source, project, events.first().name).joinToString("-")).let { base -> generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { id -> rules.none { it.id == id } } },
            name = "${script.name} for ${events.joinToString(" and ") { it.name.lowercase().replace('_', ' ') }}${source?.let { " in $it" }.orEmpty()}".take(100),
            events = events, patternId = patternId, source = source, project = project,
            minDurationMs = minSeconds?.let { (it * 1000).toLong() } ?: model?.minDurationMs,
            cooldownMs = model?.cooldownMs ?: 0, priority = model?.priority ?: Priority.NORMAL, until = until, author = author,
        )
        home.saveRules(rules.filter { it.id != rule.id } + rule)
        if (item(patternId)?.status == ItemStatus.SUGGESTED) setStatus(patternId, ItemStatus.SAVED) else changed()
        observability.analytics.track(EventType.RULE_CREATED, properties = mapOf("ruleId" to rule.id, "author" to author))
        return rule
    }

    private fun act(action: RuleAction) {
        val rules = home.rules
        when (action) {
            is RuleAction.Change -> {
                val now = rule(action.id)
                val wanted = action.settings.copy(source = action.settings.source?.trim()?.take(60)?.ifEmpty { null }, project = action.settings.project?.trim()?.take(100)?.ifEmpty { null })
                val lengths = listOfNotNull(wanted.minDurationMs, wanted.maxDurationMs, wanted.cooldownMs)
                if (lengths.any { it !in 0..DAY_MS }) throw Refusal(ErrorCode.RULE_INVALID, "Times must be between 0 and 24 hours")
                if (wanted.minDurationMs != null && wanted.maxDurationMs != null && wanted.minDurationMs!! > wanted.maxDurationMs!!) throw Refusal(ErrorCode.RULE_INVALID, "The shortest time is longer than the longest")
                // Switching a rule off must work even if its pattern is gone.
                if (wanted.patternId != now.patternId) {
                    val script = require(wanted.patternId)
                    if (now.until.isNotEmpty()) checked(script.copy(repeatCount = 0))
                    else if (script.repeatCount == 0) throw Refusal(ErrorCode.RULE_INVALID, "This pattern repeats until something stops it, and nothing marks the end of ${now.events.joinToString()}")
                }
                home.saveRules(rules.map { if (it.id == now.id) now.with(wanted) else it })
                observability.analytics.track(EventType.RULE_UPDATED, properties = mapOf("ruleId" to now.id))
            }
            is RuleAction.Delete -> {
                home.saveRules(rules - rule(action.id))
                observability.analytics.track(EventType.RULE_DELETED, properties = mapOf("ruleId" to action.id))
            }
            is RuleAction.Restore -> {
                val builtIn = DefaultRules.all.map { it.id }.toSet()
                home.saveRules(DefaultRules.all + rules.filter { it.id !in builtIn })
                for (id in builtIn) observability.analytics.track(EventType.RULE_UPDATED, properties = mapOf("ruleId" to id))
            }
        }
        changed()
    }

    private fun rule(id: String) = home.rules.firstOrNull { it.id == id } ?: throw Refusal(ErrorCode.RULE_INVALID, "There is no rule called \"$id\"")

    private fun existing(id: String) = items[id] ?: throw Refusal(ErrorCode.PATTERN_NOT_FOUND, if (id in BuiltInPatterns.byId) "Built-in patterns can't be changed. Duplicate it first" else "There is no pattern called \"$id\"")

    private fun freeId(name: String): String {
        val base = slug(name)
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in items && it !in BuiltInPatterns.byId }
    }

    private fun slug(text: String) = text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(50).trim('-').ifEmpty { "pattern" }

    private fun store(item: LibraryItem) {
        items[item.id] = item
        writeAtomically(File(directory, "${item.id}.json"), GlyphJson.encodeToString(item))
        changed()
    }

    private fun remove(id: String) {
        items -= id
        File(directory, "$id.json").delete()
    }

    private fun changed() { _version.value++ }

    companion object {
        const val USER = "user"
        private const val DAY_MS = 86_400_000L
        private const val MAX_REVISIONS = 10
        private const val MAX_SUGGESTIONS = 60
    }
}
