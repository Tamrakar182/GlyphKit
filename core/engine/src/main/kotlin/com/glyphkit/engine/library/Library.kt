package com.glyphkit.engine.library

import com.glyphkit.engine.rules.RuleSettings
import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.glyphscript.Refinement
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.Timestamp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Patterns an agent made are suggestions until a person, or the agent on their behalf, saves them. */
@Serializable enum class ItemStatus { SUGGESTED, SAVED, REJECTED }

@Serializable
data class Revision(val number: Int, val at: Timestamp, val author: String, val note: String, val script: GlyphScript)

/** What a person asked an agent to change. The agent reads it when it next looks. */
@Serializable
data class Feedback(val at: Timestamp, val change: Refinement? = null, val text: String? = null, val answered: Boolean = false)

@Serializable
data class LibraryItem(
    val id: String,
    /** Who made it, such as `claude-code` or `user`. */
    val author: String,
    val status: ItemStatus,
    /** Oldest first, never empty. */
    val revisions: List<Revision>,
    /** Suggestions that arrived together are compared together. */
    val batch: String? = null,
    val favourite: Boolean = false,
    val feedback: List<Feedback> = emptyList(),
) {
    val script: GlyphScript get() = revisions.last().script
    val current: Int get() = revisions.last().number
}

/** Everything the phone can do to the library, which lives on the desktop. */
@Serializable
sealed interface LibraryAction {
    val id: String

    @Serializable @SerialName("save") data class Save(override val id: String) : LibraryAction
    @Serializable @SerialName("reject") data class Reject(override val id: String) : LibraryAction
    @Serializable @SerialName("delete") data class Delete(override val id: String) : LibraryAction
    @Serializable @SerialName("rename") data class Rename(override val id: String, val name: String) : LibraryAction
    @Serializable @SerialName("duplicate") data class Duplicate(override val id: String) : LibraryAction
    @Serializable @SerialName("favourite") data class Favourite(override val id: String, val on: Boolean) : LibraryAction
    @Serializable @SerialName("edit") data class Edit(override val id: String, val script: GlyphScript, val note: String) : LibraryAction
    @Serializable @SerialName("restore") data class Restore(override val id: String, val revision: Int) : LibraryAction
    @Serializable @SerialName("ask") data class Ask(override val id: String, val change: Refinement? = null, val text: String? = null) : LibraryAction
    /** Plays the pattern whenever [event] happens, in one tool or in all of them. */
    @Serializable @SerialName("assign") data class Assign(override val id: String, val event: EventType, val source: String? = null) : LibraryAction
}

/** What a person can do to the rules, from the phone or the command line. [id] is the rule's. */
@Serializable
sealed interface RuleAction : LibraryAction {
    @Serializable @SerialName("change_rule") data class Change(override val id: String, val settings: RuleSettings) : RuleAction
    @Serializable @SerialName("delete_rule") data class Delete(override val id: String) : RuleAction
    /** Puts the built-in rules back as they were. Others stay. */
    @Serializable @SerialName("restore_rules") data class Restore(override val id: String = "") : RuleAction
}
