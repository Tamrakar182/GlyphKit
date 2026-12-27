package np.com.manjultamrakar.glyphkit.engine.library

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import np.com.manjultamrakar.glyphkit.engine.rules.RuleSettings
import np.com.manjultamrakar.glyphkit.glyphscript.GlyphScript
import np.com.manjultamrakar.glyphkit.glyphscript.Refinement
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.observability.api.Timestamp

@Serializable enum class ItemStatus { SUGGESTED, SAVED, REJECTED }

@Serializable
data class Revision(val number: Int, val at: Timestamp, val author: String, val note: String, val script: GlyphScript)

@Serializable
data class Feedback(val at: Timestamp, val change: Refinement? = null, val text: String? = null, val answered: Boolean = false)

@Serializable
data class LibraryItem(
    val id: String,
    val author: String,
    val status: ItemStatus,
    val revisions: List<Revision>,
    val batch: String? = null,
    val favourite: Boolean = false,
    val feedback: List<Feedback> = emptyList(),
) {
    val script: GlyphScript get() = revisions.last().script
    val current: Int get() = revisions.last().number
}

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
    @Serializable @SerialName("assign") data class Assign(override val id: String, val event: EventType, val source: String? = null) : LibraryAction
}

@Serializable
sealed interface RuleAction : LibraryAction {
    @Serializable @SerialName("change_rule") data class Change(override val id: String, val settings: RuleSettings) : RuleAction
    @Serializable @SerialName("delete_rule") data class Delete(override val id: String) : RuleAction
    @Serializable @SerialName("restore_rules") data class Restore(override val id: String = "") : RuleAction
}
