package np.com.manjultamrakar.glyphkit.desktop.mcp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import np.com.manjultamrakar.glyphkit.desktop.Library
import np.com.manjultamrakar.glyphkit.desktop.PictureStyle
import np.com.manjultamrakar.glyphkit.desktop.Pictures
import np.com.manjultamrakar.glyphkit.desktop.Player
import np.com.manjultamrakar.glyphkit.desktop.Refusal
import np.com.manjultamrakar.glyphkit.engine.library.Feedback
import np.com.manjultamrakar.glyphkit.engine.library.ItemStatus
import np.com.manjultamrakar.glyphkit.engine.library.LibraryItem
import np.com.manjultamrakar.glyphkit.engine.playback.Origin
import np.com.manjultamrakar.glyphkit.engine.playback.Priority
import np.com.manjultamrakar.glyphkit.engine.rules.Rule
import np.com.manjultamrakar.glyphkit.glyphscript.BuiltInPatterns
import np.com.manjultamrakar.glyphkit.glyphscript.CompiledPattern
import np.com.manjultamrakar.glyphkit.glyphscript.DeviceProfile
import np.com.manjultamrakar.glyphkit.glyphscript.Effect
import np.com.manjultamrakar.glyphkit.glyphscript.GlyphScript
import np.com.manjultamrakar.glyphkit.glyphscript.GlyphScripts
import np.com.manjultamrakar.glyphkit.glyphscript.Limits
import np.com.manjultamrakar.glyphkit.glyphscript.PatternAnalysis
import np.com.manjultamrakar.glyphkit.glyphscript.Playback
import np.com.manjultamrakar.glyphkit.glyphscript.Problem
import np.com.manjultamrakar.glyphkit.glyphscript.Refinement
import np.com.manjultamrakar.glyphkit.glyphscript.Refiner
import np.com.manjultamrakar.glyphkit.glyphscript.RuntimeInput
import np.com.manjultamrakar.glyphkit.glyphscript.Variations
import np.com.manjultamrakar.glyphkit.observability.Observability
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventContext
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.observability.api.Ids
import np.com.manjultamrakar.glyphkit.observability.api.Metric

private const val PATTERN_ID = "Id of a built-in or saved pattern. Give this or script."
private const val SCRIPT = "A whole GlyphScript. Its form is in glyph_get_animation_schema. Give this or patternId."

@Serializable class DeviceArgument(val device: String = DeviceProfile.PHONE_2A.id)
@Serializable class PatternArgument(@About(PATTERN_ID) val patternId: String? = null, @About(SCRIPT) val script: JsonObject? = null)
@Serializable class ListArguments(val status: ItemStatus? = null, val includeBuiltIn: Boolean = true)
@Serializable class VariationArguments(
    @About(PATTERN_ID) val patternId: String? = null, @About(SCRIPT) val script: JsonObject? = null,
    @About("1 to 8") val count: Int = 3, @About("Another seed gives another selection") val seed: Long = 1,
)
@Serializable class FrameArguments(
    @About(PATTERN_ID) val patternId: String? = null, @About(SCRIPT) val script: JsonObject? = null,
    @About("Moments to draw, at most 6") val timesMs: List<Double> = listOf(0.0), val style: PictureStyle = PictureStyle.PHONE,
    @About("Values for the pattern's parameters") val parameters: Map<String, Double> = emptyMap(),
)
@Serializable class SheetArguments(
    @About(PATTERN_ID) val patternId: String? = null, @About(SCRIPT) val script: JsonObject? = null,
    @About("2 to 24") val frameCount: Int = 12, @About("1 to 8") val columns: Int = 4, val includeTimestamps: Boolean = true,
    val style: PictureStyle = PictureStyle.GLYPHS_ONLY, val device: String = DeviceProfile.PHONE_2A.id, val parameters: Map<String, Double> = emptyMap(),
)
@Serializable class CompareArguments(@About("2 to 6 ids") val patternIds: List<String> = emptyList(), @About("Whole scripts, on their own or next to ids") val scripts: List<JsonObject> = emptyList())
@Serializable class AnalyzeArguments(@About(PATTERN_ID) val patternId: String? = null, @About(SCRIPT) val script: JsonObject? = null, @About("Adds a light-over-time picture and a brightness chart") val includePictures: Boolean = true)
@Serializable class PlayArguments(@About(PATTERN_ID) val patternId: String? = null, @About(SCRIPT) val script: JsonObject? = null)
@Serializable class SuggestArguments(
    @About("1 to 6 whole scripts, each with its own name") val scripts: List<JsonObject>,
    @About("Shown to the person above the suggestions") val note: String = "",
)
@Serializable class RefineArguments(
    @About("A saved or suggested pattern") val patternId: String,
    @About("Ready-made changes, applied in order") val changes: List<Refinement> = emptyList(),
    @About("Or a whole new script for this pattern") val script: JsonObject? = null, @About("What changed, for the history") val note: String = "",
)
@Serializable class SaveArguments(@About("An existing suggestion to keep") val patternId: String? = null, @About("Or a new script") val script: JsonObject? = null)
@Serializable class AssignArguments(
    val patternId: String, @About("For example AGENT_TURN_STARTED or BUILD_SUCCEEDED") val events: Set<EventType>,
    @About("claude-code, codex, gradle … Leave out for every tool") val source: String? = null, val project: String? = null,
    @About("Only for work that took at least this long") val minimumDurationSeconds: Double? = null,
)
@Serializable class ExportArguments(val patternId: String)
@Serializable class ImportArguments(@About("The text of an exported pattern") val text: String)

