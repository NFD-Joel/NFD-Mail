package com.xaytag.mail.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon as Picture
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.xaytag.mail.data.TILES
import com.xaytag.mail.data.TileInfo

/** Fügt die Kacheln per Tipp hinzu, Android fragt noch einmal nach. */
@Composable
fun TileList(tell: (String) -> Unit) {
    val context = LocalContext.current
    fun add(t: TileInfo) {
        // Vor Android 13 gibt es die Abfrage nicht
        if (Build.VERSION.SDK_INT < 33) return tell("Swipe down twice, tap the pencil and drag “${t.name}” up")
        context.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(context, t.type), t.name, Picture.createWithResource(context, t.icon), context.mainExecutor) { r ->
            when (r) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> tell("${t.name} added to the quick settings")
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> tell("${t.name} is already in the quick settings")
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> {}
                else -> tell("Android could not add the tile")
            }
        }
    }
    Column { TILES.forEach { t -> ListItem({ Text(t.name) }, Modifier.clickable { add(t) }, supportingContent = { Text(t.text) }, leadingContent = { Icon(painterResource(t.icon), null) }) } }
}
