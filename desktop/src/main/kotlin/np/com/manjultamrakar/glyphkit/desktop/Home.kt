package np.com.manjultamrakar.glyphkit.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.serialization.Serializable
import np.com.manjultamrakar.glyphkit.desktop.mcp.Permission
import np.com.manjultamrakar.glyphkit.engine.protocol.NetworkPath
import np.com.manjultamrakar.glyphkit.engine.rules.DefaultRules
import np.com.manjultamrakar.glyphkit.engine.rules.Rule
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.Ids
import np.com.manjultamrakar.glyphkit.observability.api.Timestamp
import np.com.manjultamrakar.glyphkit.observability.storage.writeAtomically

@Serializable
data class PairedDevice(val id: String, val model: String, val secret: String, val pairedAt: Timestamp)

class Home(val directory: File = File(System.getenv("GLYPHKIT_HOME") ?: "${System.getProperty("user.home")}/.glyphkit")) {
    init {
        directory.mkdirs()
        val _ = runCatching { Files.setPosixFilePermissions(directory.toPath(), PosixFilePermissions.fromString("rwx------")) }
    }

    val token: String by lazy {
        val file = File(directory, "token")
        if (file.exists()) file.readText().trim() else Ids.secret().also { writeAtomically(file, it) }
    }

    fun writeHookConfig() = writeAtomically(File(directory, "hook.curl"), "header = \"Authorization: Bearer $token\"\n")

    private val devicesFile = File(directory, "devices.json")
    private val rulesFile = File(directory, "rules.json")
    private val permissionsFile = File(directory, "permissions.json")
    private val networkFile = File(directory, "network.json")
    private val projectsFile = File(directory, "projects.json")

    @Volatile var devices: List<PairedDevice> = read(devicesFile) ?: emptyList(); private set
    @Volatile var rules: List<Rule> = read(rulesFile) ?: DefaultRules.all; private set
    @Volatile var permissions: Map<String, Set<Permission>> = read(permissionsFile) ?: emptyMap(); private set

    @Volatile var network: Set<NetworkPath> = read(networkFile) ?: emptySet(); private set

    @Volatile var projects: Map<String, String> = read(projectsFile) ?: emptyMap(); private set

    private inline fun <reified T> read(file: File): T? = runCatching { GlyphJson.decodeFromString<T>(file.readText()) }.getOrNull()

    @Synchronized fun saveDevice(device: PairedDevice) = saveDevices(devices.filter { it.id != device.id } + device)

    @Synchronized fun forgetDevices() = saveDevices(emptyList())

    private fun saveDevices(all: List<PairedDevice>) {
        devices = all
        writeAtomically(devicesFile, GlyphJson.encodeToString(all))
    }

    @Synchronized fun saveRules(all: List<Rule>) {
        rules = all
        writeAtomically(rulesFile, GlyphJson.encodeToString(all))
    }

    @Synchronized fun saveNetwork(all: Set<NetworkPath>) {
        network = all
        writeAtomically(networkFile, GlyphJson.encodeToString(all))
    }

    @Synchronized fun saveProjects(all: Map<String, String>) {
        projects = all
        writeAtomically(projectsFile, GlyphJson.encodeToString(all))
    }

    @Synchronized fun savePermissions(all: Map<String, Set<Permission>>) {
        permissions = all
        writeAtomically(permissionsFile, GlyphJson.encodeToString(all))
    }
}