@Serializable data class PatternInfo(val id: String, val name: String, val description: String, val author: String, val status: ItemStatus, val durationMs: Int, val repeatCount: Int, val version: Int = 1, val favourite: Boolean = false)
@Serializable data class Verdict(val valid: Boolean, val problems: List<Problem>, val analysis: PatternAnalysis? = null)
@Serializable data class Variation(val script: GlyphScript, val analysis: PatternAnalysis)
@Serializable data class Compared(val number: Int, val name: String, val analysis: PatternAnalysis)
@Serializable data class FeedbackItem(val patternId: String, val name: String, val status: ItemStatus, val favourite: Boolean, val version: Int, val requests: List<Feedback>)
@Serializable data class Suggested(val batch: String, val patterns: List<PatternInfo>, val shownOnPhone: Boolean, val message: String)
@Serializable data class Refined(val pattern: PatternInfo, val script: GlyphScript, val analysis: PatternAnalysis)
@Serializable data class Assigned(val rule: Rule)

class DesignTools(private val library: Library, private val player: Player, private val rules: () -> List<Rule>, private val observability: Observability) {
    val tools: List<Tool<*>> = listOf(
        tool<NoArguments>("glyph_get_animation_schema", Permission.DESIGN, "The JSON Schema of GlyphScript, the format patterns are written in, with an example. Read it before writing a pattern.") {
            val schema = Schema()
            val root = schema.of(GlyphScript.serializer().descriptor)
            Reply(buildJsonObject {
                put("schema", JsonObject(root + ("\$defs" to schema.definitions())))
                put("example", Json.parseToJsonElement(GlyphScripts.encode(BuiltInPatterns.byId.getValue("midnight-comet"))))
                put("reactiveExample", Json.parseToJsonElement(GlyphScripts.encode(BuiltInPatterns.byId.getValue("agent-activity"))))
                put("runtimeInputs", RuntimeInput.entries.joinToString())
                put("limits", "At most ${Limits.MAX_LEAVES} tracks, ${Limits.MAX_DEPTH} levels, ${Limits.MAX_KEYFRAMES} keyframes a track and ${Limits.MAX_PARAMETERS} parameters. A zone may flash at most 3 times a second. repeatCount 0 repeats until stopped.")
            })
        },
        tool<NoArguments>("glyph_get_effect_catalog", Permission.DESIGN, "Every effect a track can use, what it looks like and which settings matter to it.") {
            Reply(JsonObject(Effect.entries.associate { it.name to buildJsonObject { put("looks", it.summary); put("movesAlongChannels", it.spatial); if (it.uses.isNotEmpty()) put("settings", it.uses.joinToString()) } }))
        },
        tool<DeviceArgument>("glyph_get_device_geometry", Permission.DESIGN, "Where each light sits, and the groups and order effects travel along.") { reply(device(it.device)) },
        tool<ListArguments>("glyph_list_patterns", Permission.DESIGN, "Built-in patterns, saved ones and suggestions.") { arguments ->
            val own = library.all().filter { arguments.status == null || it.status == arguments.status }.map(::info)
            val builtIn = if (arguments.includeBuiltIn && (arguments.status ?: ItemStatus.SAVED) == ItemStatus.SAVED) BuiltInPatterns.all.map(::info) else emptyList()
            reply(own + builtIn)
        },
        tool<VariationArguments>("glyph_generate_variations", Permission.DESIGN, "Ready-made, always repeatable variations of a pattern: slower, softer, mirrored and so on. For your own ideas, write scripts instead.") { arguments ->
            val base = pattern(arguments.patternId, arguments.script).script
            observability.metrics.count(Metric.MCP_PATTERNS_GENERATED, arguments.count.toLong())
            reply(Variations.generate(base, arguments.count, arguments.seed).map { Variation(it, GlyphScripts.compile(it).analysis!!) })
        },
        tool<PatternArgument>("glyph_validate_pattern", Permission.DESIGN, "Checks a pattern and lists every problem with its place in the script.") { reply(verdict(it, withAnalysis = false)) },
        tool<PatternArgument>("glyph_compile_pattern", Permission.DESIGN, "Checks and compiles a pattern, and measures its brightness, flashing and timing.") { reply(verdict(it, withAnalysis = true)) },
        tool<FrameArguments>("glyph_render_preview", Permission.DESIGN, "Pictures of single moments of a pattern.") { arguments ->
            need(arguments.timesMs.size in 1..6, "timesMs needs 1 to 6 moments")
            val pattern = pattern(arguments.patternId, arguments.script)
            pictured(pattern, "frame")
            Reply(buildJsonObject { put("name", pattern.script.name); put("timesMs", arguments.timesMs.joinToString()) }, arguments.timesMs.map { Pictures.frame(pattern, it.coerceIn(0.0, 600_000.0), arguments.style, arguments.parameters) })
        },
        tool<SheetArguments>("glyph_render_contact_sheet", Permission.DESIGN, "One picture with evenly spaced frames of a pattern. Look at it before you suggest the pattern to anyone.") { arguments ->
            device(arguments.device)
            need(arguments.frameCount in 2..24, "frameCount must be 2 to 24"); need(arguments.columns in 1..8, "columns must be 1 to 8")
            val pattern = pattern(arguments.patternId, arguments.script)
            pictured(pattern, "contact sheet")
            Reply(buildJsonObject { put("name", pattern.script.name); put("coversMs", span(pattern)) }, listOf(Pictures.contactSheet(pattern, arguments.frameCount, arguments.columns, arguments.includeTimestamps, arguments.style, span(pattern), arguments.parameters)))
        },
        tool<CompareArguments>("glyph_compare_patterns", Permission.DESIGN, "One picture with a strip of frames and a light-over-time chart per pattern, and their measurements side by side.") { arguments ->
            val patterns = arguments.patternIds.map { pattern(it, null) } + arguments.scripts.map { pattern(null, it) }
            need(patterns.size in 2..6, "Give 2 to 6 patterns")
            Reply(reply(patterns.mapIndexed { i, it -> Compared(i + 1, it.script.name, GlyphScripts.compile(it.script).analysis!!) }).json, listOf(Pictures.comparison(patterns, ::span)))
        },
        tool<AnalyzeArguments>("glyph_analyze_pattern", Permission.DESIGN, "Duration, brightness, flashing and update rate of a pattern. The intensity is an estimate of how striking it looks, not of power use.") { arguments ->
            val pattern = pattern(arguments.patternId, arguments.script)
            val result = GlyphScripts.compile(pattern.script)
            Reply(reply(Verdict(true, result.problems, result.analysis)).json, if (arguments.includePictures) listOf(Pictures.heatmap(pattern, span(pattern)), Pictures.brightness(pattern, span(pattern))) else emptyList())
        },
        tool<PlayArguments>("glyph_preview_pattern", Permission.PREVIEW, "Plays a pattern on the phone's real lights, once. Look at a contact sheet first. The person's limits and quiet hours apply. The answer says whether frames were handed to the lights, never that light was seen.", changes = true) { arguments ->
            val script = pattern(arguments.patternId, arguments.script).script
            val once = if (script.repeatCount == 0) script.copy(repeatCount = maxOf(1, 6_000 / script.durationMs)) else script
            observability.analytics.track(EventType.PATTERN_PREVIEWED, EventContext(trace), properties = mapOf("patternId" to (script.id ?: script.name), "output" to "phone"))
            reply(player.play(once, Origin.AGENT, Priority.NORMAL, trace))
        },
        tool<SuggestArguments>("glyph_preview_variations", Permission.DESIGN, "Puts 1 to 6 patterns side by side in the phone app, where the person can compare, try, save or reject them. Ask for their choice with glyph_get_preview_feedback; nothing is pushed to you.", changes = true) { arguments ->
            need(arguments.scripts.size in 1..6, "Give 1 to 6 scripts")
            val scripts = arguments.scripts.map { pattern(null, it).script }
            val batch = Ids.shortId()
            val items = scripts.map { library.add(it, client, ItemStatus.SUGGESTED, arguments.note.take(120).ifEmpty { "Suggested" }, batch, EventContext(trace)) }
            for (item in items) observability.analytics.track(EventType.MCP_PATTERN_GENERATED, EventContext(trace), properties = mapOf("client" to client, "patternId" to item.id))
            observability.metrics.count(Metric.MCP_PATTERNS_GENERATED, items.size.toLong())
            reply(Suggested(batch, items.map(::info), player.phoneConnected, if (player.phoneConnected) "They are in the phone app under Agent creations" else "No phone is connected. They will appear there once it is"))
        },
        tool<NoArguments>("glyph_get_preview_feedback", Permission.DESIGN, "What the person did with your suggestions: saved, rejected, marked as favourite, or asked to change.") {
            reply(library.all().filter { it.author == client }.take(40).map { item -> FeedbackItem(item.id, item.script.name, item.status, item.favourite, item.current, item.feedback.filter { !it.answered }) })
        },
        tool<RefineArguments>("glyph_refine_pattern", Permission.DESIGN, "Changes a saved or suggested pattern and keeps the earlier version. Changing a built-in one makes a copy.", changes = true) { arguments ->
            need(arguments.changes.isNotEmpty() != (arguments.script != null), "Give either changes or a script")
            val current = library.require(arguments.patternId)
            val next = if (arguments.script != null) pattern(null, arguments.script).script.copy(id = arguments.patternId) else arguments.changes.fold(current, Refiner::refine)
            val item = library.revise(arguments.patternId, next, client, arguments.note.ifEmpty { arguments.changes.joinToString { it.label }.ifEmpty { "Changed" } })
            reply(Refined(info(item), item.script, GlyphScripts.compile(item.script).analysis!!))
        },
        tool<SaveArguments>("glyph_save_pattern", Permission.DESIGN, "Keeps a suggestion, or saves a new script. Do this once the person has chosen.", changes = true) { arguments ->
            need((arguments.patternId != null) != (arguments.script != null), "Give either patternId or script")
            reply(info(if (arguments.patternId != null) library.setStatus(arguments.patternId, ItemStatus.SAVED) else library.add(pattern(null, arguments.script).script, client, ItemStatus.SAVED, "Saved", trace = EventContext(trace))))
        },
        tool<AssignArguments>("glyph_assign_pattern", Permission.ASSIGN, "Makes a pattern answer an event from now on, for example AGENT_TURN_STARTED in claude-code. Patterns for work in progress repeat until the work ends.", changes = true) { arguments ->
            reply(Assigned(library.assign(arguments.patternId, arguments.events, arguments.source, arguments.project, arguments.minimumDurationSeconds, client)))
        },
        tool<NoArguments>("glyph_list_rules", Permission.DESIGN, "Which pattern answers which event.") { reply(rules()) },
        tool<ExportArguments>("glyph_export_pattern", Permission.DESIGN, "A pattern as text that can be shared and imported elsewhere.") { arguments ->
            observability.analytics.track(EventType.PATTERN_EXPORTED, EventContext(trace), properties = mapOf("patternId" to arguments.patternId))
            Reply(buildJsonObject { put("text", GlyphScripts.encode(library.require(arguments.patternId))) })
        },
        tool<ImportArguments>("glyph_import_pattern", Permission.DESIGN, "Checks an exported pattern and saves it.", changes = true) { arguments ->
            val result = library.compile(arguments.text)
            if (!result.ok) throw library.refusal(result)
            val item = library.add(result.script!!, client, ItemStatus.SAVED, "Imported", trace = EventContext(trace))
            observability.analytics.track(EventType.PATTERN_IMPORTED, EventContext(trace), properties = mapOf("patternId" to item.id))
            reply(info(item))
        },
        tool<NoArguments>("glyph_stop", Permission.PREVIEW, "Turns the lights off now and empties the queue.", changes = true) {
            player.stop()?.let { throw Refusal(it, it.hint) }
            Reply(buildJsonObject { put("stopped", JsonPrimitive(true)) })
        },
    )

