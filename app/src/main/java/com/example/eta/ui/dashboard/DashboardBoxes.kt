package com.example.eta.ui.dashboard

import com.example.eta.domain.model.SubtaskTimer
import com.example.eta.domain.subtask.asBlock
import com.example.eta.domain.subtask.isTimerStep
import com.example.eta.domain.subtask.quantityLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import com.example.eta.domain.planning.BlockPhase
import com.example.eta.domain.planning.MINUTES_PER_DAY
import com.example.eta.domain.planning.NowEntry
import com.example.eta.domain.planning.breakStartMinute
import com.example.eta.domain.planning.containerEndMinute
import com.example.eta.domain.planning.containerStartMinute
import com.example.eta.domain.planning.endMinute
import com.example.eta.domain.planning.returnStartMinute
import com.example.eta.domain.planning.minuteToLocalTime
import com.example.eta.domain.planning.notesInOrder
import com.example.eta.domain.planning.PomodoroPhaseKind
import com.example.eta.domain.planning.hasPomodoro
import com.example.eta.domain.planning.pomodoroPhaseAt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.eta.data.local.BlockWithItem
import com.example.eta.domain.model.BlockOrigin
import com.example.eta.domain.model.Item
import com.example.eta.domain.model.PlannedBlock
import com.example.eta.domain.model.Subtask
import com.example.eta.domain.subtask.RoutineProgress
import com.example.eta.domain.subtask.routineProgress
import com.example.eta.domain.planning.DailyPhaseStatus
import com.example.eta.domain.streak.Streak
import com.example.eta.ui.components.EtaButton
import com.example.eta.ui.components.EtaButtonStyle
import com.example.eta.ui.components.EtaCheckbox
import com.example.eta.ui.components.EtaStepperButton
import com.example.eta.ui.components.EtaSurface
import com.example.eta.ui.components.EtaText
import com.example.eta.ui.components.rememberFold
import com.example.eta.ui.components.ReportToTutorial
import com.example.eta.domain.tutorial.TutorialSignal
import com.example.eta.ui.components.QuantityText
import com.example.eta.ui.components.EtaTimePickerDialog
import com.example.eta.ui.components.ConfirmDialog
import com.example.eta.ui.components.EtaDialog
import com.example.eta.ui.format.formatClock
import com.example.eta.ui.format.formatCountdown
import com.example.eta.ui.format.formatLong
import com.example.eta.ui.format.formatPoints
import com.example.eta.ui.format.formatSignedPoints
import com.example.eta.ui.format.formatShort
import com.example.eta.ui.theme.alertRed
import com.example.eta.ui.theme.EtaTheme
import com.example.eta.ui.theme.signalRed
import com.example.eta.ui.components.consequenceHatch
import com.example.eta.ui.components.underConsequence
import com.example.eta.ui.theme.colorOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** How much one tap on the duration stepper moves the needle. */
private val DURATION_STEP = 15.minutes

@Composable
fun BoxHeading(text: String, modifier: Modifier = Modifier) {
    EtaText(
        text = text,
        style = EtaTheme.typography.heading,
        modifier = modifier,
    )
}

/** Box 0 — only rendered when something is actually about to expire. */
@Composable
fun CriticalBox(
    critical: List<CriticalTodo>,
    modifier: Modifier = Modifier,
) {
    if (critical.isEmpty()) return
    // Red by night as well, not the dark palette's rose — see [AlertRedOnDark].
    val alert = EtaTheme.colors.alertRed

    EtaSurface(
        modifier = modifier.fillMaxWidth(),
        color = EtaTheme.colors.surface,
        borderColor = alert,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            EtaText(
                text = "Läuft bald ab",
                style = EtaTheme.typography.heading,
                color = alert,
            )
            EtaText(
                text = "Wandert sonst für ein halbes Jahr auf die Sperrliste.",
                style = EtaTheme.typography.caption,
                color = EtaTheme.colors.textSecondary,
            )
            critical.forEach { entry ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EtaText(
                        text = entry.item.name,
                        style = EtaTheme.typography.body,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    EtaText(
                        text = when {
                            entry.daysLeft < 0 -> "überfällig"
                            entry.daysLeft == 0 -> "heute"
                            entry.daysLeft == 1 -> "morgen"
                            else -> "noch ${entry.daysLeft} Tage"
                        },
                        style = EtaTheme.typography.label,
                        color = alert,
                    )
                }
            }
        }
    }
}

/**
 * The "now" box: what is running, and what comes after it.
 *
 * Two pages rather than one line, swipeable, because the two answers are wanted at
 * different moments — during something, and between things. It answers "what now",
 * which is the first thing the screen is asked, so it sits above the account.
 *
 * A long press on either page is the pomodoro switch for that block. `running`
 * says which page it came from, since a rhythm set up during a task counts from
 * now and one set up ahead counts from the task's start. The swipe survives it:
 * a tap detector does not consume a drag, so the pager still turns.
 */
