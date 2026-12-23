// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.reminders

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.MainActivity
import io.github.sharveshar.mnyboxd.appContainer
import io.github.sharveshar.mnyboxd.data.backup.AutoBackup
import io.github.sharveshar.mnyboxd.data.db.DatabaseState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The automatic backup while MNYBOXD is closed. The morning alarm starts it as a job, since a
 * large backup can take longer than an alarm is given. Only Android can start this service.
 */
class AutoBackupJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val container = appContainer
        work = container.appScope.launch {
            try {
                withTimeoutOrNull(30_000) { container.databaseManager.state.first { it is DatabaseState.Ready || it is DatabaseState.Failed } }
                run(applicationContext, container, notify = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Tried again tomorrow morning, or when MNYBOXD is next opened.
            }
            jobFinished(params, false)
        }
        return true
    }

    /** Android needs it to stop: try again later. */
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    companion object {
        private const val ID = 7_402
        private const val TAG = "auto_backup"

        fun start(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            runCatching { jobs.schedule(JobInfo.Builder(ID, ComponentName(context, AutoBackupJob::class.java)).setMinimumLatency(0).setOverrideDeadline(60 * 60_000L).build()) }
        }

        /** Backs up if it's due. [notify] tells the user when it stops working (once, not every day). */
        suspend fun run(context: Context, container: AppContainer, notify: Boolean) {
            if (container.databaseManager.state.value !is DatabaseState.Ready) return
            val before = container.preferences.preferences.first().autoBackup.problem
            val outcome = container.autoBackup.run(container.repositories.backup)
            if (outcome == AutoBackup.Outcome.SAVED) DailyWork.cancel(context, TAG)
            if (notify && outcome == AutoBackup.Outcome.FAILED && before == null) {
                container.preferences.preferences.first().autoBackup.problem?.let { DailyWork.postBackupProblem(context, TAG, it, MainActivity.ACTION_OPEN_HOME) }
            }
        }
    }
}
