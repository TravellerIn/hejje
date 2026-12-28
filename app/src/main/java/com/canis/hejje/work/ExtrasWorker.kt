package com.canis.hejje.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.canis.hejje.AppContainer
import com.canis.hejje.HejjeApp
import com.canis.hejje.data.ExtrasMaker
import com.canis.hejje.data.db.ExtraDue
import com.canis.hejje.domain.Extras
import com.canis.hejje.domain.Saved
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Works out or fetches what is kept with each trip (see [Extras]), the newest trip first. What was done stays done:
 * it may be cut off anywhere and goes on with the next one. Older trips only on Wi-Fi, and never during a drive.
 */
class ExtrasWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as HejjeApp).container
        val maker = ExtrasMaker(c)
        val which = Which.entries[inputData.getInt(WHICH, 0)]
        val trip = inputData.getLong(TRIP, 0)
        val out = run(c.extras, which, trip, maker.kinds(), { c.busy() }) { d -> maker.make(d.tripId, d.kind, d.startTime, d.endTime) }
        // What came in belongs in the backup too.
        if (out.saved > 0) runCatching { c.github.schedule() }
        return if (out.all) Result.success() else Result.retry()
    }

    /** [HERE]: what needs no internet. [NEW]: the last days' trips, on any network. [OLD]: all of them, on Wi-Fi. [ONE]: a trip that is being looked at. */
    enum class Which { HERE, NEW, OLD, ONE }
    /** [all]: nothing is left to try again. */
    class Outcome(val saved: Int, val all: Boolean)

    companion object {
        private const val WHICH = "which"
        private const val TRIP = "trip"
        private const val DAY_MS = 24L * 3600 * 1000
        /** Trips younger than this do not wait for Wi-Fi. */
        const val NEW_MS = 2 * DAY_MS
        /** So many failures in a row, and the service or the network is taken to be down. */
        private const val DOWN = 4
        /** One at a time, whoever asks: held for one kind of one trip, so that a trip being looked at does not wait for all of them. */
        private val lock = Mutex()

        private fun AppContainer.busy() = controller.isRecording || controller.finishing.value

        internal suspend fun run(
            store: com.canis.hejje.data.ExtrasStore, which: Which, trip: Long, kinds: List<String>, busy: () -> Boolean,
            now: () -> Long = System::currentTimeMillis, make: suspend (ExtraDue) -> Saved?,
        ): Outcome {
            if (Extras.WILD in kinds && Extras.GROUND in kinds) store.redoWild(ExtrasMaker.ANIMALS_ONLY)
            val due = store.due(if (which == Which.HERE) listOf(Extras.LAND) else kinds, if (which == Which.NEW) now() - NEW_MS else 0, now()).filter { which != Which.ONE || it.tripId == trip }
            var failed = 0
            var row = 0
            var kept = 0
            suspend fun keep(d: ExtraDue, s: Saved) { if (store.put(d.tripId, d.startTime, d.endTime, s)) kept++ }
            for (d in due) {
                if (busy()) return Outcome(kept, false)
                try { lock.withLock {
                    if (!store.isDue(d, now())) return@withLock // done meanwhile, or cut or deleted
                    val saved = quietly(busy) { make(d) } ?: return Outcome(kept, false)
                    keep(d, saved.value ?: return@withLock) // it waits for the roads, whose worker calls again
                    row = 0
                } } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    // The others are tried all the same: one square that fails must not keep them waiting.
                    failed++
                    if (++row == DOWN) return Outcome(kept, false)
                } catch (_: Exception) {
                    // Nothing can be made of this one; what it had stays.
                    keep(d, Saved(d.kind, Extras.UNREADABLE, "", now(), Extras.VERSION, d.startTime, d.endTime))
                }
            }
            return Outcome(kept, failed == 0)
        }

        private class Made(val value: Saved?)

        /** Does [work], and drops it the moment a drive begins (null). */
        private suspend fun quietly(busy: () -> Boolean, work: suspend () -> Saved?): Made? = coroutineScope {
            val job = async { runCatching { work() } }
            while (true) {
                withTimeoutOrNull(1_000) { job.join() }
                if (job.isCompleted) break
                if (busy()) { job.cancel(); return@coroutineScope null }
            }
            Made(job.await().getOrThrow())
        }

        private fun ask(context: Context, name: String, which: Which, net: NetworkType, trip: Long = 0, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE, delaySec: Long = 5) {
            // Never throws: this must not disturb saving a trip, or looking at one.
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    name, policy,
                    OneTimeWorkRequestBuilder<ExtrasWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(net).build())
                        .setInputData(workDataOf(WHICH to which.ordinal, TRIP to trip)).setInitialDelay(delaySec, TimeUnit.SECONDS)
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES).build(),
                )
            }
        }

        /** Everything that waits; asked for whenever the app starts, a trip is saved or edited, or others come in. */
        fun enqueue(context: Context) {
            ask(context, "extras-here", Which.HERE, NetworkType.NOT_REQUIRED)
            ask(context, "extras-new", Which.NEW, NetworkType.CONNECTED)
            ask(context, "extras-old", Which.OLD, NetworkType.UNMETERED, delaySec = 30)
        }

        /** The trip that is being looked at does not wait for its turn. */
        fun now(context: Context, trip: Long) = ask(context, "extras-one", Which.ONE, NetworkType.CONNECTED, trip, delaySec = 0)
    }
}
