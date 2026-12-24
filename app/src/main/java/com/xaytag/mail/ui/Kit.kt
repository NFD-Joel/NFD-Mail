package com.xaytag.mail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/*
 * Bausteine des gemeinsamen Aussehens: weiße Karten auf Grau, graue Quadrate mit Linien-Symbol,
 * Filter als kleine Felder und unten eine Leiste, auf der alles Wichtige direkt zu sehen ist.
 */

@Composable
fun Square(icon: Int, modifier: Modifier = Modifier, on: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(if (on) colors.primaryContainer else colors.surfaceContainerHighest), Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (on) colors.onPrimaryContainer else colors.onSurface)
    }
}

/** Karte mit Bild oder Symbol links und zwei Zeilen Text. */
@Composable
fun Line(title: String, text: String?, modifier: Modifier = Modifier, end: (@Composable () -> Unit)? = null, start: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(14.dp, 11.dp), verticalAlignment = Alignment.CenterVertically) {
        start()
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!text.isNullOrEmpty()) Text(text, Modifier.padding(top = 1.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        end?.invoke()
    }
}

/** Fläche einer Karte. Danach kommt das Anklicken, dann der Inhalt. */
@Composable
fun Modifier.card(selected: Boolean = false): Modifier =
    clip(RoundedCornerShape(18.dp)).background(if (selected) markColor() else MaterialTheme.colorScheme.surfaceContainerLow)

@Composable
fun markColor() = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f).compositeOver(MaterialTheme.colorScheme.surfaceContainerLow)

@Composable
fun Choice(text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) colors.inverseSurface else colors.surfaceContainerLow).clickable(enabled, onClick = onClick)
            .semantics { selected = on }.padding(16.dp, 10.dp),
        color = if (on) colors.inverseOnSurface else colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, maxLines = 1,
    )
}

/** Leiste unten mit Symbol und Wort, damit nichts Wichtiges in einem Menü steckt. */
@Composable
fun Actions(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainerLow, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth().background(color).navigationBarsPadding().padding(4.dp, 6.dp), Arrangement.SpaceEvenly, content = content)

@Composable
fun RowScope.Action(icon: Int, name: String, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = (if (on) colors.primary else colors.onSurface).copy(alpha = if (enabled) 1f else 0.38f)
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(enabled, onClick = onClick).padding(vertical = 9.dp).semantics { selected = on },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(icon), null, tint = tint)
        Text(name, Modifier.padding(top = 3.dp), color = tint, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** Haken auf einem ausgewählten Eintrag. */
@Composable
fun Mark(modifier: Modifier = Modifier) = Box(modifier.size(24.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp)), Alignment.Center) {
    Icon(painterResource(com.xaytag.mail.R.drawable.check), "Selected", Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
}

@Composable
fun Bar(part: Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(8.dp)) {
        val y = size.height / 2
        fun line(color: Color, to: Float) = drawLine(color, androidx.compose.ui.geometry.Offset(y, y), androidx.compose.ui.geometry.Offset(y + (size.width - 2 * y) * to, y), size.height, androidx.compose.ui.graphics.StrokeCap.Round)
        line(colors.outlineVariant, 1f)
        if (part > 0f) line(colors.primary, part.coerceIn(0f, 1f))
    }
}