@Composable
fun NowBox(
    current: NowEntry?,
    next: NowEntry?,
    minuteOfDay: Int,
    modifier: Modifier = Modifier,
    onLongPress: (entry: BlockWithItem, running: Boolean) -> Unit = { _, _ -> },
    /** The steps inside each card, by item id, and this day's ticks by block id. */
    subtasks: Map<String, List<Subtask>> = emptyMap(),
    checked: Map<String, Set<String>> = emptyMap(),
    /** When each step was ticked, by block id — shown by a task in Routine-Modus. */
    checkTimes: Map<String, Map<String, Instant>> = emptyMap(),
    onCheckSubtask: (blockId: String, subtaskId: String, checked: Boolean) -> Unit = { _, _, _ -> },
    /**
     * "Erledigt" for what is running — one button for the whole group, whatever it
     * consists of. The screen asks again before it counts.
     */
    onConfirm: (BlockWithItem) -> Unit = {},
    /** The timer of a Timer-Task, which stands where "Erledigt" would. */
    timer: TimerActions? = null,
    /** Step 49: the timers of routine steps, by block id, and their buttons. */
    stepTimers: Map<String, Map<String, SubtaskTimer>> = emptyMap(),
    stepTimer: StepTimerActions? = null,
    /**
     * "Guten Morgen!" or "Gute Nacht!": the box's name while one of the two
     * windows is open, and what there is to answer in it. Above the pages, so it
     * is there whichever of them is turned to.
     */
    greeting: String? = null,
    greetingContent: (@Composable () -> Unit)? = null,
    /**
     * A tap on the name of a routine with steps (step 53): what the routine is
     * made of, every step tickable. Handed the block's id.
     */
    onOpenRoutine: ((blockId: String) -> Unit)? = null,
    /**
     * A tap on the "Als Nächstes" page while nothing is running (step 54):
     * the question whether to pull that task forward.
     */
    onPullForward: ((BlockWithItem) -> Unit)? = null,
    /** Step 56: the stopwatch — "⏱" on the running task, and those being taken. */
    stopwatch: StopwatchActions? = null,
) {
    val pagerState = rememberPagerState(initialPage = if (current == null) 1 else 0) { 2 }

    // The day arrives a frame or two after the box does, so the first
    // composition always sees "nothing running" and would open on "Als
    // Nächstes" — and stay there, under a task that is in full swing. Whenever
    // something *starts* running, here or by the clock, the box turns to it.
    var settled by remember { mutableStateOf(false) }
    val running = current != null
    LaunchedEffect(running) {
        if (running) {
            pagerState.scrollToPage(0)
            settled = true
        }
    }
    // Only once that has happened: the page the box happened to open on is not
    // a page the user turned to.
    if (settled) ReportToTutorial(TutorialSignal.NOW_PAGE, pagerState.currentPage.toString())

    EtaSurface(modifier = modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EtaText(
                    text = greeting ?: if (pagerState.currentPage == 0) "Gerade" else "Als Nächstes",
                    style = if (greeting != null) EtaTheme.typography.heading else EtaTheme.typography.label,
                    color = if (greeting != null) EtaTheme.colors.accent else EtaTheme.colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                // "⏱" on the task running now, unless it is being measured already.
                val measurable = current?.entry?.takeIf { entry ->
                    pagerState.currentPage == 0 &&
                        stopwatch?.running?.none { it.blockId == entry.block.id } == true
                }
                if (stopwatch != null && measurable != null) {
                    val request by rememberUpdatedState(stopwatch.onRequest)
                    EtaText(
                        text = "⏱",
                        style = EtaTheme.typography.heading,
                        color = EtaTheme.colors.accent,
                        modifier = Modifier
                            .padding(horizontal = EtaTheme.spacing.sm)
                            .clickable { request(measurable) },
                    )
                }
                repeat(2) { page ->
                    Box(
                        modifier = Modifier
                            .padding(start = EtaTheme.spacing.xs)
                            .size(if (page == pagerState.currentPage) 8.dp else 6.dp)
                            .background(
                                color = if (page == pagerState.currentPage) {
                                    EtaTheme.colors.accent
                                } else {
                                    EtaTheme.colors.border
                                },
                                shape = CircleShape,
                            ),
                    )
                }
            }

            greetingContent?.invoke()
            if (greeting != null) {
                // The box has another name for now, so the page says its own.
                EtaText(
                    text = if (pagerState.currentPage == 0) "Gerade" else "Als Nächstes",
                    style = EtaTheme.typography.label,
                    color = EtaTheme.colors.textSecondary,
                )
            }

            HorizontalPager(state = pagerState) { page ->
                val entry = if (page == 0) current else next
                if (entry == null) {
                    EtaText(
                        text = if (page == 0) {
                            "Gerade steht nichts an."
                        } else {
                            "Für heute ist nichts mehr geplant."
                        },
                        style = EtaTheme.typography.body,
                        color = EtaTheme.colors.textMuted,
                    )
                } else {
                    val running = page == 0
                    // Through State, not captured: `pointerInput` keeps the lambda
                    // it launched with, and the entry it closed over goes stale.
                    val latestEntry by rememberUpdatedState(entry.entry)
                    val latestOnLongPress by rememberUpdatedState(onLongPress)
                    // Only with nothing running: during a task the next one is
                    // pulled forward by confirming the first.
                    val pull = onPullForward.takeIf { !running && current == null }
                    val latestPull by rememberUpdatedState(pull)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(entry.entry.block.id, running) {
                                detectTapGestures(
                                    onTap = { latestPull?.invoke(latestEntry) },
                                    onLongPress = { latestOnLongPress(latestEntry, running) },
                                )
                            },
                    ) {
                        NowLine(
                            now = entry,
                            minuteOfDay = minuteOfDay,
                            running = running,
                            steps = subtasks[entry.entry.item.id].orEmpty(),
                            checkedIds = checked[entry.entry.block.id].orEmpty(),
                            checkTimes = checkTimes[entry.entry.block.id].orEmpty(),
                            onCheckSubtask = { subtaskId, on ->
                                onCheckSubtask(entry.entry.block.id, subtaskId, on)
                            },
                            onConfirm = { onConfirm(entry.entry) },
                            timer = timer,
                            stepTimers = stepTimers[entry.entry.block.id].orEmpty(),
                            stepTimer = stepTimer,
                            onOpenRoutine = onOpenRoutine?.let { open -> { open(entry.entry.block.id) } },
                        )
                    }
                }
            }
            stopwatch?.let { StopwatchLines(it) }
        }
    }
}

@Composable
/**
 * One line of the "now" box, with the part of the block that is meant.
 *
 * The phase is what makes an appointment with a journey readable: at 17:00 the
 * next thing is not the dentist, it is the way there, and saying so is the whole
 * point of counting the container rather than the task.
 */
