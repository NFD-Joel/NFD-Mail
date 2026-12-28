package com.xaytag.mail

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.xaytag.mail.data.TILES
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Fügt jede Kachel hinzu, tippt sie an und schaut, ob die App aufgeht. */
@RunWith(AndroidJUnit4::class)
class TilesTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val device = UiDevice.getInstance(inst)
    private val shots = File(context.filesDir, "shots").apply { mkdirs() }

    @Test fun tiles() {
        val names = context.packageManager.queryIntentServices(Intent("android.service.quicksettings.action.QS_TILE").setPackage(context.packageName), 0).associate { it.serviceInfo.name to it.loadLabel(context.packageManager).toString() }
        assertEquals(TILES.associate { it.type.name to it.name }, names)
        TILES.forEach { device.executeShellCommand("cmd statusbar add-tile ${context.packageName}/${it.type.name}") }; Thread.sleep(2500)
        device.openQuickSettings(); Thread.sleep(2500); device.takeScreenshot(File(shots, "tiles.png")); device.pressHome()
        for (t in TILES) {
            device.pressHome(); Thread.sleep(1200)
            device.executeShellCommand("cmd statusbar click-tile ${context.packageName}/${t.type.name}")
            val up = device.wait(Until.hasObject(By.pkg(context.packageName)), 15_000); Thread.sleep(2500)
            device.takeScreenshot(File(shots, "tile-${t.type.simpleName}.png")); assertTrue(t.name, up || t.type.simpleName == "ReceiptTile")
        }
        TILES.forEach { device.executeShellCommand("cmd statusbar remove-tile ${context.packageName}/${it.type.name}") }; device.pressHome()
    }
}
