package com.mochy.android.ui.components

import androidx.compose.foundation.text.ClickableText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink

private val knownCommaArtists = listOf(
    "Tyler, The Creator",
    "Portugal. The Man",
    "Earth, Wind & Fire",
    "Crosby, Stills, Nash & Young",
    "Emerson, Lake & Palmer",
)

private data class MetadataToken(
    val text: String,
    val isLink: Boolean,
    val isAlbum: Boolean = false,
)

private fun splitArtistsPreservingKnown(rawArtist: String): List<MetadataToken> {
    val trimmed = rawArtist.trim()
    if (trimmed.isEmpty() || trimmed.equals("Unknown Artist", ignoreCase = true)) {
        return emptyList()
    }
    val placeholders = LinkedHashMap<String, String>()
    var working = trimmed
    knownCommaArtists.forEachIndexed { i, band ->
        if (working.contains(band, ignoreCase = true)) {
            val token = "__BAND_${i}__"
            val regex = Regex(Regex.escape(band), RegexOption.IGNORE_CASE)
            val matched = regex.find(working)?.value ?: band
            placeholders[token] = matched
            working = regex.replace(working, token)
        }
    }
    val sepRegex = Regex("""(\s*(?:,|&|\bfeat\.?|\bft\.?|\s[x×]\s)\s*)""", RegexOption.IGNORE_CASE)
    val parts = mutableListOf<MetadataToken>()
    var last = 0
    for (m in sepRegex.findAll(working)) {
        if (m.range.first > last) {
            val name = working.substring(last, m.range.first).trim()
            if (name.isNotEmpty()) {
                val restored = placeholders.entries.fold(name) { acc, (k, v) -> acc.replace(k, v) }
                parts += MetadataToken(restored, isLink = true)
            }
        }
        parts += MetadataToken(m.value, isLink = false)
        last = m.range.last + 1
    }
    if (last < working.length) {
        val name = working.substring(last).trim()
        if (name.isNotEmpty()) {
            val restored = placeholders.entries.fold(name) { acc, (k, v) -> acc.replace(k, v) }
            parts += MetadataToken(restored, isLink = true)
        }
    }
    return parts
}

@Composable
fun ClickableMetadataLine(
    artist: String,
    album: String,
    style: TextStyle,
    enabled: Boolean = true,
    onArtistClick: ((String) -> Unit)? = null,
    onAlbumClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val cleanAlbum = album.trim()
    val artistTokens = remember(artist) { splitArtistsPreservingKnown(artist) }
    val linkColor = style.color
    val linkStyles = remember(linkColor) {
        TextLinkStyles(
            style = SpanStyle(
                color = linkColor,
                textDecoration = TextDecoration.None,
            ),
            pressedStyle = SpanStyle(
                color = linkColor.copy(alpha = 0.55f),
                textDecoration = TextDecoration.None,
            ),
        )
    }
    val annotated: AnnotatedString = remember(artistTokens, cleanAlbum, style, enabled, onArtistClick, onAlbumClick, linkStyles) {
        buildAnnotatedString {
            if (artistTokens.isEmpty() && artist.isNotBlank()) {
                append(artist.trim())
            } else {
                for (tok in artistTokens) {
                    if (tok.isLink && enabled && onArtistClick != null) {
                        val name = tok.text
                        withLink(
                            LinkAnnotation.Clickable(
                                tag = "artist",
                                styles = linkStyles,
                                linkInteractionListener = { onArtistClick(name) },
                            ),
                        ) {
                            append(name)
                        }
                    } else {
                        append(tok.text)
                    }
                }
            }
            if (cleanAlbum.isNotEmpty() && !cleanAlbum.equals("Unknown Album", ignoreCase = true)) {
                append(" — ")
                if (enabled && onAlbumClick != null) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "album",
                            styles = linkStyles,
                            linkInteractionListener = { onAlbumClick() },
                        ),
                    ) {
                        append(cleanAlbum)
                    }
                } else {
                    append(cleanAlbum)
                }
            }
        }
    }
    androidx.compose.material3.Text(
        text = annotated,
        style = style,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}