private fun phaseLabel(phase: BlockPhase): String? = when (phase) {
    BlockPhase.TASK -> null
    BlockPhase.TRAVEL -> "Anfahrt/Vorbereitung"
    BlockPhase.RETURN -> "Rückfahrt/Nachbereitung"
    BlockPhase.BREAK -> "Pause"
}

@Composable
private fun NowLine(
    now: NowEntry,
    minuteOfDay: Int,
    running: Boolean,
    steps: List<Subtask> = emptyList(),
    checkedIds: Set<String> = emptySet(),
    checkTimes: Map<String, Instant> = emptyMap(),
    onCheckSubtask: (subtaskId: String, checked: Boolean) -> Unit = { _, _ -> },
    onConfirm: () -> Unit = {},
    timer: TimerActions? = null,
    stepTimers: Map<String, SubtaskTimer> = emptyMap(),
    stepTimer: StepTimerActions? = null,
    onOpenRoutine: (() -> Unit)? = null,
) {
    val entry = now.entry
    val block = entry.block
    // A Timer-Task is worked, not ticked: its timer stands where the button would.
    val timed = timer != null && entry.item.timerTask
    val routine = entry.item.routineMode && steps.isNotEmpty()

    Column(
        // Free time under a broken rule's consequence (step 57).
        modifier = Modifier.consequenceHatch(entry.underConsequence(), EtaTheme.colors.signalRed),
        verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(colorOf(entry.item), CircleShape),
            )
            Spacer(Modifier.width(EtaTheme.spacing.sm))
            // Never cut off: the box grows with what it has to say. It is the
            // one place that names what is happening now, so a name that needs
            // four lines gets four.
            EtaText(
                text = entry.item.name + (phaseLabel(now.phase)?.let { " · $it" } ?: ""),
                style = EtaTheme.typography.title,
                // A routine's name opens what it is made of: the box shows one
                // step at a time, and a step ticked too late is ticked there.
                modifier = if (routine && onOpenRoutine != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOpenRoutine,
                    )
                } else {
                    Modifier
                },
            )
        }
        EtaText(
            // The stretch that is actually meant: the journey's own quarter of an
            // hour, not the appointment it leads to.
            text = when (now.phase) {
                BlockPhase.TRAVEL ->
                    "${minuteToLocalTime(block.containerStartMinute()).formatClock()} – " +
                        block.start.formatClock()

                BlockPhase.TASK ->
                    "${block.start.formatClock()} – " +
                        minuteToLocalTime(block.endMinute()).formatClock()

                BlockPhase.RETURN ->
                    "${minuteToLocalTime(block.returnStartMinute()).formatClock()} – " +
                        minuteToLocalTime(block.breakStartMinute()).formatClock()

                BlockPhase.BREAK ->
                    "${minuteToLocalTime(block.breakStartMinute()).formatClock()} – " +
                        minuteToLocalTime(block.containerEndMinute()).formatClock()
            },
            style = EtaTheme.typography.bodyStrong,
            color = EtaTheme.colors.textSecondary,
        )
        // A Timer-Task's rhythm follows its timer, which says the phase itself.
        PomodoroLine(block, minuteOfDay, running && !timed)

        // The steps, tickable while the group is being worked through. On the "Als
        // Nächstes" page they are read-only: nothing has begun yet, and a checkbox
        // there would invite ticking off what has not happened.
        if (routine) {
            RoutineSteps(
                progress = steps.routineProgress(checkedIds),
                checkTimes = checkTimes,
                running = running,
                onCheckSubtask = onCheckSubtask,
                entry = entry,
                stepTimers = stepTimers,
                stepTimer = stepTimer?.takeIf { timer != null },
                now = timer?.now,
            )
        }
        (if (routine) emptyList() else steps.sortedBy { it.position }).forEach { step ->
            val done = step.id in checkedIds
            if (running) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    EtaCheckbox(
                        checked = done,
                        onCheckedChange = { onCheckSubtask(step.id, it) },
                    )
                    Spacer(Modifier.width(EtaTheme.spacing.sm))
                    EtaText(
                        text = step.name,
                        style = EtaTheme.typography.body,
                        color = if (done) {
                            EtaTheme.colors.textMuted
                        } else {
                            EtaTheme.colors.textPrimary
                        },
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                    )
                }
            } else {
                EtaText(
                    text = "· ${step.name}",
                    style = EtaTheme.typography.caption,
                    color = EtaTheme.colors.textSecondary,
                )
            }
        }

        // The count first and louder than the notes: it is what the task is done with.
        QuantityText(entry.item)

        // Specific note first; that ordering is the point of having two.
        entry.notesInOrder().forEach { note ->
            EtaText(
                text = note,
                style = EtaTheme.typography.caption,
                color = EtaTheme.colors.textMuted,
            )
        }

        // Only for what is running, and only for the task itself: confirming a
        // journey or a break would be confirming the frame rather than the thing.
        if (timed && timer != null) {
            // On both pages and in every phase: a sitting may begin early, and
            // one begun late is still running when the plan says "Pause".
            if (block.isOpen) TimerControls(entry = entry, actions = timer)
        } else if (running && now.phase == BlockPhase.TASK && block.isOpen) {
            // Clear of the checkboxes above it (step 48): pressed right under the
            // last step, it read as one more row of the list.
            if (steps.isNotEmpty()) Spacer(Modifier.height(EtaTheme.spacing.md))
            EtaButton(
                text = if (steps.isEmpty()) "Erledigt" else "Gruppe erledigt",
                style = EtaButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
                onClick = onConfirm,
            )
        }
    }
}

/**
 * A task in Routine-Modus: the one step that is due, and nothing after it.
 *
 * The point of a routine is not having to decide what comes next, so the box
 * does not offer the list to choose from — only the step that is due, with its
 * checkbox **behind** it. Ticking it stamps the time and brings up the next.
 *
 * The step before stays visible on one line with that time: it is where the
 * timestamp can be read, and the only place a tick made by mistake can be taken
 * back, the step itself having left the screen.
 */
