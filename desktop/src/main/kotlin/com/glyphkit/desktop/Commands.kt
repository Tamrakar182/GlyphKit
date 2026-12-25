package com.glyphkit.desktop

import com.glyphkit.desktop.integrations.Tool
import com.glyphkit.desktop.mcp.Permission
import com.glyphkit.engine.protocol.NetworkPath

/** One command as help and the shells' completion know it. [words] are what can follow it. */
class Command(val name: String, val takes: String, val summary: String, val more: String = "", val words: List<String> = emptyList())

object Commands {
    private val tools = Tool.entries.map { it.id }

    val groups: List<Pair<String, List<Command>>> = listOf(
        "Get going" to listOf(
            Command("setup", "[tool]", "Set everything up, step by step, or connect one tool",
                "Tools: ${tools.joinToString()}\n\nShows what it would change in the tool's settings and asks first. A copy of each file is kept.\n\n  --yes      Don't ask\n  --print    Only show what would change\n  --remove   Disconnect the tool again", tools + listOf("--yes", "--print", "--remove")),
            Command("doctor", "", "Check everything and say how to fix what's wrong"),
            Command("start", "", "Start the desktop agent in the background"),
            Command("quit", "", "Stop the desktop agent"),
            Command("status", "", "What is connected and what is playing"),
        ),
        "Phone" to listOf(
            Command("pair", "", "Show a code to type into the phone app"),
            Command("unpair", "", "Forget all phones"),
            Command("connect", "", "Let a phone on USB reach the desktop agent"),
            Command("network", "[off | wifi | tailscale | both]", "Let a paired phone connect without a cable", words = listOf("off", "both") + NetworkPath.entries.map { it.name.lowercase() }),
        ),
        "Lights" to listOf(
            Command("play", "<id | file.json>", "Play a pattern"),
            Command("stop", "", "Lights off, now"),
            Command("patterns", "", "List the patterns"),
            Command("rules", "[restore]", "What plays when, or put the built-in rules back", words = listOf("restore")),
            Command("rule", "<id> [on | off | delete]", "Show or change a rule",
                "  --play <pattern>    What to play\n  --min <seconds>     Only if it took at least this long\n  --max <seconds>     Only if it took at most this long\n  --pause <seconds>   Wait this long before playing again\n  --source <tool>     Only from this tool\n  --project <name>    Only in this project\n\nThe word any lifts a condition: glyphkit rule build-success --min any",
                listOf("on", "off", "delete", "--play", "--min", "--max", "--pause", "--source", "--project")),
            Command("event", "<type>", "Report something, for example at the end of a script",
                "  --seconds <n>   How long it took\n  --source <s>    Which tool it was\n  --project <p>   Which project\n  --session <s>   Which session\n  --task <t>      Which task\n\nFor example: glyphkit event BUILD_SUCCEEDED --seconds 30 --source make",
                listOf("BUILD_STARTED", "BUILD_SUCCEEDED", "BUILD_FAILED", "TEST_FAILED", "AGENT_TURN_STARTED", "AGENT_TURN_COMPLETED", "--seconds", "--source", "--project", "--session", "--task")),
        ),
        "Find out why" to listOf(
            Command("why", "", "Explain the last decisions"),
            Command("sessions", "", "Which agents are working, waiting or idle"),
            Command("events", "[--failures]", "List recent events", words = listOf("--failures")),
            Command("traces", "", "List recent traces"),
            Command("trace", "[id | last]", "Show one trace step by step", words = listOf("last")),
            Command("diagnostics", "[file.zip]", "List what a bug report would contain, or write it to a file"),
        ),
        "More" to listOf(
            Command("project", "[name]", "Show or choose the name of the project in this folder"),
            Command("mcp", "[clients | allow | deny]", "Serve the tools to an agent, or choose what each may do",
                "  mcp                               Serve the tools (an agent's settings run this)\n  mcp clients                       What each agent may do\n  mcp allow <agent> <permission>\n  mcp deny <agent> <permission>\n\nPermissions: ${Permission.entries.joinToString { it.name }}", listOf("clients", "allow", "deny")),
            Command("daemon", "", "Run the desktop agent in this window"),
            Command("simulate", "", "Run a simulated phone on this computer"),
            Command("completions", "<bash | zsh | fish>", "Print the completions for a shell", words = listOf("bash", "zsh", "fish")),
            Command("version", "", "Show the version"),
        ),
    )
    val all = groups.flatMap { it.second }

