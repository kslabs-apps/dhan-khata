package com.ks.expense.reminders

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log
import com.ks.expense.ExpenseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.LocalDate

/** One look a day at what is due ([Reminders.look]); plans the next one before it ends. */
class ReminderJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as ExpenseApp
        scope.launch {
            try {
                Reminders.look(app, LocalDate.now())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The kind of failure only: a message could name what is in the database.
                Log.e("KsExpense", "The reminder look failed: ${e.javaClass.simpleName}")
            }
            jobFinished(params, false)
            app.planReminders(again = true)
        }
        return true
    }

    /** Stopped by Android: it starts the job again. */
    override fun onStopJob(params: JobParameters): Boolean = true

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
