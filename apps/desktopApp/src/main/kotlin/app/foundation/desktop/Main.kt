package app.foundation.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.foundation.app.App
import app.foundation.driver.appFolder
import app.foundation.driver.startDesktopDriver
import java.awt.Dimension
import java.io.File

fun main() {
    val name = System.getProperty("app.name")
    val folder = System.getProperty("app.folder")?.let(::File) ?: appFolder(name)
    // Stays connected behind other windows, unlike on a phone.
    val running = startDesktopDriver(System.getProperty("app.serverUrl"), folder).apply { setActive(true) }
    application {
        val close = {
            running.close()
            exitApplication()
        }
        Window(close, rememberWindowState(size = DpSize(1080.dp, 760.dp)), title = name) {
            window.minimumSize = Dimension(360, 480)
            App(running.driver)
        }
    }
}
