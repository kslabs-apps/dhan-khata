package com.ks.expense

import android.content.Intent
import android.os.Build
import android.os.Bundle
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
import com.ks.expense.recurring.SharedSubscriptions
import com.ks.expense.recurring.SubscriptionCsv
import com.ks.expense.reminders.Reminders
import com.ks.expense.ui.KsTheme
import com.ks.expense.ui.MainScreen
import com.ks.expense.ui.OpeningScreen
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

    /** Both can change while the app is in the background. */
    private var today by mutableStateOf(LocalDate.now())
    private var notificationsAllowed by mutableStateOf(true)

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
        MainScreen(
            store,
            app.lock,
            today = today,
            notificationsAllowed = notificationsAllowed,
            openAdd = pendingAdd,
            onAddOpened = { pendingAdd = false },
            recurringAdded = recurringAdded,
            onRecurringShown = { recurringAdded = 0 },
        )
        pendingImport?.let { result ->
            SharedSubscriptions(
                result = result,
                rules = store.dao.recurringRules(),
                categories = store.dao.categories(),
                onImport = { rows, categoryId ->
                    store.write {
                        store.importSubscriptions(rows, categoryId, LocalDate.now())
                        // Part of the write: when the app locks meanwhile, the list must not come back.
                        pendingImport = null
                        lifecycleScope.launch { applyDue() }
                    }
                },
                onDismiss = { pendingImport = null },
            )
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
        today = LocalDate.now()
        notificationsAllowed = Reminders.allowed(this)
        lifecycleScope.launch { applyDue() }
    }

    /** Adds the recurring expenses that are due, when the app opens or comes back. No background work. */
    private suspend fun applyDue() {
        val store = app.openStore() ?: return
        var added = 0
        // When the phone's storage is full nothing is added, and the next time the app opens it tries again.
        store.write { added = store.ledger.applyDueRules() }
        if (added > 0) recurringAdded += added
        store.runDailyAutoBackupIfDue(today)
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

    companion object {
        const val ACTION_ADD_EXPENSE = "com.ks.expense.action.ADD_EXPENSE"
    }
}