@Composable
private fun RoutineSteps(
    progress: RoutineProgress,
    checkTimes: Map<String, Instant>,
    running: Boolean,
    onCheckSubtask: (subtaskId: String, checked: Boolean) -> Unit,
    entry: BlockWithItem? = null,
    stepTimers: Map<String, SubtaskTimer> = emptyMap(),
    stepTimer: StepTimerActions? = null,
    now: Instant? = null,
) {
    if (!running) {
        // Nothing has begun: the routine is announced, not started.
        EtaText(
            text = "Routine · ${progress.total} " +
                if (progress.total == 1) "Schritt" else "Schritte",
            style = EtaTheme.typography.caption,
            color = EtaTheme.colors.textSecondary,
        )
        return
    }

    val zone = TimeZone.currentSystemDefault()
    fun stamp(id: String): String =
        checkTimes[id]?.toLocalDateTime(zone)?.time?.formatClock()?.let { " · $it" } ?: ""

    EtaText(
        text = if (progress.isFinished) {
            "Alle ${progress.total} Schritte erledigt"
        } else {
            "Schritt ${progress.done + 1} von ${progress.total}"
        },
        style = EtaTheme.typography.label,
        color = if (progress.isFinished) EtaTheme.colors.success else EtaTheme.colors.accent,
    )

    progress.previous?.let { previous ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            EtaText(
                text = "✓ ${previous.name}${stamp(previous.id)}",
                style = EtaTheme.typography.caption,
                color = EtaTheme.colors.textMuted,
                modifier = Modifier.weight(1f),
            )
            EtaText(
                text = "zurücknehmen",
                style = EtaTheme.typography.caption,
                color = EtaTheme.colors.accent,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { onCheckSubtask(previous.id, false) },
                ),
            )
        }
    }

    progress.current?.let { current ->
        // Step 49: a Timer-Task step is worked, not ticked — its timer stands
        // where the checkbox would, and "Ende" ticks it.
        val timed = current.isTimerStep && stepTimer != null && now != null && entry != null
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                EtaText(text = current.name, style = EtaTheme.typography.bodyStrong)
                current.quantityLabel()?.let { label ->
                    EtaText(text = label, style = EtaTheme.typography.bodyStrong, color = EtaTheme.colors.accent)
                }
                current.note?.takeIf { it.isNotBlank() }?.let { note ->
                    EtaText(
                        text = note,
                        style = EtaTheme.typography.caption,
                        color = EtaTheme.colors.textMuted,
                    )
                }
            }
            if (!timed) {
                Spacer(Modifier.width(EtaTheme.spacing.sm))
                // Keyed by the step: the box that was just ticked must not be the
                // one the next step is drawn with.
                key(current.id) {
                    EtaCheckbox(
                        checked = false,
                        onCheckedChange = { onCheckSubtask(current.id, true) },
                    )
                }
            }
        }
        if (timed && stepTimer != null && now != null && entry != null) {
            val blockId = entry.block.id
            key(current.id) {
                TimerControls(
                    entry = BlockWithItem(
                        block = stepTimers[current.id].asBlock(entry.block, current),
                        item = entry.item.copy(name = current.name),
                    ),
                    actions = TimerActions(
                        now = now,
                        onStart = { stepTimer.onStart(blockId, current.id) },
                        onPause = { stepTimer.onPause(blockId, current.id) },
                        onResume = { stepTimer.onResume(blockId, current.id) },
                        onEnd = { stepTimer.onEnd(blockId, current.id) },
                    ),
                    idleGoal = current.duration,
                )
            }
        }
    }
}

/**
 * The rhythm, if the block has one: which phase it is in and until when, or on
 * the "Als Nächstes" page simply that one is set up.
 */
@Composable
private fun PomodoroLine(block: PlannedBlock, minuteOfDay: Int, running: Boolean) {
    if (!block.hasPomodoro) return
    val rhythm = "${block.pomodoroWork?.formatShort()} / ${block.pomodoroPause?.formatShort()}"
    val phase = if (running) block.pomodoroPhaseAt(minuteOfDay) else null

    EtaText(
        text = when (phase?.kind) {
            PomodoroPhaseKind.WORK ->
                "Pomodoro · Arbeit bis ${minuteToLocalTime(phase.untilMinute).formatClock()}"

            PomodoroPhaseKind.PAUSE ->
                "Pomodoro · Pause bis ${minuteToLocalTime(phase.untilMinute).formatClock()}"

            null -> "Pomodoro eingerichtet · $rhythm"
        },
        style = EtaTheme.typography.label,
        color = if (phase?.kind == PomodoroPhaseKind.PAUSE) {
            EtaTheme.colors.success
        } else {
            EtaTheme.colors.accent
        },
    )
}

/**
 * What the daily planning phase still owes, and when it is next due.
 *
 * The alarm used to be the only thing keeping the day honest, which meant a
 * dismissed notification left no trace at all. This is the standing reminder the
 * screen itself carries.
 *
 * It only *insists* once the phase is [owed] — from the planning time on. Before
 * that the buttons are all still there, since closing the day early is allowed,
 * but the box is in the plain colours of every other box: a warning that is lit
 * all day long is one the eye learns to skip by the evening it matters.
 */