    private fun need(condition: Boolean, message: String) { if (!condition) throw Refusal(ErrorCode.MCP_INVALID_ARGUMENTS, message) }

    private fun device(id: String) = DeviceProfile.byId(id) ?: throw Refusal(ErrorCode.SDK_UNSUPPORTED_DEVICE, "Known devices: ${DeviceProfile.all.joinToString { it.id }}")

    private fun compile(patternId: String?, script: JsonObject?) = library.compile(
        when {
            (patternId != null) == (script != null) -> throw Refusal(ErrorCode.MCP_INVALID_ARGUMENTS, "Give either patternId or script")
            patternId != null -> GlyphScripts.encode(library.require(patternId))
            else -> script.toString()
        },
    )

    private fun pattern(patternId: String?, script: JsonObject?): CompiledPattern {
        val result = compile(patternId, script)
        if (!result.ok) {
            observability.metrics.count(Metric.MCP_VALIDATION_FAILURES)
            throw library.refusal(result)
        }
        return GlyphScripts.compile(result.script!!.copy(extends = null)).pattern!!
    }

    private fun Caller.verdict(argument: PatternArgument, withAnalysis: Boolean): Verdict {
        val result = compile(argument.patternId, argument.script)
        val id = argument.patternId ?: result.script?.name
        observability.analytics.track(if (result.ok) EventType.PATTERN_VALIDATED else EventType.PATTERN_VALIDATION_FAILED, EventContext(trace), properties = mapOf("patternId" to id, "problem" to result.errors.firstOrNull()?.path))
        return Verdict(result.ok, result.problems, result.analysis.takeIf { withAnalysis })
    }

    private fun Caller.pictured(pattern: CompiledPattern, kind: String) =
        observability.analytics.track(EventType.MCP_PREVIEW_GENERATED, EventContext(trace), properties = mapOf("client" to client, "patternId" to (pattern.script.id ?: pattern.script.name), "kind" to kind))

    private fun span(pattern: CompiledPattern) = pattern.playMs * if (pattern.script.playback == Playback.ALTERNATE && pattern.script.repeatCount != 1) 2 else 1

    private fun info(item: LibraryItem) = item.script.run { PatternInfo(item.id, name, description, item.author, item.status, durationMs, repeatCount, item.current, item.favourite) }
    private fun info(script: GlyphScript) = script.run { PatternInfo(id!!, name, description, "glyphkit", ItemStatus.SAVED, durationMs, repeatCount) }
}
