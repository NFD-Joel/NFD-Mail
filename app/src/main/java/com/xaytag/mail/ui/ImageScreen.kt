package com.xaytag.mail.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.xaytag.mail.R
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xaytag.mail.core.Attachment
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Zeigt die Bilder einer Mail. Wischen blättert, nach unten wischen schließt, zwei Finger oder Doppeltippen vergrößern. */
@Composable
fun ImageScreen(screen: Screen.Images, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    val pager = rememberPagerState(initialPage = screen.start) { screen.images.size }
    val current = screen.images[pager.currentPage]
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) viewModel.saveAttachment(screen.mail, screen.images[pager.currentPage], uri)
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 0) { page ->
            ImagePage(screen.images[page], { viewModel.fetchAttachment(screen.mail, it) }) { viewModel.back() }
        }
        Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).systemBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { viewModel.back() }) {
                    Icon(painterResource(R.drawable.back), contentDescription = "Back", tint = Color.White)
                }
                Text(current.name, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { saveAs.launch(current.name) }) { Text("Save", color = Color.White) }
                TextButton(onClick = { viewModel.openExternally(screen.mail, current) }) { Text("Open with", color = Color.White) }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).systemBarsPadding())
    }
}

private sealed interface Picture {
    data object Loading : Picture
    data class Ready(val bitmap: Bitmap) : Picture
    data class Failed(val reason: String) : Picture
}

@Composable
private fun ImagePage(attachment: Attachment, load: suspend (Attachment) -> File, close: () -> Unit) {
    val picture by produceState<Picture>(Picture.Loading, attachment) {
        value = try {
            val file = load(attachment)
            Picture.Ready(withContext(Dispatchers.IO) { decode(file) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Picture.Failed("This image cannot be shown here. Try \"Open with\".")
        }
    }
    ZoomBox(close) {
        when (val p = picture) {
            Picture.Loading -> CircularProgressIndicator(color = Color.White)
            is Picture.Failed -> Text(p.reason, Modifier.padding(32.dp), color = Color.White)
            is Picture.Ready -> Image(
                p.bitmap.asImageBitmap(), attachment.name,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

/** Verkleinert große Fotos schon beim Dekodieren. Das geht schneller und spart Speicher. */
private fun decode(file: File): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
    val largest = maxOf(info.size.width, info.size.height)
    if (largest > 3000) {
        val factor = 3000f / largest
        decoder.setTargetSize(
            (info.size.width * factor).toInt().coerceAtLeast(1), (info.size.height * factor).toInt().coerceAtLeast(1),
        )
    }
}