@Composable
fun PhaseBox(
    phase: DailyPhaseStatus,
    streak: Streak,
    owed: Boolean,
    onCloseDay: () -> Unit,
    onPlanTomorrow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val insistent = owed && !phase.isComplete

    EtaSurface(
        modifier = modifier.fillMaxWidth(),
        borderColor = when {
            phase.isComplete -> EtaTheme.colors.success
            insistent -> EtaTheme.colors.warning
            else -> EtaTheme.colors.border
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EtaText(
                    text = phase.headline,
                    style = EtaTheme.typography.heading,
                    color = when {
                        phase.isComplete -> EtaTheme.colors.success
                        insistent -> EtaTheme.colors.warning
                        else -> EtaTheme.colors.textSecondary
                    },
                    modifier = Modifier.weight(1f),
                )
                StreakBadge(streak)
            }
            phase.dueAt?.let { due ->
                EtaText(
                    text = "Nächste Tagesplanung: ${due.time.formatClock()}" + when {
                        phase.isComplete -> " — dann für morgen."
                        !owed -> " Uhr. Früher abschließen geht auch."
                        else -> " Uhr."
                    },
                    style = EtaTheme.typography.caption,
                    color = EtaTheme.colors.textMuted,
                )
            }

            if (!phase.isComplete) {
                Row(horizontalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
                    if (!phase.todaySettled) {
                        EtaButton(
                            text = "Tag abschließen",
                            style = if (insistent) EtaButtonStyle.Primary else EtaButtonStyle.Secondary,
                            onClick = onCloseDay,
                        )
                    }
                    if (!phase.tomorrowConfirmed) {
                        EtaButton(
                            // Already planned ahead: the phase only has to wave it through.
                            text = if (phase.tomorrowReadyToConfirm) {
                                "Morgen bestätigen"
                            } else {
                                "Morgen planen"
                            },
                            style = if (insistent && phase.todaySettled) {
                                EtaButtonStyle.Primary
                            } else {
                                EtaButtonStyle.Secondary
                            },
                            onClick = onPlanTomorrow,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The run of settled days.
 *
 * Shown next to the phase rather than as a box of its own: the streak and the
 * thing that keeps it alive are one subject, and the number means most where the
 * button that extends it is.
 *
 * A run that is alive but not yet extended today reads greyer than one already
 * earned — the difference between "still going" and "done for today".
 */
@Composable
private fun StreakBadge(streak: Streak) {
    val colour = when {
        streak.isBroken -> EtaTheme.colors.textMuted
        streak.todayOpen -> EtaTheme.colors.textSecondary
        else -> EtaTheme.colors.success
    }

    Column(horizontalAlignment = Alignment.End) {
        EtaText(
            text = if (streak.isBroken) "—" else "🔥 ${streak.length}",
            style = EtaTheme.typography.title,
            color = colour,
        )
        EtaText(
            text = when {
                streak.isBroken -> "keine Serie"
                streak.length == 1 -> "1 Tag"
                else -> "${streak.length} Tage"
            },
            style = EtaTheme.typography.caption,
            color = EtaTheme.colors.textMuted,
        )
    }
}

/**
 * Box 1 — the account, plus what today would add once harvested.
 *
 * Long-pressing it books points by hand. The gesture sits here rather than on a
 * settings row because this is where the number the correction is about is being
 * looked at.
 *
 * Two figures for today: what has been ticked off, which is what the evening
 * will credit, and [plannedYield], what the whole plan is worth once it is done.
 * The second is the forecast — it is the one that moves the moment a Custom Earn
 * or Custom Spend is placed or its rate is changed, rather than only once it has
 * been checked.
 */
@Composable
fun PointsBox(
    balance: Double,
    pendingHarvest: Double,
    plannedYield: Double,
    modifier: Modifier = Modifier,
    crowned: Boolean = false,
    onLongPress: () -> Unit = {},
) {
    EtaSurface(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures(onLongPress = { onLongPress() }) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.xs)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(modifier = Modifier.weight(1f)) {
                    EtaText(
                        text = if (crowned) "Punktestand 👑" else "Punktestand",
                        style = EtaTheme.typography.label,
                        color = EtaTheme.colors.textSecondary,
                    )
                    Spacer(Modifier.size(EtaTheme.spacing.xs))
                    EtaText(
                        text = formatPoints(balance),
                        style = EtaTheme.typography.display,
                        // Red by night too: the dark palette's rose read as pink.
                        color = if (balance < 0) {
                            EtaTheme.colors.alertRed
                        } else {
                            EtaTheme.colors.textPrimary
                        },
                    )
                }
                if (pendingHarvest != 0.0 || plannedYield != 0.0) {
                    Column(horizontalAlignment = Alignment.End) {
                        EtaText(
                            text = "heute erarbeitet",
                            style = EtaTheme.typography.caption,
                            color = EtaTheme.colors.textMuted,
                        )
                        // Signed and coloured by sign: a ticked-off Custom Spend
                        // makes this negative, and it used to read "+-5" in green.
                        EtaText(
                            text = formatSignedPoints(pendingHarvest),
                            style = EtaTheme.typography.title,
                            color = signColour(pendingHarvest),
                        )
                        EtaText(
                            text = "geplant: ${formatSignedPoints(plannedYield)}",
                            style = EtaTheme.typography.caption,
                            color = EtaTheme.colors.textSecondary,
                        )
                        EtaText(
                            text = "wird abends gutgeschrieben",
                            style = EtaTheme.typography.caption,
                            color = EtaTheme.colors.textMuted,
                        )
                    }
                }
            }
            EtaText(
                text = "Lange drücken, um von Hand zu buchen.",
                style = EtaTheme.typography.caption,
                color = EtaTheme.colors.textMuted,
            )
        }
    }
}

@Composable
private fun signColour(value: Double) = when {
    value > 0 -> EtaTheme.colors.success
    value < 0 -> EtaTheme.colors.alertRed
    else -> EtaTheme.colors.textMuted
}

/**
 * Box 2 — the day's blocks, checkable, and correctable where the day has already
 * departed from the plan.
 *
 * Both halves of "07:00 · 1 h" are editable, and neither waits for the block to
 * be ticked off: something starting later than planned is the correction a
 * running day needs most often, and the duration is what the evening bills.
 */
@Composable
fun TasksBox(
    title: String,
    blocks: List<BlockWithItem>,
    modifier: Modifier = Modifier,
    onToggle: ((BlockWithItem) -> Unit)? = null,
    onDurationChange: ((BlockWithItem, Duration) -> Unit)? = null,
    onStartChange: ((BlockWithItem, LocalTime) -> Unit)? = null,
    onUncancel: ((BlockWithItem) -> Unit)? = null,
    /**
     * A long press on a row still open: the same "Bearbeiten" window the planner
     * opens. Handed the block's **id** — the gesture outlives the row it was
     * read from, and an id cannot go stale.
     */
    onEdit: ((blockId: String) -> Unit)? = null,
    /** The timer under every open Timer-Task of the list; null shows none. */
    timer: TimerActions? = null,
    emptyHint: String = "Nichts geplant.",
    /**
     * Set to make the box foldable, under this name — see [rememberFold]. Open
     * until the user closes it; the header then says how many are still open,
     * so a folded list is not a hidden one.
     */
    foldKey: String? = null,
    /**
     * The blocks whose name opens their routine on a tap (step 53), and what
     * opens it. A routine's row has steps to show; every other row unfolds
     * its name as before.
     */
    routineIds: Set<String> = emptySet(),
    onOpenRoutine: ((blockId: String) -> Unit)? = null,
) {
    val fold = foldKey?.let { rememberFold(it, initiallyOpen = true) }
    val open = fold?.open ?: true

    EtaSurface(modifier = modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.md)) {
            if (fold == null) {
                BoxHeading(title)
            } else {
                val remaining = blocks.count { it.block.isOpen }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = fold::toggle,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BoxHeading(title, Modifier.weight(1f))
                    EtaText(
                        text = if (remaining == 0) "nichts offen" else "$remaining offen",
                        style = EtaTheme.typography.caption,
                        color = EtaTheme.colors.textMuted,
                    )
                    Spacer(Modifier.width(EtaTheme.spacing.sm))
                    EtaText(
                        text = if (open) "▴" else "▾",
                        style = EtaTheme.typography.label,
                        color = EtaTheme.colors.textMuted,
                    )
                }
            }
            if (!open) {
                // Folded: the header is the whole box.
            } else if (blocks.isEmpty()) {
                EtaText(
                    text = emptyHint,
                    style = EtaTheme.typography.body,
                    color = EtaTheme.colors.textMuted,
                )
            } else {
                blocks.forEach { entry ->
                    // The journey, the way back and the break stand in the day's
                    // order as points of their own (step 60): leaving at 08:45 is
                    // a thing to do, not a footnote to 09:00.
                    val shown = !entry.block.isDiscarded
                    if (shown) {
                        entry.block.travelBefore?.let {
                            MarginRow("Anfahrt/Vorbereitung", entry, entry.block.containerStartMinute(), it)
                        }
                    }
                    TaskRow(
                        entry = entry,
                        onToggle = onToggle,
                        onDurationChange = onDurationChange,
                        onStartChange = onStartChange,
                        onUncancel = onUncancel,
                        onEdit = onEdit,
                        timer = timer,
                        onOpenRoutine = onOpenRoutine?.takeIf { entry.block.id in routineIds },
                    )
                    if (shown) {
                        entry.block.returnAfter?.let {
                            MarginRow("Rückfahrt/Nachbereitung", entry, entry.block.returnStartMinute(), it)
                        }
                        entry.block.breakAfter?.let {
                            MarginRow("Pause", entry, entry.block.breakStartMinute(), it)
                        }
                    }
                }
            }
        }
    }
}