    fun help(bold: (String) -> String): String = buildString {
        appendLine("glyphkit: your development tools on your phone's lights\n")
        appendLine("New here? Run ${bold("glyphkit setup")}.")
        for ((title, commands) in groups) {
            appendLine("\n${bold(title)}")
            for (it in commands) appendLine("  ${it.name.padEnd(12)} ${it.summary}")
        }
        appendLine("\nglyphkit help <command> tells more about one.")
    }

    fun help(name: String): String? = all.firstOrNull { it.name == name }?.let { "glyphkit ${it.name} ${it.takes}".trim() + "\n\n${it.summary}.\n" + if (it.more.isEmpty()) "" else "\n${it.more}\n" }

    /** The command someone probably meant. */
    fun closest(typed: String): String? = all.map { it.name to distance(typed.lowercase(), it.name) }.minBy { it.second }.takeIf { it.second <= maxOf(1, typed.length / 3) }?.first

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1); next[0] = i
            for (j in 1..b.length) next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }

    fun completions(shell: String): String? = when (shell) {
        "bash" -> """
            |_glyphkit() {
            |    local word="${'$'}{COMP_WORDS[COMP_CWORD]}" words=""
            |    if [ "${'$'}COMP_CWORD" -eq 1 ]; then words="${all.joinToString(" ") { it.name }} help"
            |    else case "${'$'}{COMP_WORDS[1]}" in
            |${all.filter { it.words.isNotEmpty() }.joinToString("\n") { "|        ${it.name}) words=\"${it.words.joinToString(" ")}\" ;;" }.replace("\n|", "\n").removePrefix("|")}
            |        play|diagnostics) COMPREPLY=(${'$'}(compgen -f -- "${'$'}word")); return ;;
            |    esac; fi
            |    COMPREPLY=(${'$'}(compgen -W "${'$'}words" -- "${'$'}word"))
            |}
            |complete -F _glyphkit glyphkit
            |
        """.trimMargin()
        "zsh" -> """
            |#compdef glyphkit
            |_glyphkit() {
            |    if (( CURRENT == 2 )); then
            |        local -a commands=(
            |${all.joinToString("\n") { "            '${it.name}:${it.summary.replace("'", "'\\''")}'" }}
            |        )
            |        _describe command commands
            |        return
            |    fi
            |    case "${'$'}words[2]" in
            |${all.filter { it.words.isNotEmpty() }.joinToString("\n") { "        ${it.name}) compadd -- ${it.words.joinToString(" ")} ;;" }}
            |        play|diagnostics) _files ;;
            |    esac
            |}
            |if [ "${'$'}funcstack[1]" = _glyphkit ]; then _glyphkit "${'$'}@"; else compdef _glyphkit glyphkit; fi
            |
        """.trimMargin()
        "fish" -> buildString {
            appendLine("complete -c glyphkit -f")
            for (it in all) appendLine("complete -c glyphkit -n __fish_use_subcommand -a ${it.name} -d '${it.summary.replace("'", "\\'")}'")
            for (it in all) if (it.words.isNotEmpty()) appendLine("complete -c glyphkit -n '__fish_seen_subcommand_from ${it.name}' -a '${it.words.joinToString(" ")}'")
            appendLine("complete -c glyphkit -n '__fish_seen_subcommand_from play diagnostics' -F")
        }
        else -> null
    }
}
