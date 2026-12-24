package com.xaytag.mail.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.xaytag.mail.LocalAccents
import com.xaytag.mail.R
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.SwipeEffect
import com.xaytag.mail.core.colorIndex

val LocalDark = staticCompositionLocalOf { false }

/** Farbige Quadrate bei Absendern. Aus: alles bleibt grau. */
val LocalColored = staticCompositionLocalOf { true }

private val names = listOf("teal", "orange", "violet", "green", "yellow", "red", null)

/** Fläche für das Quadrat eines Absenders. */
@Composable
fun avatarColor(address: String): Color =
    names[colorIndex(address, names.size)]?.takeIf { LocalColored.current }?.let(LocalAccents.current::fill) ?: MaterialTheme.colorScheme.surfaceContainerHighest

/** Kräftigere Fassung, um Konten zu unterscheiden. */
@Composable
fun accountColor(id: String): Color =
    names[colorIndex(id, names.size - 1)]?.takeIf { LocalColored.current }?.let(LocalAccents.current::line) ?: MaterialTheme.colorScheme.outline

fun SwipeEffect.color(): Color = when (this) {
    is SwipeEffect.SetRead -> Color(0xFF3D679F)
    is SwipeEffect.Move -> when (to) {
        Box.TRASH -> Color(0xFFB8443A)
        Box.SPAM -> Color(0xFFA85A22)
        Box.ARCHIVE -> Color(0xFF487A3A)
        else -> Color(0xFF5C5E63)
    }
}

fun SwipeEffect.icon(): Int = when (this) {
    is SwipeEffect.SetRead -> if (read) R.drawable.ic_read else R.drawable.ic_unread
    is SwipeEffect.Move -> when (to) {
        Box.TRASH -> R.drawable.trash
        Box.ARCHIVE -> R.drawable.ic_archive
        Box.INBOX -> R.drawable.ic_inbox
        else -> R.drawable.ic_folder
    }
}