/**
 * A block's journey, way back or break as a line of the day's order (step 60).
 * Nothing to tick — it belongs to its task and is done with it — so it is drawn
 * indented, in the task's colour, with its hour.
 */
@Composable
private fun MarginRow(label: String, entry: BlockWithItem, startMinute: Int, length: Duration) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 46.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(colorOf(entry.item).copy(alpha = 0.5f), CircleShape),
        )
        Spacer(Modifier.width(EtaTheme.spacing.sm))
        EtaText(
            text = "${minuteToLocalTime(startMinute.coerceIn(0, MINUTES_PER_DAY - 1)).formatClock()} · " +
                "$label · ${length.formatShort()} · ${entry.item.name}",
            style = EtaTheme.typography.caption,
            color = if (entry.block.isCompleted) EtaTheme.colors.textMuted else EtaTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TaskRow(
    entry: BlockWithItem,
    onToggle: ((BlockWithItem) -> Unit)?,
    onDurationChange: ((BlockWithItem, Duration) -> Unit)?,
    onStartChange: ((BlockWithItem, LocalTime) -> Unit)? = null,
    onUncancel: ((BlockWithItem) -> Unit)? = null,
    onEdit: ((blockId: String) -> Unit)? = null,
    timer: TimerActions? = null,
    onOpenRoutine: ((blockId: String) -> Unit)? = null,
) {
    var pickingStart by remember(entry.block.id) { mutableStateOf(false) }
    var offeringUncancel by remember(entry.block.id) { mutableStateOf(false) }
    // A tap on the row unfolds a name cut off after its one line, and folds it again.
    var showFullName by remember(entry.block.id) { mutableStateOf(false) }

    // A cancellation leaves the day planner entirely, so this list is where it is
    // still visible — and therefore the only place it can be taken back.
    val cancelled = entry.block.isDiscarded
    val canUncancel = cancelled && onUncancel != null
    // A finished row has nothing left to edit: it has left the plan, and the
    // planner does not offer it either.
    val canEdit = entry.block.isOpen && onEdit != null
    val latestOnEdit by rememberUpdatedState(onEdit)
    val latestOnOpenRoutine by rememberUpdatedState(onOpenRoutine)
    val isRoutine = onOpenRoutine != null
    val blockId = entry.block.id

    Column(
        // Keyed by what the lambdas depend on, so nothing in them can go stale.
        modifier = Modifier
            .fillMaxWidth()
            .consequenceHatch(entry.underConsequence(), EtaTheme.colors.signalRed)
            .pointerInput(blockId, canUncancel, canEdit, isRoutine) {
                detectTapGestures(
                    // A routine's row opens what it is made of (step 53).
                    onTap = {
                        if (isRoutine) latestOnOpenRoutine?.invoke(blockId) else showFullName = !showFullName
                    },
                    onLongPress = when {
                        canUncancel -> { _ -> offeringUncancel = true }
                        canEdit -> { _ -> latestOnEdit?.invoke(blockId) }
                        else -> null
                    },
                )
            },
        verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onToggle != null) {
                EtaCheckbox(
                    checked = entry.block.isCompleted,
                    enabled = !cancelled,
                    onCheckedChange = { onToggle(entry) },
                )
                Spacer(Modifier.width(EtaTheme.spacing.md))
            }

            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(colorOf(entry.item), CircleShape),
            )
            Spacer(Modifier.width(EtaTheme.spacing.sm))

            Column(modifier = Modifier.weight(1f)) {
                EtaText(
                    text = entry.item.name,
                    style = EtaTheme.typography.body,
                    color = if (entry.block.isCompleted || cancelled) {
                        EtaTheme.colors.textMuted
                    } else {
                        EtaTheme.colors.textPrimary
                    },
                    textDecoration = if (cancelled) TextDecoration.LineThrough else null,
                    maxLines = if (showFullName) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!cancelled) QuantityText(entry.item)
                if (cancelled) {
                    EtaText(
                        text = "${entry.block.start.formatClock()} · " +
                            "${entry.block.effectiveDuration.formatShort()} · abgesagt",
                        style = EtaTheme.typography.caption,
                        color = EtaTheme.colors.warning,
                    )
                } else {
                    // The clock half is the control: a full picker field in every
                    // row would swamp the list it belongs to.
                    StartAndDuration(
                        start = entry.block.start,
                        duration = entry.block.effectiveDuration,
                        // A Termin stays where it was put (step 52).
                        editable = onStartChange != null && entry.block.origin != BlockOrigin.APPOINTMENT,
                        onEditStart = { pickingStart = true },
                    )
                }
            }
        }

        if (cancelled && onUncancel != null) {
            EtaText(
                text = "Lange drücken, um sie doch einzuplanen.",
                style = EtaTheme.typography.caption,
                color = EtaTheme.colors.textMuted,
            )
        }

        // Here as well as in the "Gerade" box: a sitting begun before or after
        // its hour is not in that box at all.
        if (timer != null && entry.item.timerTask && entry.block.isOpen) {
            TimerControls(
                entry = entry,
                actions = timer,
                modifier = Modifier.padding(start = 46.dp),
            )
        }

        // The doc asks for the real duration to be recordable right here.
        if (entry.block.isCompleted && onDurationChange != null) {
            DurationStepper(
                duration = entry.block.effectiveDuration,
                onChange = { onDurationChange(entry, it) },
                modifier = Modifier.padding(start = 46.dp),
            )
        }
    }

    if (offeringUncancel && onUncancel != null) {
        ConfirmDialog(
            title = "Doch einplanen",
            message = "»${entry.item.name}« kehrt auf seinen alten Platz um " +
                "${entry.block.start.formatClock()} zurück. Ist die Zeit inzwischen " +
                "anderweitig verplant, geht das nicht mehr.",
            confirm = "Einplanen",
            onDismiss = { offeringUncancel = false },
            onConfirm = {
                onUncancel(entry)
                offeringUncancel = false
            },
        )
    }

    if (pickingStart && onStartChange != null) {
        EtaTimePickerDialog(
            initial = entry.block.start,
            onDismiss = { pickingStart = false },
            onConfirm = {
                onStartChange(entry, it)
                pickingStart = false
            },
        )
    }
}

