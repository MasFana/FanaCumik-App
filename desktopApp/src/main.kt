package com.masfana.fanacumik

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.masfana.fanacumik.platform.DesktopApp
import com.masfana.fanacumik.resources.Res
import com.masfana.fanacumik.resources.fana_mascot
import java.awt.Taskbar
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource

/**
 * Two instances share one history database and overwrite each other's checkpoints,
 * so the second one refuses to start. The lock lives as long as the process does.
 */
private object SingleInstance {
    private var lock: FileLock? = null
    private var ownedByThisJvm = false

    fun acquire(): Boolean {
        // A hot reload restart runs main again in the same JVM, which already owns the lock.
        if (ownedByThisJvm) return true
        val dir = File(System.getProperty("user.home"), ".fana-cumik")
        dir.mkdirs()
        val channel = FileChannel.open(
            File(dir, "app.lock").toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        )
        lock = runCatching { channel.tryLock() }.getOrNull() ?: return false
        ownedByThisJvm = true
        return true
    }
}

fun main() {
    if (!SingleInstance.acquire()) {
        System.err.println("Fana Cumik is already running.")
        return
    }
    application {
        val windowState = rememberWindowState()
        var closeRequest by remember { mutableIntStateOf(0) }
        val windowIcon = painterResource(Res.drawable.fana_mascot)
        LaunchedEffect(Unit) {
            if (Taskbar.isTaskbarSupported()) {
                val taskbar = Taskbar.getTaskbar()
                if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                    val icon = withContext(Dispatchers.IO) {
                        Thread.currentThread().contextClassLoader
                            ?.getResourceAsStream("icon.png")
                            ?.use { stream -> runCatching { ImageIO.read(stream) }.getOrNull() }
                    }
                    if (icon != null) {
                        runCatching { taskbar.iconImage = icon }
                    }
                }
            }
        }
        Window(
            onCloseRequest = { closeRequest += 1 },
            state = windowState,
            title = "Fana Cumik",
            icon = windowIcon,
        ) {
            DesktopApp(
                windowState = windowState,
                closeRequest = closeRequest,
                onReadyToClose = ::exitApplication,
            )
        }
    }
}
