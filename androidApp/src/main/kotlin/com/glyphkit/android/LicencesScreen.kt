package com.glyphkit.android

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.glyphkit.ui.Group
import com.glyphkit.ui.Heading
import com.glyphkit.ui.OpenRow

/** One line of `licenses/app.txt`, which the build checks against the libraries in the app. */
private class Part(val section: String, val name: String, val author: String, val licence: String, val file: String)

private fun Context.licence(file: String) = assets.open("licences/$file").bufferedReader().use { it.readText() }

private fun Context.parts() = licence("app.txt").lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line -> line.split("|").let { Part(it[0], it[1], it[2], it[3], it[4]) } }

/** The texts are broken for wide screens. Here every paragraph is one piece, without the lines drawn between them. */
private fun paragraphs(text: String) = text.split(Regex("\\n\\s*\\n")).map { part -> part.lines().filter { it.any(Char::isLetterOrDigit) }.joinToString(" ") { it.trim() } }.filter { it.isNotEmpty() }

@Composable
fun LicencesScreen(insets: PaddingValues, back: () -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val sections = remember { context.parts().groupBy { it.section }.toList() }
    LazyColumn(contentPadding = insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Heading("Licences", back, "GlyphKit and everything in this app that others made.") }
        for ((section, parts) in sections) {
            if (section.isNotEmpty()) item { Text(section, Modifier.padding(start = 16.dp, top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium) }
            item { Group { for (part in parts) OpenRow(part.name, "${part.author} · ${part.licence}") { open(part.name) } } }
        }
    }
}

@Composable
fun LicenceScreen(name: String, insets: PaddingValues, back: () -> Unit) {
    val context = LocalContext.current
    val part = remember(name) { context.parts().firstOrNull { it.name == name } }
    val text = remember(name) {
        if (part == null || part.file.isEmpty()) listOf("${part?.author ?: "Its maker"} publishes this for makers of apps, without saying under which licence. It belongs to ${part?.author ?: "them"}.")
        else paragraphs(context.licence(part.file))
    }
    SelectionContainer {
        LazyColumn(contentPadding = insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Heading(name, back, part?.let { "${it.author} · ${it.licence}" }) }
            items(text) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