/** "07:00 · 1 h", with the time tappable where the caller can act on it. */
@Composable
private fun StartAndDuration(
    start: LocalTime,
    duration: Duration,
    editable: Boolean,
    onEditStart: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        EtaText(
            text = start.formatClock(),
            style = EtaTheme.typography.caption,
            color = if (editable) EtaTheme.colors.accent else EtaTheme.colors.textMuted,
            modifier = if (editable) {
                Modifier.clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onEditStart,
                )
            } else {
                Modifier
            },
        )
        EtaText(
            text = " · ${duration.formatShort()}",
            style = EtaTheme.typography.caption,
            color = EtaTheme.colors.textMuted,
        )
    }
}

@Composable
private fun DurationStepper(
    duration: Duration,
    onChange: (Duration) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm),
    ) {
        EtaText(
            text = "tatsächlich",
            style = EtaTheme.typography.caption,
            color = EtaTheme.colors.textMuted,
        )
        EtaStepperButton(
            label = "−",
            size = 26.dp,
            onClick = { onChange((duration - DURATION_STEP).coerceAtLeast(DURATION_STEP)) },
        )
        EtaText(
            text = duration.formatShort(),
            style = EtaTheme.typography.label,
        )
        EtaStepperButton(
            label = "+",
            size = 26.dp,
            onClick = { onChange(duration + DURATION_STEP) },
        )
    }
}

/**
 * Box 3 — open deadlines counting down.
 *
 * Drawn only while there is one, and then between the account and the Quick-Add
 * box rather than at the foot of the screen: a deadline is the one thing here
 * with a clock of its own, and it is worth seeing before the day is planned
 * around it. The caller decides whether to mount it at all, so there is no empty
 * state to draw.
 */
