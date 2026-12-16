package com.ks.expense

import android.app.Application
import android.os.StrictMode
import android.util.Log
import com.ks.expense.data.ExpenseDatabase
import com.ks.expense.data.ExpenseStore
import com.ks.expense.lock.AppLock
import com.ks.expense.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

class ExpenseApp : Application() {
    /** The optional lock in front of the screens. */
    val lock: AppLock by lazy { AppLock(this) }

    /** The app's data once it is open, for a screen that must not wait. */
    @Volatile
    var openedStore: ExpenseStore? = null
        private set

    /**
     * The app's data, opened on first use: not on the main thread. Throws when the database cannot be
     * opened; asking again tries again.
     */
    val store: ExpenseStore by lazy {
        ExpenseStore(this, ExpenseDatabase.open(this), AppSettings(this)).also { openedStore = it }
    }

    /** [store], or null when it cannot be opened now. */
    suspend fun openStore(): ExpenseStore? = openedStore ?: withContext(Dispatchers.IO) { tryToOpen() }

    private fun tryToOpen(): ExpenseStore? = try {
        store
    } catch (e: Exception) {
        // The kind of failure only: a message could name what is in the database.
        Log.e("KsExpense", "The database was not opened: ${generateSequence<Throwable>(e) { it.cause }.joinToString { it.javaClass.simpleName }}")
        null
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            // Debug builds only: report disk or network work on the main thread and leaked files.
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().detectLeakedSqlLiteObjects().penaltyLog().build())
        }
        // Open the database while the first frame is drawn, so the month's data is ready sooner.
        thread(name = "open-database") { tryToOpen() }
    }
}
