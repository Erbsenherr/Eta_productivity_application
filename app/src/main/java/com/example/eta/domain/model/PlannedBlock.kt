package com.example.eta.domain.model

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Ignore
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import java.util.UUID

/**
 * Where a block came from. Drives how it is drawn in the day planner:
 * recurring and imported blocks have square corners and are not movable,
 * dragged-in ToDos have rounded corners.
 */
enum class BlockOrigin {
    RECURRING,
    DRAGGED,
    CALENDAR_IMPORT,

    /**
     * A "Termin" made in the day planner (step 52): a ToDo in every respect but
     * one — once it is on the day, it stays where it was put. Not movable and
     * not hand-placed, so it is drawn and called off like the standing schedule.
     */
    APPOINTMENT,
}

/**
 * One concrete occurrence of an [Item] on one day — the thing the user actually
 * checks off. A weekly item produces one block per week, each with its own
 * completion and its own yield.
 *
 * Times are wall-clock on purpose: planning means "07:00 to 08:00 on that day",
 * not a point on the absolute timeline.
 */
@Entity(
    tableName = "planned_blocks",
    foreignKeys = [
        ForeignKey(
            entity = Item::class,
            parentColumns = ["id"],
            childColumns = ["itemId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        /**
         * One occurrence per item per day, enforced by the database.
         *
         * Materialization reads what exists and then writes what is missing; two
         * runs overlapping meant both read "nothing there" and both inserted, and
         * the random-UUID primary key made those two perfectly legal rows. The
         * invariant has to live here, not in the timing of the callers.
         *
         * Covers the foreign key on `itemId` as its prefix, so no separate index.
         */
        Index(value = ["itemId", "date"], unique = true),
        Index("date"),
    ],
)
data class PlannedBlock(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val itemId: String,
    val date: LocalDate,
    val start: LocalTime,
    /** What the plan allots. The user may correct this on completion via [actualDuration]. */
    val plannedDuration: Duration,
    val origin: BlockOrigin,
    val completedAt: Instant? = null,
    /** Recorded when checking off; falls back to [plannedDuration] for the yield. */
    val actualDuration: Duration? = null,
    /**
     * The journey there, which runs *before* [start]; the journey back and the
     * break that follow it, in that order — you come back, and then you rest.
     *
     * Two columns rather than two extra blocks. Each extra block would need an
     * [Item] to point at, and with it an extra definition, two more rows in every
     * list, two more questions in the evening reevaluation, and a moved task that
     * has to drag two other rows along atomically. As columns there is nothing to
     * keep in step: the block still starts when it says it starts, and the
     * **container** it occupies is [startMinute] − [travelBefore] to end +
     * [returnAfter] + [breakAfter]. That container is what every question about
     * *time* is asked; every question about *points* still gets
     * [effectiveDuration], because travelling and resting pay nothing.
     */
    val travelBefore: Duration? = null,
    val returnAfter: Duration? = null,
    val breakAfter: Duration? = null,
    /** Set when the occurrence is called off, in the planner or in the evening. */
    val discardedAt: Instant? = null,
    /**
     * Why the cancellation was excused, if it was.
     *
     * Non-null is the excuse: the evening's settlement leaves this block out of
     * the cancellation charge. Stored rather than held in the screen so that
     * leaving the reevaluation and coming back cannot lose it — and so the reason
     * survives as the record of why that day reads the way it does.
     */
    val forceMajeure: String? = null,
    /** The "Nachholen von …" ToDo this discarded occurrence spawned, if any. */
    val makeUpItemId: String? = null,
    /**
     * A note about *this* date only. Shown ahead of the item's own note, because
     * it is the one that says something about today.
     */
    val note: String? = null,
    /**
     * A pomodoro rhythm inside the task: how long each stretch of work and each
     * pause runs. Both null is no rhythm. On the block rather than the item,
     * because it is a decision about this one sitting — see `Pomodoro.kt`.
     */
    val pomodoroWork: Duration? = null,
    val pomodoroPause: Duration? = null,
    /**
     * Where the rhythm is counted from. Null is the task's own start, which is
     * what one set up ahead asks for and what lets a moved block take its rhythm
     * with it; one set up mid-task counts from the minute it was set up.
     */
    val pomodoroAnchor: LocalTime? = null,
    /**
     * "Flexibel": this one occurrence of a standing task may be dragged like a
     * ToDo.
     *
     * On the block and nowhere else, by the user's rule: the option is granted
     * to an occurrence that already stands on a day, never to the task. A
     * definition cannot carry it, so the next occurrence is as fixed as ever.
     * Means nothing on a block that is not [BlockOrigin.RECURRING].
     */
    val flexible: Boolean = false,
    /**
     * The timer of a Timer-Task, as it stands — see `TaskTimer.kt`.
     *
     * [timerGoal] is what this sitting counts down from, null until "Start" was
     * pressed. [timerWorked] is what had been counted when it was last paused,
     * and [timerRunningSince] the moment it was last set running — null while it
     * is paused. Kept as a start instant rather than a ticking number, so the
     * count is right however long the app was closed.
     */
    val timerGoal: Duration? = null,
    val timerWorked: Duration? = null,
    val timerRunningSince: Instant? = null,
    /**
     * "Vorzeitig beenden" was confirmed for this sitting (step 55): the evening
     * takes 10 % off the task's time — see `withEarlyEndMalus`. Cleared when
     * the tick is taken back.
     */
    val endedEarly: Boolean = false,
    /**
     * "Sich der Task verschreiben" (step 59): pressed in the evening for a
     * block not over yet when its day was closed. The evening counts it as
     * answered; done afterwards, it is paid with the next settlement, and the
     * next evening asks about it if it was not ticked by then.
     */
    val committedAt: Instant? = null,
    /** The evening that settled a committed block — paid or let go. Null: still owed. */
    val committedSettledOn: LocalDate? = null,
    /**
     * Step 60: the Container-Task block this ToDo was assigned into, or null.
     * Such a block lies inside its container's time and never collides with it.
     */
    val containerId: String? = null,
    /**
     * By how much a late start lengthened this block, so the timer does not run
     * into time nobody planned. Part of [plannedDuration], and **not** part of
     * what the timer counts or the evening bills — see `fullTimerGoal`.
     */
    val timerExtension: Duration? = null,
    /**
     * Where and how long this occurrence was laid down, for the statistics to
     * tell "done as planned" from "done after the plan was changed". Stamped
     * when a standing task's occurrence is materialized and never written
     * again; null on a block that was not laid down by the schedule, and on
     * every block older than step 43.
     */
    val originalStart: LocalTime? = null,
    val originalDuration: Duration? = null,
    /**
     * The count a Mengen-Inkrement task was done with on this day, stamped when
     * the evening confirms the completion. The definition only knows where the
     * count stands *now*; this is what lets its history be drawn.
     */
    val quantityDone: Int? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    @get:Ignore
    val isCompleted: Boolean get() = completedAt != null

    @get:Ignore
    val isDiscarded: Boolean get() = discardedAt != null

    /** Committed to in the evening (step 59), and not yet settled by a later one. */
    @get:Ignore
    val isCommitmentOwed: Boolean get() = committedAt != null && committedSettledOn == null

    /** Still awaiting a decision in the evening reevaluation. */
    @get:Ignore
    val isOpen: Boolean get() = completedAt == null && discardedAt == null

    /**
     * Whether the block may be dragged to another time: one placed by hand, or a
     * standing occurrence made [flexible].
     *
     * **Only that question.** Whether a block can be handed back to the week
     * list, grouped, or swept up as a ToDo is [isHandPlaced]'s — a flexible
     * occurrence moves, but it is still an occurrence of a standing task.
     */
    @get:Ignore
    val isMovable: Boolean
        get() = origin == BlockOrigin.DRAGGED || (flexible && origin == BlockOrigin.RECURRING)

    /**
     * Whether the user put this block on the day themselves, as opposed to the
     * schedule or the calendar laying it down.
     *
     * What "Vom Tag nehmen", the drop onto the revolver, grouping and "Ganzen
     * Tag absagen" ask. They used to ask [isMovable], when the two were the same
     * thing; since a standing occurrence can be made flexible they are not, and
     * taking one of those off the day would only have expansion lay it down again.
     */
    @get:Ignore
    val isHandPlaced: Boolean get() = origin == BlockOrigin.DRAGGED

    /** Duration to bill: the corrected one if given, otherwise what was planned. */
    @get:Ignore
    val effectiveDuration: Duration get() = actualDuration ?: plannedDuration

    /** Whether this block brings a journey or a break with it. */
    @get:Ignore
    val hasMargins: Boolean
        get() = travelBefore != null || returnAfter != null || breakAfter != null

    /** Called off, and not excused. */
    @get:Ignore
    val isExcused: Boolean get() = forceMajeure != null
}
