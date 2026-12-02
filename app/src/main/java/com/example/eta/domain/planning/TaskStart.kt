package com.example.eta.domain.planning

import com.example.eta.data.local.BlockWithItem
import com.example.eta.domain.model.PlannedBlock
import com.example.eta.domain.model.ItemRole
import com.example.eta.domain.model.Subtask
import com.example.eta.domain.model.SubtaskTimer
import com.example.eta.domain.subtask.asBlock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant

/**
 * How far either side of the intended minute a block still counts as "this one".
 *
 * Not slack for a late alarm — the minute an alarm was laid down for travels with
 * it, so lateness is already answered. This only absorbs the rounding between an
 * epoch millisecond and a wall-clock minute.
 */
val SAME_MINUTE: Duration = 1.minutes

/**
 * When a block begins, as a point on the absolute timeline.
 *
 * A block stores wall-clock time on purpose — "07:00 on that day", not an
 * instant — so anything that has to *ring* has to make the conversion, and it can
 * only be made against a time zone.
 */
fun PlannedBlock.startsAt(timeZone: TimeZone): Instant =
    date.atTime(start).toInstant(timeZone)

/**
 * When its planned time runs out. Start plus what the plan allots, so a duration
 * corrected on the dashboard moves the announcement with it.
 */
fun PlannedBlock.endsAt(timeZone: TimeZone): Instant =
    startsAt(timeZone) + effectiveDuration

/**
 * The things a block can announce about itself.
 *
 * Start and end are the block's own; the other three ride the same alarm because
 * they are about the same block at a minute on the plan, and one pending intent
 * for the whole day is the property worth keeping.
 */
enum class TaskEventKind { START, END, STILL_ACTIVE, POMODORO_PAUSE, POMODORO_WORK, TIMER_DONE, TIMER_NUDGE }

/**
 * How often a Timer-Task that is due and was not started asks to be (step 60):
 * its timer is the user's to start, and the block's hour passing is not it.
 */
val TIMER_NUDGE_EVERY: Duration = 5.minutes

/** What the nudge's "Snooze" buys. */
val TIMER_NUDGE_SNOOZE: Duration = 10.minutes

/**
 * When an unstarted Timer-Task asks to be started: every [TIMER_NUDGE_EVERY]
 * after its start — the start announces itself — until its planned end, and
 * none before [snoozedUntil]. Nothing once "Start" was pressed: a timer that is
 * paused was paused by hand.
 */
fun timerNudges(entry: BlockWithItem, timeZone: TimeZone, snoozedUntil: Instant? = null): List<Instant> {
    val block = entry.block
    if (!entry.item.timerTask || !block.isOpen || block.timerGoal != null) return emptyList()
    val start = block.startsAt(timeZone)
    val end = block.endsAt(timeZone)
    return generateSequence(start + TIMER_NUDGE_EVERY) { it + TIMER_NUDGE_EVERY }
        .takeWhile { it < end }
        .filter { snoozedUntil == null || it >= snoozedUntil }
        .toList()
}

/** One announcement waiting to be made. */
data class TaskEvent(
    val entry: BlockWithItem,
    val kind: TaskEventKind,
    val at: Instant,
)

/**
 * Every announcement a day's blocks still owe.
 *
 * Only **open** blocks: one already ticked off or dropped has been dealt with,
 * and announcing it would be telling the user something they have already told
 * the app. The end is offered only where the definition asked for it — that is
 * `Item.endSound`, off for everything that predates the switch.
 */
private fun eventsOf(
    blocks: List<BlockWithItem>,
    timeZone: TimeZone,
    stillActivePerDay: Int,
    stepTimers: List<BlockWithItem> = emptyList(),
    nudgeSnoozes: Map<String, Instant> = emptyMap(),
): List<TaskEvent> {
    // Step 49: a routine step's timer rings like a Timer-Task's — its pomodoro
    // turns and its goal, off the timer, nothing else. See [stepTimerEntries].
    val steps = stepTimers.flatMap { entry ->
        entry.block.timerSignals().map { signal ->
            TaskEvent(
                entry = entry,
                kind = when (signal.kind) {
                    TimerSignalKind.PAUSE -> TaskEventKind.POMODORO_PAUSE
                    TimerSignalKind.WORK -> TaskEventKind.POMODORO_WORK
                    TimerSignalKind.DONE -> TaskEventKind.TIMER_DONE
                },
                at = signal.at,
            )
        }
    }
    val own = steps + blocks.filter { it.block.isOpen }.flatMap { entry ->
        buildList {
            // The planning blocks (step 60) have an alarm of their own.
            if (entry.item.role != ItemRole.PLANNING) {
                add(TaskEvent(entry, TaskEventKind.START, entry.block.startsAt(timeZone)))
            }
            if (entry.item.endSound) {
                add(TaskEvent(entry, TaskEventKind.END, entry.block.endsAt(timeZone)))
            }
            if (entry.item.timerTask) {
                timerNudges(entry, timeZone, nudgeSnoozes[entry.block.id]).forEach {
                    add(TaskEvent(entry, TaskEventKind.TIMER_NUDGE, it))
                }
                // A Timer-Task's rhythm follows its timer, not the hour it was
                // planned for: nothing rings until "Start", and nothing while it
                // is paused. Its goal announces itself as well.
                entry.block.timerSignals().forEach { signal ->
                    add(
                        TaskEvent(
                            entry = entry,
                            kind = when (signal.kind) {
                                TimerSignalKind.PAUSE -> TaskEventKind.POMODORO_PAUSE
                                TimerSignalKind.WORK -> TaskEventKind.POMODORO_WORK
                                TimerSignalKind.DONE -> TaskEventKind.TIMER_DONE
                            },
                            at = signal.at,
                        ),
                    )
                }
                return@buildList
            }
            entry.block.pomodoroBoundaries().forEach { boundary ->
                add(
                    TaskEvent(
                        entry = entry,
                        kind = when (boundary.kind) {
                            PomodoroPhaseKind.PAUSE -> TaskEventKind.POMODORO_PAUSE
                            PomodoroPhaseKind.WORK -> TaskEventKind.POMODORO_WORK
                        },
                        at = entry.block.atMinute(boundary.minuteOfDay, timeZone),
                    ),
                )
            }
        }
    }

    // Drawn per day over every eligible block, then narrowed to the open ones:
    // ticking one off must not reshuffle the questions still to come.
    val stillActive = blocks.map { it.block.date }.distinct().flatMap { date ->
        stillActiveMinutes(blocks, date, stillActivePerDay)
            .filter { (entry, _) -> entry.block.isOpen }
            .map { (entry, minute) ->
                TaskEvent(entry, TaskEventKind.STILL_ACTIVE, entry.block.atMinute(minute, timeZone))
            }
    }
    return own + stillActive
}

