package np.com.manjultamrakar.glyphkit.desktop.integrations

import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import np.com.manjultamrakar.glyphkit.desktop.Home

@Serializable data class ProjectBody(val path: String, val name: String? = null)
@Serializable data class ProjectName(val name: String)

class Projects(private val home: Home) {
    fun alias(path: String): String? {
        if (path.isBlank()) return null
        val hash = hash(path)
        return home.projects[hash] ?: "project-${hash.take(6)}"
    }

    fun name(body: ProjectBody): ProjectName {
        val name = body.name?.replace(Regex("[^\\p{L}\\p{N} ._-]"), "")?.trim()?.take(40)
        if (!name.isNullOrEmpty()) home.saveProjects(home.projects + (hash(body.path) to name))
        return ProjectName(alias(body.path) ?: "-")
    }

    private fun hash(path: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(home.token.toByteArray(), "HmacSHA256")) }
        return mac.doFinal(root(File(path)).path.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }

    private fun root(folder: File): File {
        val parents = generateSequence(runCatching { folder.canonicalFile }.getOrDefault(folder.absoluteFile)) { it.parentFile }.toList()
        return parents.firstOrNull { File(it, ".git").exists() }
            ?: parents.lastOrNull { File(it, "settings.gradle.kts").exists() || File(it, "settings.gradle").exists() }
            ?: parents.first()
    }
}
