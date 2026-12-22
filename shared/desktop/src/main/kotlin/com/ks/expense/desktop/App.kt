package com.ks.expense.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.ks.utility.file.crypto.OsSecretStore
import java.nio.file.Path

/** Where this app keeps its files: the OS's own place for one user's app data. */
fun dataDir(
    name: String,
    os: String = System.getProperty("os.name"),
    home: String = System.getProperty("user.home"),
    appData: String? = System.getenv("APPDATA"),
): Path = when {
    os.startsWith("Mac") -> Path.of(home, "Library", "Application Support", name)
    os.startsWith("Windows") -> Path.of(appData ?: "$home\\AppData\\Roaming", name)
    else -> Path.of(home, ".local", "share", name)
}

/** The window both desktop apps open. It locks when minimised and after [IDLE_LOCK_MILLIS] untouched. */
fun runKhata() {
    val dev = System.getProperty("khata.variant") == "dev"
    val title = if (dev) "Dhan Khata DEV" else "Dhan Khata"
    val dir = dataDir(title)
    val deviceKey = DeviceKey(OsSecretStore.system(if (dev) "com.ks.expense.dev" else "com.ks.expense"), dir.resolve("device.ref"))
    val lock = DesktopLock(dir.resolve("lock.properties"), deviceKey)
    val settings = DesktopSettings(dir.resolve("settings.properties"))
    application {
        val state = rememberWindowState(size = DpSize(720.dp, 760.dp))
        var activity by remember { mutableStateOf(0) }
        var locks by remember { mutableStateOf(0) }
        androidx.compose.runtime.LaunchedEffect(state.isMinimized) { if (state.isMinimized) locks++ }
        Window(onCloseRequest = ::exitApplication, state = state, title = title) {
            Box(
                Modifier
                    .onPreviewKeyEvent { activity++; false }
                    .pointerInput(Unit) {
                        awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); activity++ } }
                    },
            ) {
                DesktopRoot(lock, settings, activity, locks) { key, text ->
                    KhataHomeForKey(dir.resolve("data.db"), key, text)
                }
            }
        }
    }
}
