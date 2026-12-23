/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.updater.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import org.evolution.updater.R
import org.evolution.updater.data.Changelog
import org.evolution.updater.data.ChangelogState
import org.evolution.updater.deviceinfo.DeviceInfoUtils
import org.evolution.updater.util.StringUtil

private const val COLLAPSED_CHANGES = 5
private val OuterCorner = 20.dp
private val InnerCorner = 4.dp
private val CardPadding = 16.dp

// Lines the label of a text button up with the text above it.
private val TextButtonOffset = -ButtonDefaults.TextButtonContentPadding
    .calculateLeftPadding(LayoutDirection.Ltr)

/** The whole changelog on a screen of its own. */
@Composable
fun ChangelogScreen(
    state: ChangelogState,
    buildTimestamp: Long,
    onRetryClick: () -> Unit,
    onBackClick: () -> Unit,
) {
    BackHandler(onBack = onBackClick)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = HorizontalPadding, vertical = 8.dp),
            ) {
                FilledTonalIconButton(
                    onClick = onBackClick,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                    )
                }
            }
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = ContentMaxWidth)
                    .fillMaxWidth(),
            ) {
                ScreenHeader(stringResource(R.string.changelog_title))
                Column(modifier = Modifier.padding(horizontal = HorizontalPadding)) {
                    (state as? ChangelogState.Loaded)?.changelog?.let {
                        ChangelogIntro(it, buildTimestamp)
                    }
                    ChangelogContent(
                        state = state,
                        onRetryClick = onRetryClick,
                        collapsible = false,
                        modifier = Modifier.padding(top = 24.dp, bottom = 24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChangelogIntro(changelog: Changelog, buildTimestamp: Long) {
    val context = LocalContext.current
    val version = changelog.version
    if (version == null || changelog.androidVersion == null) {
        if (changelog.intro.isNotEmpty()) {
            Text(
                text = changelog.intro,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
        return
    }

    BuildTitle(
        text = stringResource(R.string.list_build_version, version),
        modifier = Modifier.padding(top = 32.dp),
    )
    BuildFacts(
        facts = listOf(
            StringUtil.formatBuildDate(context, buildTimestamp),
            changelog.androidVersionText().orEmpty(),
            changelog.securityPatchText().orEmpty(),
        ),
        modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
internal fun BuildTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    )
}

/** Shows the non-empty [facts] about a build as chips. */
@Composable
internal fun BuildFacts(facts: List<String>, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        facts.filter { it.isNotEmpty() }.forEach { fact ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = fact,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .heightIn(min = 32.dp)
                        .wrapContentHeight()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
internal fun Changelog.androidVersionText(): String? =
    androidVersion?.let { stringResource(R.string.header_android_version, it) }

@Composable
internal fun Changelog.securityPatchText(): String? = securityPatch?.let {
    securityPatchText(StringUtil.formatSecurityPatch(LocalContext.current, it))
}

@Composable
internal fun securityPatchText(month: String): String =
    if (month.isEmpty()) "" else stringResource(R.string.list_security_update, month)

@Composable
fun ChangelogContent(
    state: ChangelogState,
    onRetryClick: () -> Unit,
    modifier: Modifier = Modifier,
    collapsible: Boolean = true,
) {
    when (state) {
        ChangelogState.Idle -> Unit
        ChangelogState.Loading -> ChangelogLoading(modifier)
        ChangelogState.Error -> ChangelogError(onRetryClick, modifier)
        is ChangelogState.Loaded -> when {
            state.changelog != null -> ChangelogSections(state.changelog, collapsible, modifier)
            state.markdown.isEmpty() -> Text(
                text = stringResource(R.string.changelog_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier,
            )
            else -> MarkdownText(markdown = state.markdown, modifier = modifier)
        }
    }
}

@Composable
private fun ChangelogSections(
    changelog: Changelog,
    collapsible: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        changelog.sections.forEachIndexed { index, section ->
            val top = if (index == 0) OuterCorner else InnerCorner
            val bottom = if (index == changelog.sections.lastIndex) OuterCorner else InnerCorner
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(top, top, bottom, bottom),
                color = MaterialTheme.colorScheme.surfaceBright,
            ) {
                ChangelogSection(section, collapsible)
            }
        }
    }
}

@Composable
private fun ChangelogSection(section: Changelog.Section, collapsible: Boolean) {
    val hiddenChanges = if (collapsible) section.changeCount - COLLAPSED_CHANGES else 0
    var expanded by rememberSaveable(section) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .animateContentSize()
            .padding(CardPadding),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = sectionTitle(section.title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            if (!section.isNotes) {
                Text(
                    text = "%d".format(section.changeCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }

        var remaining =
            if (hiddenChanges > 0 && !expanded) COLLAPSED_CHANGES else section.changeCount
        section.groups.forEach { group ->
            if (remaining <= 0) return@forEach
            val changes = group.changes.take(remaining)
            remaining -= changes.size
            ChangelogGroup(group.component, changes)
        }

        if (hiddenChanges > 0) {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier
                    .padding(top = 4.dp)
                    .offset(x = TextButtonOffset),
            ) {
                Text(
                    if (expanded) {
                        stringResource(R.string.changelog_show_less)
                    } else {
                        pluralStringResource(
                            R.plurals.changelog_show_more,
                            hiddenChanges,
                            hiddenChanges,
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun ChangelogGroup(component: String?, changes: List<String>) {
    Column(modifier = Modifier.padding(top = 12.dp)) {
        component?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        changes.forEach { change ->
            Row(modifier = Modifier.padding(top = 4.dp)) {
                Text(
                    text = "•",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Text(
                    text = change,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun sectionTitle(title: String): String = when (title) {
    Changelog.NOTES -> stringResource(R.string.changelog_section_notes)
    "Known bugs" -> stringResource(R.string.changelog_section_known_bugs)
    "Device changes" -> stringResource(R.string.changelog_section_device)
    "Unofficial ROM changes" -> stringResource(R.string.changelog_section_unofficial_rom)
    "Notable ROM changes" -> stringResource(R.string.changelog_section_notable_rom)
    else -> title
}

@Composable
private fun ChangelogLoading(modifier: Modifier = Modifier) {
    val description = stringResource(R.string.changelog_loading)
    ChangelogCard(modifier.semantics { contentDescription = description }) {
        listOf(0.4f, 1f, 0.85f, 0.65f).forEach { width ->
            Box(
                modifier = Modifier
                    .padding(vertical = 6.dp)
                    .fillMaxWidth(width)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
        }
    }
}

@Composable
private fun ChangelogError(onRetryClick: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    ChangelogCard(modifier) {
        Text(
            text = stringResource(R.string.changelog_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
            modifier = Modifier
                .padding(top = 4.dp)
                .offset(x = TextButtonOffset),
        ) {
            TextButton(onClick = onRetryClick) {
                Text(stringResource(R.string.changelog_retry))
            }
            TextButton(
                onClick = {
                    val url = context.getString(R.string.menu_changelog_url, DeviceInfoUtils.device)
                    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                },
            ) {
                Text(stringResource(R.string.changelog_view_all))
            }
        }
    }
}

@Composable
private fun ChangelogCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(OuterCorner),
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        Column(modifier = Modifier.padding(CardPadding)) { content() }
    }
}