/** A minute of the block's own day, on the absolute timeline. */
private fun PlannedBlock.atMinute(minuteOfDay: Int, timeZone: TimeZone): Instant =
    startsAt(timeZone) + (minuteOfDay - startMinute()).minutes

/**
 * The next minute at which something on the plan begins, after [now].
 *
 * Null means nothing is left to announce, which is the signal to cancel the alarm
 * rather than to guess at a next one.
 */
fun nextTaskStart(
    blocks: List<BlockWithItem>,
    now: Instant,
    timeZone: TimeZone,
): Instant? = blocks
    .filter { it.block.isOpen }
    .map { it.block.startsAt(timeZone) }
    .filter { it > now }
    .minOrNull()

/**
 * The next minute at which *anything* is to be announced — a start or an end,
 * whichever comes first.
 *
 * One alarm covers both, which is the property that made the start alarm cheap:
 * a day of ten blocks is still one pending intent, however many things it has to
 * say. Splitting them would mean keeping two schedules in step with every edit.
 */
fun nextTaskEvent(
    blocks: List<BlockWithItem>,
    now: Instant,
    timeZone: TimeZone,
    stillActivePerDay: Int = 0,
    stepTimers: List<BlockWithItem> = emptyList(),
    nudgeSnoozes: Map<String, Instant> = emptyMap(),
): Instant? = eventsOf(blocks, timeZone, stillActivePerDay, stepTimers, nudgeSnoozes)
    .map { it.at }
    .filter { it > now }
    .minOrNull()

/**
 * What was meant to begin at [at].
 *
 * A list, not one block: two things starting on the same minute is ordinary, and
 * announcing only one of them would be arbitrary about which.
 */
fun blocksStartingAt(
    blocks: List<BlockWithItem>,
    at: Instant,
    timeZone: TimeZone,
): List<BlockWithItem> = blocks
    .filter { it.block.isOpen }
    .filter { (it.block.startsAt(timeZone) - at).absoluteValue <= SAME_MINUTE }

/**
 * Everything to be announced at [at] — matched against the minute the alarm was
 * *laid down for*, never against the clock, so a late delivery still says the
 * right thing rather than the nearest thing.
 *
 * A block whose start and end fall on the same minute cannot happen: a duration
 * is at least a quarter of an hour. A pomodoro boundary never lands on either,
 * and a question is kept ten minutes clear of both.
 */
fun eventsAt(
    blocks: List<BlockWithItem>,
    at: Instant,
    timeZone: TimeZone,
    stillActivePerDay: Int = 0,
    stepTimers: List<BlockWithItem> = emptyList(),
    nudgeSnoozes: Map<String, Instant> = emptyMap(),
): List<TaskEvent> = eventsOf(blocks, timeZone, stillActivePerDay, stepTimers, nudgeSnoozes)
    .filter { (it.at - at).absoluteValue <= SAME_MINUTE }

/**
 * The running timers of routine steps as entries the alarm can announce
 * (step 49): the step's timer as a block (`asBlock`), under its routine's item
 * renamed to the step — so "Duschen" is what the notification names. Only for
 * an open routine and a step not yet ticked.
 */
fun stepTimerEntries(
    blocks: List<BlockWithItem>,
    timers: List<SubtaskTimer>,
    steps: Map<String, List<Subtask>>,
    checked: Set<Pair<String, String>> = emptySet(),
): List<BlockWithItem> {
    val byId = blocks.filter { it.block.isOpen }.associateBy { it.block.id }
    return timers.mapNotNull { timer ->
        if (timer.blockId to timer.subtaskId in checked) return@mapNotNull null
        val parent = byId[timer.blockId] ?: return@mapNotNull null
        val step = steps[parent.item.id]?.firstOrNull { it.id == timer.subtaskId } ?: return@mapNotNull null
        BlockWithItem(block = timer.asBlock(parent.block, step), item = parent.item.copy(name = step.name))
    }
}
