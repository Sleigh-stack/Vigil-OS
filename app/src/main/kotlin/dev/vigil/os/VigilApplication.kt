package dev.vigil.os

import android.app.Application
import dev.vigil.os.backend.VigilContainer
import dev.vigil.os.backend.storage.RoomSecurityEventStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Application entry point owning the Vigil service container. */
class VigilApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var container: VigilContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Encrypted-at-rest history: remove any legacy plaintext database
        // from earlier builds before Room opens the SQLCipher file.
        dev.vigil.os.backend.storage.VigilDatabase.deleteLegacyPlaintextDb(this)
        container = VigilContainer(this, appScope)
        // Warm the on-device model once in the background so the first real
        // analysis doesn't pay the load cost; status surfaces in dev mode.
        container.warmUpModel()
        // Automatic upkeep: daily app check (quiet, on-device, no prompts).
        dev.vigil.os.backend.automate.DailyAppCheckWorker.schedule(this)
        // Restore persisted history before the first frame. A fresh install
        // shows the genuine empty state — no simulated security activity.
        // initiateWarmUp guarantees a visible log line even when the restore
        // fails (e.g. unreadable database), so degraded storage is never
        // silently swallowed.
        (container.eventStore as? RoomSecurityEventStore)?.initiateWarmUp(
            appScope,
            container.logger,
        )
    }
}
