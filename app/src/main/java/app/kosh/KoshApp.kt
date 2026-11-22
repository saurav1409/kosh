package app.kosh

import android.app.Application
import app.kosh.data.KoshDb
import app.kosh.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class KoshApp : Application() {
    val repo: Repo by lazy { Repo(KoshDb.open(this), java.io.File(filesDir, "proofs")) }

    /** Outlives any screen; used by the SMS receiver and notification listener. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            repo.seed()
            repo.postRecurring()
            // Alerts that arrived before the parser learned something new get another look.
            runCatching { repo.refreshMissed(); repo.refreshPending() }
            runCatching { repo.sweepPhotos() }
        }
        ReminderWorker.schedule(this)
    }

    /** Called after a bank alert has been handled in the background: a budget may just have been crossed, and the widget is now out of date. */
    suspend fun afterCapture() {
        runCatching {
            Notifier.run(this, repo, budgetsOnly = true)
            KoshWidget.refresh(this)
        }
    }
}
