package com.xaytag.mail.ui

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp

/** Fragt nach Fingerabdruck oder Gerätesperre und ruft danach auf, was erlaubt werden soll. */
val LocalConfirmOwner = staticCompositionLocalOf<(String, () -> Unit) -> Unit> { { _, _ -> } }

fun isPhoneSecure(activity: Activity): Boolean = activity.getSystemService(KeyguardManager::class.java).isDeviceSecure

/** Nutzt die Abfrage des Systems. Die App bekommt nur Ja oder Nein, nie einen Fingerabdruck oder Code. */
fun confirmOwner(activity: Activity, title: String, onDone: (Boolean) -> Unit) {
    val builder = BiometricPrompt.Builder(activity).setTitle(title)
    if (Build.VERSION.SDK_INT >= 30) {
        builder.setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
    } else {
        @Suppress("DEPRECATION")
        builder.setDeviceCredentialAllowed(true)
    }
    builder.build().authenticate(
        CancellationSignal(), activity.mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onDone(true)
            override fun onAuthenticationError(code: Int, message: CharSequence) = onDone(false)
        },
    )
}

/** Liegt deckend über allem und fängt jede Berührung ab. Darunter bleibt eine angefangene Mail erhalten. */
@Composable
fun LockScreen(onUnlock: () -> Unit) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focus.clearFocus(force = true)
        keyboard?.hide()
    }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).pointerInput(Unit) { detectTapGestures {} },
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.Lock, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Text("NFD Mail is locked", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        Button(onClick = onUnlock) { Text("Unlock") }
    }
}