@Composable
fun DeadlinesBox(
    deadlines: List<Item>,
    now: Instant,
    modifier: Modifier = Modifier,
) {
    if (deadlines.isEmpty()) return

    EtaSurface(modifier = modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.md)) {
            BoxHeading("Deadlines")
            deadlines.forEach { item ->
                val target = item.deadlineAt ?: return@forEach
                val overdue = target < now
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(colorOf(item), CircleShape),
                    )
                    Spacer(Modifier.width(EtaTheme.spacing.sm))
                    Column(Modifier.weight(1f)) {
                        EtaText(
                            text = item.name,
                            style = EtaTheme.typography.body,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        EtaText(
                            text = target.toLocalDateTime(TimeZone.currentSystemDefault())
                                .let { "${it.date.formatLong()} · ${it.time.formatClock()}" },
                            style = EtaTheme.typography.caption,
                            color = EtaTheme.colors.textMuted,
                        )
                    }
                    Spacer(Modifier.width(EtaTheme.spacing.sm))
                    EtaText(
                        text = formatCountdown(target, now),
                        style = EtaTheme.typography.label,
                        color = if (overdue) EtaTheme.colors.danger else EtaTheme.colors.textSecondary,
                    )
                }
            }
        }
    }
}

/**
 * What a routine is made of, every step with its checkbox (step 53).
 *
 * The "Gerade" box shows one step at a time, which is the point of a routine
 * and the trouble with ticking afterwards: a step done and not ticked in time
 * has left the screen. Here all of them stand in order, the time of each tick
 * beside it, and a tick can be set or taken back — Timer-Task steps included,
 * whose timer is otherwise the only way to end them.
 */
@Composable
fun RoutineDetailDialog(
    entry: BlockWithItem,
    steps: List<Subtask>,
    checkedIds: Set<String>,
    checkTimes: Map<String, Instant>,
    onCheck: (subtaskId: String, checked: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val zone = TimeZone.currentSystemDefault()
    val ordered = steps.sortedBy { it.position }
    val done = ordered.count { it.id in checkedIds }
    EtaDialog(title = entry.item.name, onDismiss = onDismiss) {
        EtaText(
            text = "${entry.block.start.formatClock()} · ${entry.block.effectiveDuration.formatShort()} · " +
                "$done von ${ordered.size} Schritten erledigt",
            style = EtaTheme.typography.caption,
            color = EtaTheme.colors.textSecondary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            ordered.forEach { step ->
                val ticked = step.id in checkedIds
                key(step.id) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EtaCheckbox(checked = ticked, onCheckedChange = { onCheck(step.id, it) })
                        Spacer(Modifier.width(EtaTheme.spacing.sm))
                        Column(Modifier.weight(1f)) {
                            EtaText(
                                text = step.name,
                                style = EtaTheme.typography.body,
                                color = if (ticked) EtaTheme.colors.textMuted else EtaTheme.colors.textPrimary,
                                textDecoration = if (ticked) TextDecoration.LineThrough else null,
                            )
                            val details = listOfNotNull(
                                step.duration?.takeIf { step.isTimerStep }?.formatShort(),
                                step.quantityLabel(),
                                checkTimes[step.id]?.takeIf { ticked }
                                    ?.toLocalDateTime(zone)?.time?.formatClock()?.let { "abgehakt $it" },
                            )
                            if (details.isNotEmpty()) {
                                EtaText(
                                    text = details.joinToString(" · "),
                                    style = EtaTheme.typography.caption,
                                    color = EtaTheme.colors.textMuted,
                                )
                            }
                            step.note?.takeIf { it.isNotBlank() }?.let { note ->
                                EtaText(
                                    text = note,
                                    style = EtaTheme.typography.caption,
                                    color = EtaTheme.colors.textMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
        EtaButton(text = "Schließen", style = EtaButtonStyle.Secondary, onClick = onDismiss)
    }
}

/**
 * A "Frei" Container-Task opened by a tap on its row (step 60): what it was
 * filled with, and its steps to tick — in Routine-Modus only the next one, as a
 * routine shows them.
 */
@Composable
fun ContainerDetailDialog(
    entry: BlockWithItem,
    fill: com.example.eta.domain.model.ContainerFill?,
    steps: List<com.example.eta.domain.model.ContainerStep>,
    onCheck: (stepId: String, checked: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val ordered = steps.sortedBy { it.position }
    val done = ordered.count { it.checkedAt != null }
    // Routine-Modus: the ticked ones, and the first still open — nothing after.
    val shown = if (fill?.routine == true) {
        val next = ordered.indexOfFirst { it.checkedAt == null }
        if (next < 0) ordered else ordered.take(next + 1)
    } else {
        ordered
    }
    EtaDialog(title = entry.item.name, onDismiss = onDismiss) {
        EtaText(
            text = "${entry.block.start.formatClock()} · ${entry.block.effectiveDuration.formatShort()}" +
                if (ordered.isNotEmpty()) " · $done von ${ordered.size} Schritten erledigt" else "",
            style = EtaTheme.typography.caption,
            color = EtaTheme.colors.textSecondary,
        )
        fill?.description?.takeIf { it.isNotBlank() }?.let {
            EtaText(text = it, style = EtaTheme.typography.body)
        }
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            shown.forEach { step ->
                val ticked = step.checkedAt != null
                key(step.id) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EtaCheckbox(checked = ticked, onCheckedChange = { onCheck(step.id, it) })
                        Spacer(Modifier.width(EtaTheme.spacing.sm))
                        EtaText(
                            text = step.name,
                            style = EtaTheme.typography.body,
                            color = if (ticked) EtaTheme.colors.textMuted else EtaTheme.colors.textPrimary,
                            textDecoration = if (ticked) TextDecoration.LineThrough else null,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (shown.size < ordered.size) {
                EtaText(
                    text = "Schritt ${shown.size} von ${ordered.size}",
                    style = EtaTheme.typography.caption,
                    color = EtaTheme.colors.textMuted,
                )
            }
        }
        EtaButton(text = "Schließen", style = EtaButtonStyle.Secondary, onClick = onDismiss)
    }
}
