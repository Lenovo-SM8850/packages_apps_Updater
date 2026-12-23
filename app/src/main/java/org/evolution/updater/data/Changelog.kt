/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.updater.data

import java.time.DateTimeException
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The published plain text changelog, split into its underlined sections. */
data class Changelog(
    val intro: String,
    val sections: List<Section>,
) {
    data class Section(val title: String, val groups: List<Group>) {
        val changeCount = groups.sumOf { it.changes.size }
        val isNotes = title == NOTES
    }

    /** Changes of one component, or changes without a component when it is null. */
    data class Group(val component: String?, val changes: List<String>)

    /** The ROM version the intro names, such as "12.5". Older changelogs name none. */
    val version: String?
        get() = VERSION.find(intro)?.groupValues?.get(1)

    /** The Android version the intro names, such as "17 QPR0". */
    val androidVersion: String?
        get() = INTRO.find(intro)?.groupValues?.get(1)

    /** The security patch month the intro names, as a patch level date. */
    val securityPatch: String?
        get() = INTRO.find(intro)?.groupValues?.get(2)?.let {
            try {
                YearMonth.parse(it, MONTH_FORMAT).atDay(1).toString()
            } catch (_: DateTimeException) {
                null
            }
        }

    companion object {
        const val NOTES = "Notes"

        private val VERSION = Regex("""Evolution X (\d[\d.]*)""")
        private val INTRO = Regex("""Android (\d+(?: QPR\d+)?) with (\w+ \d{4}) security patches""")
        private val MONTH_FORMAT = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
        private val UNDERLINE = Regex("={3,}")
        private val COMPONENT = Regex("""([A-Z][\w ./&+-]{0,39}): +(\S.*)""")

        /** Returns null when the text has no underlined sections with changes. */
        fun parse(lines: List<String>): Changelog? {
            val text = lines.map { it.trim() }
            val headers = text.indices.filter { index ->
                text[index].length > 1 && text[index].endsWith(':') &&
                    text.getOrNull(index + 1)?.matches(UNDERLINE) == true
            }
            if (headers.isEmpty()) return null

            val sections = headers.mapIndexedNotNull { position, header ->
                val end = headers.getOrElse(position + 1) { text.size }
                val changes = text.subList(header + 2, end).filter { it.isNotEmpty() }
                if (changes.isEmpty()) {
                    null
                } else {
                    Section(text[header].removeSuffix(":"), group(changes))
                }
            }
            if (sections.isEmpty()) return null

            // The notes barely change between builds, so list the changes first.
            return Changelog(
                intro = text.subList(0, headers.first()).filter { it.isNotEmpty() }
                    .joinToString("\n"),
                sections = sections.sortedBy { it.isNotes },
            )
        }

        private fun group(changes: List<String>): List<Group> =
            changes.map { change ->
                // Bulleted lines are sentences, not "Component: Change" entries.
                val match = if (change.startsWith("- ")) null else COMPONENT.matchEntire(change)
                match?.destructured?.let { (component, text) -> component to text }
                    ?: (null to change.removePrefix("- "))
            }.groupBy({ it.first }, { it.second })
                .map { (component, texts) -> Group(component, texts) }
                // Without a heading they would seem to belong to the component above.
                .sortedBy { it.component != null }
    }
}
