package com.example.eta.alarm

import com.example.eta.domain.sound.SoundEvent
import android.content.Context
import com.example.eta.data.repository.PlanningPhaseService
import com.example.eta.domain.planning.PlanningPhase
import com.example.eta.domain.planning.deferredFrom
import com.example.eta.domain.planning.shouldRing
import com.example.eta.domain.planning.snoozedFrom
import kotlin.time.Clock

/**
 * Everything the alarm does once it goes off.
 *
 * Rescheduling happens on *every* path, including the ones where nothing rings.
 * An alarm that decides not to sound and then forgets to set the next one has
 * quietly switched the whole mechanism off — the failure would be invisible until
 * someone noticed the app had stopped asking.
 */
class PlanningAlarmCoordinator(
    private val context: Context,
    private val phaseService: PlanningPhaseService,
    private val isAppInForeground: () -> Boolean,
    private val clock: Clock = Clock.System,
    /**
     * False in the tutorial's sandbox: its tasks are examples, and an alarm for
     * one would ring on the user's real phone — in place of their own.
     */
    private val enabled: Boolean = true,
) {

    private val scheduler = PlanningAlarmScheduler(context)

    /** After the setup, after a boot, and after a phase is finished. */
    suspend fun rescheduleAll() {
        if (!enabled) return
        PlanningPhase.entries.forEach { phase ->
            PlanningNotifications.dismiss(context, phase)
            val due = phaseService.nextDue(phase)
            if (due == null) scheduler.cancel(phase) else scheduler.schedule(phase, due)
        }
    }

    /**
     * The alarm went off. Rings unless the user is already in the app or the phase
     * is done, and books the next attempt either way.
     */
    suspend fun onRing(phase: PlanningPhase) {
        // A phase that can no longer be done counts as done: past midnight the
        // evening asked about is gone, and the next one has its own hour.
        val completed = phaseService.isCompleted(phase) || !phaseService.isOpenNow(phase)

        if (shouldRing(isAppInForeground(), completed)) {
            PlanningNotifications.show(context, phase)
            // On every ring, the five-minute retries included: a silent nag is
            // not one. Played here rather than by the channel — see EtaSound.
            EtaSound.play(context, SoundEvent.PLANNING)
            // Keep asking every five minutes, as the concept insists.
            scheduler.schedule(phase, phaseService.retryAt())
            return
        }

        PlanningNotifications.dismiss(context, phase)
        val due = phaseService.nextDue(phase)
        // Done for today: forward to the phase's next regular hour. Merely in the
        // app: ask again shortly, since being in the app is not doing the phase.
        val next = if (completed) due else phaseService.retryAt()
        if (next == null) scheduler.cancel(phase) else scheduler.schedule(phase, next)
    }

    /** Asked again in [minutes] — five when none were chosen. */
    fun snooze(phase: PlanningPhase, minutes: Int? = null) {
        if (!enabled) return
        PlanningNotifications.dismiss(context, phase)
        scheduler.schedule(phase, snoozedFrom(clock.now(), minutes))
    }

    /** The "NOTFALL": pushed back by a number of hours the user names. */
    fun defer(phase: PlanningPhase, hours: Int) {
        if (!enabled) return
        PlanningNotifications.dismiss(context, phase)
        scheduler.schedule(phase, deferredFrom(clock.now(), hours))
    }
}
