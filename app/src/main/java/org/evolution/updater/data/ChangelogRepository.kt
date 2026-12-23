/*
 * SPDX-FileCopyrightText: 2026 PixelOS
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.updater.data

import android.content.Context
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.evolution.updater.R
import org.evolution.updater.deviceinfo.DeviceInfoUtils

sealed interface ChangelogState {
    data object Idle : ChangelogState

    data object Loading : ChangelogState

    /** [changelog] is null when the text has no known sections and [markdown] shows it as is. */
    data class Loaded(val markdown: String, val changelog: Changelog?) : ChangelogState

    data object Error : ChangelogState
}

/** Fetches the plain text changelog the OTA server publishes for the device. */
class ChangelogRepository(private val context: Context) {
    private val client =
        OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).followRedirects(false).build()

    @Volatile private var cachedKey: String? = null

    @Volatile private var cachedChangelog: ChangelogState.Loaded? = null

    /** The server only keeps the changelog of its newest build, made at [buildTimestamp]. */
    suspend fun fetchChangelog(buildTimestamp: Long): ChangelogState.Loaded =
        withContext(Dispatchers.IO) {
            val device = DeviceInfoUtils.device
            require(device.isNotBlank()) { "Missing ro.evolution.device" }

            val key = "$device/$buildTimestamp"
            if (cachedKey == key) {
                cachedChangelog?.let {
                    return@withContext it
                }
            }

            val url = context.getString(R.string.menu_changelog_url, device)
            val lines = fetch(url).trimEnd().lines()
            val truncated = lines.size > MAX_LINES
            val changelog =
                ChangelogState.Loaded(
                    markdown = toMarkdown(lines.take(MAX_LINES), truncated, url),
                    changelog = if (truncated) null else Changelog.parse(lines),
                )
            cachedKey = key
            cachedChangelog = changelog
            changelog
        }

    private fun fetch(url: String): String {
        require(url.startsWith("https://")) { "Changelog URL must use HTTPS" }

        return client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Unexpected changelog HTTP status: ${response.code}")
            }
            val body = response.body ?: throw IOException("Empty changelog response")
            val contentLength = body.contentLength()
            if (contentLength > MAX_RESPONSE_BYTES) {
                throw IOException("Changelog response is too large: $contentLength bytes")
            }
            val source = body.source()
            if (source.request(MAX_RESPONSE_BYTES + 1)) {
                throw IOException("Changelog response exceeds $MAX_RESPONSE_BYTES bytes")
            }
            source.readByteArray().decodeToString()
        }
    }

    // The changelog is plain text, so keep its line breaks and don't let Markdown reinterpret it.
    private fun toMarkdown(lines: List<String>, truncated: Boolean, url: String): String =
        buildString {
                lines.forEach { append(it.trimEnd().escapeMarkdown()).append("  \n") }

                if (truncated) {
                    append("\n[")
                        .append(context.getString(R.string.changelog_view_all))
                        .append("](")
                        .append(url)
                        .append(")\n")
                }
            }
            .trim()

    private fun String.escapeMarkdown() = buildString {
        this@escapeMarkdown.forEach {
            if (it in MARKDOWN_SPECIAL_CHARS) {
                append('\\')
            }
            append(it)
        }
    }

    private companion object {
        const val MAX_LINES = 200
        const val MAX_RESPONSE_BYTES = 256L * 1024L

        const val MARKDOWN_SPECIAL_CHARS = "\\`*_{}[]()<>#+-.!|~="
    }
}
