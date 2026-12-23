package com.xaytag.mail.ui

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.xaytag.mail.R
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.SwipeEffect
import com.xaytag.mail.core.colorIndex

val LocalDark = staticCompositionLocalOf { false }

@Composable
fun appColors(dark: Boolean, black: Boolean): ColorScheme {
    val context = LocalContext.current
    val base = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    if (!dark || !black) return base
    return base.copy(
        background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color(0xFF0A0A0A), surfaceContainer = Color(0xFF101010),
    )
}

/** Hintergrund und Schrift eines Kreises, hell und dunkel. */
private val avatarColors = listOf(
    0xFF9FE1CB to 0xFF085041, 0xFFCECBF6 to 0xFF3C3489, 0xFFF5C4B3 to 0xFF712B13, 0xFFF4C0D1 to 0xFF72243E,
    0xFFB5D4F4 to 0xFF0C447C, 0xFFC0DD97 to 0xFF27500A, 0xFFFAC775 to 0xFF633806, 0xFFD1D1D1 to 0xFF444444,
)

fun avatarColor(address: String, dark: Boolean): Pair<Color, Color> {
    val (light, deep) = avatarColors[colorIndex(address, avatarColors.size)]
    return if (dark) Color(deep) to Color(light) else Color(light) to Color(deep)
}

fun SwipeEffect.color(): Color = when (this) {
    is SwipeEffect.SetRead -> Color(0xFF185FA5)
    is SwipeEffect.Move -> when (to) {
        Box.TRASH -> Color(0xFFA32D2D)
        Box.SPAM -> Color(0xFF854F0B)
        Box.ARCHIVE -> Color(0xFF0F6E56)
        else -> Color(0xFF534AB7)
    }
}

/** null: das Papierkorb-Symbol kommt aus der Symbolbibliothek. */
fun SwipeEffect.icon(): Int? = when (this) {
    is SwipeEffect.SetRead -> if (read) R.drawable.ic_read else R.drawable.ic_unread
    is SwipeEffect.Move -> when (to) {
        Box.TRASH -> null
        Box.ARCHIVE -> R.drawable.ic_archive
        Box.INBOX -> R.drawable.ic_inbox
        else -> R.drawable.ic_folder
    }
}
