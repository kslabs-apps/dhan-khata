package com.ks.expense

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.ks.expense.data.ExpenseStore
import com.ks.expense.lock.LockScreen
import com.ks.expense.recurring.ImportDialog
import com.ks.expense.recurring.SubscriptionCsv
import com.ks.expense.settings.SettingsScreen
import com.ks.expense.ui.KsTheme
import com.ks.expense.ui.MonthScreen
import com.ks.expense.ui.OpeningScreen
import com.ks.expense.ui.SearchScreen
import com.ks.utility.applock.SecureWindow

/** AppCompat activity: it applies the per-app language on Android 8 to 12. */
class MainActivity : AppCompatActivity() {
    /** Set by the launcher shortcut "Add expense"; cleared once the month screen has opened the sheet. */
    private var pendingAdd by mutableStateOf(false)

    /** How many recurring expenses were just added; the month screen says so once. */
    private var recurringAdded by mutableIntStateOf(0)

    /** Subscriptions shared from ks-tv-launcher, waiting for the user to pick which to add. */
    private var pendingImport by mutableStateOf<SubscriptionCsv.Result?>(null)

    /**
     * Android 8 to 12: cover the content while the app is paused, so the Recents thumbnail shows no
     * amounts (Android 13+ uses setRecentsScreenshotEnabled). Not in split screen, where the app stays
     * visible while paused. Recents opened straight from the app shows the live screen on every
     * version; only FLAG_SECURE would hide that, and it would also block the user's screenshots.
     */
    private var covered by mutableStateOf(false)

    private val app get() = application as ExpenseApp

    /** Null until the database is open. */
    private var store by mutableStateOf<ExpenseStore?>(null)
    private var openFailed by mutableStateOf(false)

    private fun openStore() {
        openFailed = false
        lifecycleScope.launch {
            store = app.openStore()
            openFailed = store == null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        if (app.lock.kind.value != null) SecureWindow.protect(window)
        if (savedInstanceState == null) handle(intent)
        publishShortcut()
        store = app.openedStore
        if (store == null) openStore()
        setContent {
            KsTheme {
                val lock = app.lock
                val kind by lock.kind.collectAsState()
                val locked by lock.locked.collectAsState()
                // While it is locked the app's own screens are not there at all; they come back as they were.
                val screens = rememberSaveableStateHolder()
                val ask = kind.takeIf { locked }
                if (ask != null) LockScreen(lock, ask) else screens.SaveableStateProvider("app") { AppContent() }
                if (covered) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            }
        }
    }

    @Composable
    private fun AppContent() {
        val store = store
        if (store == null) {
            OpeningScreen(failed = openFailed, onRetry = ::openStore)
            return
        }
        var screen by rememberSaveable { mutableStateOf(Screen.MONTH) }
        if (pendingAdd) screen = Screen.MONTH
        when (screen) {
            Screen.SETTINGS -> {
                BackHandler { screen = Screen.MONTH }
                SettingsScreen(store, app.lock, onBack = { screen = Screen.MONTH })
            }
            Screen.SEARCH -> {
                BackHandler { screen = Screen.MONTH }
                SearchScreen(store, onBack = { screen = Screen.MONTH })
            }
            Screen.MONTH -> MonthScreen(
                store,
                openAdd = pendingAdd,
                onAddOpened = { pendingAdd = false },
                onSearch = { screen = Screen.SEARCH },
                recurringAdded = recurringAdded,
                onRecurringShown = { recurringAdded = 0 },
                onSettings = { screen = Screen.SETTINGS },
            )
        }
        pendingImport?.let { result ->
            val categories by remember { store.dao.categories() }.collectAsState(initial = emptyList())
            val rules by remember { store.dao.recurringRules() }.collectAsState(initial = emptyList())
            if (categories.isNotEmpty()) {
                ImportDialog(
                    result = result,
                    existing = rules,
                    categories = categories,
                    onImport = { rows, categoryId ->
                        pendingImport = null
                        lifecycleScope.launch {
                            val zone = ZoneId.systemDefault()
                            store.importSubscriptions(rows, categoryId, LocalDate.now(zone))
                            applyDue()
                        }
                    },
                    onDismiss = { pendingImport = null },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.lock.onReturned()
    }

    override fun onStop() {
        super.onStop()
        // Turning the phone also stops the activity; that is not leaving the app.
        if (!isChangingConfigurations) app.lock.onLeft()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onPause() {
        super.onPause()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) covered = !isInMultiWindowMode
    }

    override fun onResume() {
        super.onResume()
        covered = false
        lifecycleScope.launch { applyDue() }
    }

    /** Adds the recurring expenses that are due, when the app opens or comes back. No background work. */
    private suspend fun applyDue() {
        val added = app.openStore()?.ledger?.applyDueRules() ?: 0
        if (added > 0) recurringAdded += added
    }

    private fun handle(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            val stream = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java)
            lifecycleScope.launch {
                val csv = text ?: stream?.let { app.openStore()?.readSharedText(it) }
                pendingImport = csv?.let { SubscriptionCsv.read(it) } ?: SubscriptionCsv.Result(emptyList(), 0)
            }
            return
        }
        if (intent?.action == ACTION_ADD_EXPENSE) {
            pendingAdd = true
            ShortcutManagerCompat.reportShortcutUsed(this, "add_expense")
        }
    }

    /** The launcher's long-press "Add expense", in the current language. */
    private fun publishShortcut() {
        val shortcut = ShortcutInfoCompat.Builder(this, "add_expense")
            .setShortLabel(getString(R.string.expense_add))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_shortcut_add))
            .setIntent(Intent(this, MainActivity::class.java).setAction(ACTION_ADD_EXPENSE))
            .build()
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(this, listOf(shortcut)) }
    }

    private enum class Screen { MONTH, SEARCH, SETTINGS }

    companion object {
        const val ACTION_ADD_EXPENSE = "com.ks.expense.action.ADD_EXPENSE"
    }
}
