package com.xaytag.mail.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Farben wie in values/icon_colors.xml. */
class IconColor(val name: String, val soft: Boolean, value: Long) {
    val color = Color(value)
    val label = if (soft) "Soft ${name.lowercase()}" else name
}

val ICON_COLORS = listOf(
    IconColor("Blue", false, 0xFF3D679F), IconColor("Teal", false, 0xFF33807C), IconColor("Green", false, 0xFF517D44), IconColor("Yellow", false, 0xFFAC8016),
    IconColor("Orange", false, 0xFFBD6A2D), IconColor("Red", false, 0xFFB4544E), IconColor("Violet", false, 0xFF6F59A3), IconColor("Graphite", false, 0xFF3A3B3F),
    IconColor("Blue", true, 0xFFD5E1F0), IconColor("Teal", true, 0xFFCFE7E4), IconColor("Green", true, 0xFFDAE9D1), IconColor("Yellow", true, 0xFFF7E9B5),
    IconColor("Orange", true, 0xFFF8DDC4), IconColor("Red", true, 0xFFF4D7D4), IconColor("Violet", true, 0xFFE3DCF1), IconColor("Grey", true, 0xFFE0E0E3),
)

/**
 * Android kennt kein Umfärben von App-Icons. Deshalb gibt es im Manifest je Farbe einen Eintrag, und nur einer ist an.
 * [first] ist der Eintrag für Blau, mit dem alten Namen, damit vorhandene Icons nach dem Update bleiben.
 */
class AppIcon(private val context: Context, private val first: String, private val prefix: String) {
    private val pm = context.packageManager
    private val prefs = context.getSharedPreferences("icon", Context.MODE_PRIVATE)
    private fun component(c: IconColor) = ComponentName(context, if (c === ICON_COLORS[0]) first else prefix + (if (c.soft) "Soft" else "") + c.name)

    private fun isOn(c: IconColor) = when (pm.getComponentEnabledSetting(component(c))) {
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> c === ICON_COLORS[0]
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        else -> false
    }

    /** null: dieses Icon ist ausgeblendet. */
    val current: IconColor? get() = ICON_COLORS.firstOrNull(::isOn)

    fun choose(color: IconColor?) {
        current?.let { prefs.edit().putInt(prefix, ICON_COLORS.indexOf(it)).apply() }
        // Erst das neue an, dann das alte aus. So ist die App nie ganz ohne Icon.
        if (color != null && !isOn(color)) set(color, true)
        ICON_COLORS.filter { it !== color && isOn(it) }.forEach { set(it, false) }
    }

    /** Wieder einblenden, in der Farbe von vorher. */
    fun show() = choose(ICON_COLORS.getOrElse(prefs.getInt(prefix, 0)) { ICON_COLORS[0] })

    private fun set(c: IconColor, on: Boolean) = pm.setComponentEnabledSetting(
        component(c), if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP,
    )
}

/** Ein Feld mit dem Icon in seiner Farbe. */
@Composable
private fun Preview(icon: Int, c: IconColor, size: Int) = Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.31f).dp)).background(c.color), Alignment.Center) {
    Icon(painterResource(icon), null, Modifier.requiredSize((size * 1.5f).dp), tint = if (c.soft) Color(0xFF2A2B2F) else Color.White)
}

/** Zeile in den Einstellungen. Antippen öffnet die Auswahl: oben kräftig, unten zart. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IconPicker(title: String, icon: Int, app: AppIcon, now: IconColor?, onPick: (IconColor) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    ListItem(
        { Text(title) }, Modifier.clickable { open = true }, supportingContent = { Text(now?.label ?: "Hidden") },
        trailingContent = { now?.let { Preview(icon, it, 44) } },
    )
    if (open) ModalBottomSheet(
        { open = false }, sheetState = rememberModalBottomSheetState(true), containerColor = colors.background, dragHandle = null, shape = RoundedCornerShape(28.dp, 28.dp, 0.dp, 0.dp),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 22.dp, 16.dp, 14.dp).navigationBarsPadding()) {
            Text(title, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleLarge)
            ICON_COLORS.chunked(8).forEach { group ->
                Column(Modifier.padding(top = 14.dp).background(colors.surfaceContainerLow, RoundedCornerShape(18.dp)).padding(8.dp)) {
                    group.chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { c ->
                                val on = c === now
                                Box(
                                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable { app.choose(c); onPick(c) }.semantics { contentDescription = c.label; selected = on }.padding(vertical = 6.dp),
                                    Alignment.Center,
                                ) {
                                    Box(Modifier.size(64.dp).then(if (on) Modifier.border(2.5.dp, colors.onSurface, RoundedCornerShape(21.dp)) else Modifier), Alignment.Center) { Preview(icon, c, 54) }
                                }
                            }
                        }
                    }
                }
            }
            Text("Your home screen may need a moment to update. If the icon disappears there, add it again from the app list.", Modifier.padding(4.dp, 14.dp, 4.dp, 0.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun rememberAppIcon(first: String, prefix: String): AppIcon {
    val context = LocalContext.current
    return remember { AppIcon(context.applicationContext, first, prefix) }
}
