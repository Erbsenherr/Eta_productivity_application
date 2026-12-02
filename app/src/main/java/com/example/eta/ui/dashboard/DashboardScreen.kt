package com.example.eta.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.eta.data.local.BlockWithItem
import com.example.eta.domain.planning.minuteOfDay
import com.example.eta.domain.planning.nowAndNext
import com.example.eta.domain.planning.sleepPrompts
import com.example.eta.domain.model.ContainerKind
import com.example.eta.domain.model.ItemRole
import com.example.eta.domain.planning.timerWasUsed
import com.example.eta.domain.planning.timerDone
import com.example.eta.domain.planning.timerElapsed
import com.example.eta.ui.components.ConfirmDialog
import com.example.eta.ui.components.EtaDialog
import com.example.eta.ui.components.LocalEtaClock
import com.example.eta.ui.components.LocalPointsVisible
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import com.example.eta.ui.rules.ConsequenceBox
import com.example.eta.ui.rules.RulesViewModel
import com.example.eta.ui.rules.WatchReminderBox
import com.example.eta.ui.components.LocalFeatures
import com.example.eta.ui.components.rememberFold
import com.example.eta.ui.components.tutorialSpot
import com.example.eta.domain.tutorial.TutorialSpot
import com.example.eta.ui.components.EtaButton
import com.example.eta.ui.components.EtaButtonStyle
import com.example.eta.ui.components.EtaScreen
import com.example.eta.ui.components.EtaSurface
import com.example.eta.ui.components.EtaText
import com.example.eta.ui.format.formatClock
import com.example.eta.ui.planner.BlockEditDialog
import com.example.eta.ui.planner.blockConflict
import com.example.eta.ui.planner.DayPlannerViewModel
import com.example.eta.ui.subtasks.foldCandidatesExcept
import com.example.eta.ui.format.formatLong
import com.example.eta.ui.quickadd.QuickAddPanel
import com.example.eta.ui.quickadd.QuickAddViewModel
import com.example.eta.ui.theme.EtaTheme
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The dashboard's own tabs, across the top.
 *
 * Tapped, not swiped: on "Woche" a swipe turns the weekdays, and a screen where
 * the same gesture means two things depending on where the thumb starts is one
 * that gets it wrong half the time. Today and tomorrow used to be two pages of
 * a pager; they are tabs like the third now.
 */
private enum class DashboardPage(val label: String) {
    TODAY("Heute"),
    TOMORROW("Morgen"),
    WEEK("Woche"),
}

/**
 * The app's home screen: today, tomorrow and the week, each under its tab.
 */
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    quickAddViewModel: QuickAddViewModel,
    modifier: Modifier = Modifier,
    /**
     * Today's planner, for the "Bearbeiten" window a long press in "Heute
     * anstehend" opens. The same view model the "Heute umplanen" flow uses, so
     * an edit made here is the edit made there — one implementation, not two.
     */
    plannerViewModel: DayPlannerViewModel? = null,
    onPlanTomorrow: () -> Unit = {},
    onReplanToday: () -> Unit = {},
    onPlanWeek: () -> Unit = {},
    onCloseDay: () -> Unit = {},
    /**
     * The "Woche" page. Null leaves the tab out altogether — the tutorial's
     * dashboard has none, there being nothing in its script to do there.
     */
    weekPage: (@Composable () -> Unit)? = null,
    /** Step 57: the Regelwerk's red box and morning reminder; null while it is off. */
    rulesViewModel: RulesViewModel? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val editFeedback by viewModel.blockEditFeedback.collectAsStateWithLifecycle()
    val now = rememberTickingNow()

    val pages = DashboardPage.entries.filter { it != DashboardPage.WEEK || weekPage != null }
    var pageName by rememberSaveable { mutableStateOf(DashboardPage.TODAY.name) }
    val page = pages.firstOrNull { it.name == pageName } ?: DashboardPage.TODAY

    EtaScreen(modifier = modifier, bottomInset = false) {
        Column(Modifier.fillMaxSize()) {
            DashboardTabs(pages = pages, selected = page, onSelect = { pageName = it.name })

            Box(Modifier.weight(1f)) {
                when (page) {
                    DashboardPage.TODAY -> TodayPage(
                        state = state,
                        editFeedback = editFeedback,
                        now = now,
                        viewModel = viewModel,
                        quickAddViewModel = quickAddViewModel,
                        plannerViewModel = plannerViewModel,
                        onCloseDay = onCloseDay,
                        onPlanTomorrow = onPlanTomorrow,
                        onReplanToday = onReplanToday,
                        rulesViewModel = rulesViewModel,
                    )

                    DashboardPage.TOMORROW -> TomorrowPage(state, onPlanTomorrow, onPlanWeek)
                    DashboardPage.WEEK -> weekPage?.invoke()
                }
            }
        }
    }
}

/**
 * Heute · Morgen · Woche, in the shape of the bar at the bottom of the screen:
 * the label and a short accent mark, the chosen one in the accent colour. Three
 * equal parts rather than a scrolling row — three short words always fit.
 */
@Composable
private fun DashboardTabs(
    pages: List<DashboardPage>,
    selected: DashboardPage,
    onSelect: (DashboardPage) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(EtaTheme.colors.surface),
        ) {
            pages.forEach { page ->
                val chosen = page == selected
                val interactionSource = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = { onSelect(page) },
                        )
                        .padding(vertical = EtaTheme.spacing.sm),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EtaText(
                        text = page.label,
                        style = if (chosen) EtaTheme.typography.label else EtaTheme.typography.caption,
                        color = if (chosen) EtaTheme.colors.accent else EtaTheme.colors.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(EtaTheme.spacing.xs))
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .height(3.dp)
                            .background(
                                color = if (chosen) EtaTheme.colors.accent else EtaTheme.colors.surface,
                                shape = EtaTheme.shapes.pill,
                            ),
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(EtaTheme.colors.border),
        )
    }
}

@Composable
private fun TodayPage(
    state: DashboardUiState,
    editFeedback: BlockEditFeedback?,
    now: Instant,
    viewModel: DashboardViewModel,
    quickAddViewModel: QuickAddViewModel,
    plannerViewModel: DayPlannerViewModel?,
    onCloseDay: () -> Unit,
    onPlanTomorrow: () -> Unit,
    onReplanToday: () -> Unit,
    rulesViewModel: RulesViewModel? = null,
) {
    // Held as an id and resolved against the list as it is now: the row may
    // have been ticked off or called off while the dialog stood open.
    var editingId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(EtaTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.lg),
    ) {
        PageHeader(title = "Heute", subtitle = state.today.formatLong())

        // Step 57: a rule broken today, in red — and in the morning, the rules
        // of the last two weeks to keep in mind, until noon or until thanked.
        if (rulesViewModel != null) {
            val rulebook by rulesViewModel.state.collectAsStateWithLifecycle()
            ConsequenceBox(active = rulebook.today, onWithdraw = rulesViewModel::withdraw)
            val prefs = LocalContext.current.getSharedPreferences("rules", Context.MODE_PRIVATE)
            val todayKey = state.today.toString()
            var reminded by remember(todayKey) {
                mutableStateOf(prefs.getString(REMINDED_KEY, null) == todayKey)
            }
            val morning = now.toLocalDateTime(TimeZone.currentSystemDefault()).hour < REMINDER_UNTIL_HOUR
            if (!reminded && morning) {
                WatchReminderBox(
                    rules = rulebook.toWatch,
                    onDismiss = {
                        prefs.edit().putString(REMINDED_KEY, todayKey).apply()
                        reminded = true
                    },
                )
            }
        }

        // First of all, because two things at the same time is the one thing on
        // this screen that cannot wait until the evening to be noticed.
        ConflictBox(
            conflicts = state.conflicts,
            today = state.today,
            onIgnore = viewModel::dismissConflict,
            onResolve = { date ->
                // The planner of the day in question is the "bearbeiten" screen
                // for a block: it is the one place a block can be moved, shortened
                // or called off.
                if (date == state.today) onReplanToday() else onPlanTomorrow()
            },
        )

        CriticalBox(critical = state.critical)

        // Getting up and going to bed: worked out against the ticking clock, so
        // a window opens and closes at its minute.
        val sleepCheck by viewModel.sleepCheck.collectAsStateWithLifecycle()
        // The morning routine ticked off in full ends "Guten Morgen!" (step 48).
        val morningDone = state.todayBlocks.any { entry ->
            entry.item.role == ItemRole.MORNING && (
                entry.block.isCompleted || state.subtasks[entry.item.id].orEmpty().let { steps ->
                    steps.isNotEmpty() && steps.all { it.id in state.checked[entry.block.id].orEmpty() }
                }
                )
        }
        val sleep = sleepCheck?.let { check ->
            remember(check, now.epochSeconds / 60, morningDone) {
                sleepPrompts(
                    setup = check.setup,
                    overrides = check.overrides,
                    logs = check.logs,
                    now = now.toLocalDateTime(TimeZone.currentSystemDefault()),
                    morningDone = morningDone,
                )
            }
        }
        if (sleep != null) {
            SleepCatchUpBoxes(
                prompts = sleep,
                onWake = viewModel::recordWake,
                onBed = viewModel::recordBed,
            )
        }

        // Recomputed as the clock ticks, so "gerade" stays true without a refresh.
        val nowAndNext = remember(now, state.todayBlocks) {
            nowAndNext(state.todayBlocks, now.toLocalDateTime(TimeZone.currentSystemDefault()).time.minuteOfDay())
        }
        val minuteOfDay = now.toLocalDateTime(TimeZone.currentSystemDefault()).time.minuteOfDay()

        // Long press on either page: the pomodoro switch for that block.
        var pomodoroFor by remember { mutableStateOf<Pair<BlockWithItem, Boolean>?>(null) }

        var confirming by remember { mutableStateOf<BlockWithItem?>(null) }
        // A routine ticked in "Heute anstehend" with steps still open, by block id.
        var routineTickId by remember { mutableStateOf<String?>(null) }
        // A routine opened by a tap on its name (step 53), by block id.
        var routineShownId by remember { mutableStateOf<String?>(null) }
        val containerFills by viewModel.containerFills.collectAsStateWithLifecycle()
        val containerSteps by viewModel.containerSteps.collectAsStateWithLifecycle()
        val routineIds = state.todayBlocks
            .filter { it.item.routineMode && state.subtasks[it.item.id].orEmpty().isNotEmpty() }
            .mapTo(mutableSetOf()) { it.block.id } +
            // Step 60: a "Frei" container opens what it was filled with.
            state.todayBlocks
                .filter { it.item.containerKind == ContainerKind.FREE && it.block.id in containerFills }
                .map { it.block.id }
        routineShownId?.let { id ->
            val entry = state.todayBlocks.firstOrNull { it.block.id == id }
            if (entry == null) {
                routineShownId = null
            } else if (entry.item.containerKind != null) {
                ContainerDetailDialog(
                    entry = entry,
                    fill = containerFills[id],
                    steps = containerSteps[id].orEmpty(),
                    onCheck = viewModel::setContainerStepChecked,
                    onDismiss = { routineShownId = null },
                )
            } else {
                RoutineDetailDialog(
                    entry = entry,
                    steps = state.subtasks[entry.item.id].orEmpty(),
                    checkedIds = state.checked[id].orEmpty(),
                    checkTimes = state.checkTimes[id].orEmpty(),
                    onCheck = { subtaskId, on -> viewModel.setSubtaskChecked(id, subtaskId, on) },
                    onDismiss = { routineShownId = null },
                )
            }
        }
        val followUp by viewModel.followUp.collectAsStateWithLifecycle()

        // Timer-Tasks: the buttons under them, and the three things they can
        // lead to. The tick is held as an id, like every dialog about a row.
        // "Vorzeitig beenden" (step 55), from the button or from a tick.
        var earlyEndingId by remember { mutableStateOf<String?>(null) }
        earlyEndingId?.let { id ->
            val entry = state.todayBlocks.firstOrNull { it.block.id == id && it.block.isOpen }
            if (entry == null) {
                earlyEndingId = null
            } else {
                EarlyEndDialog(
                    entry = entry,
                    counted = entry.block.timerElapsed(now),
                    onDismiss = { earlyEndingId = null },
                    onConfirm = {
                        viewModel.endTimer(id, early = true)
                        earlyEndingId = null
                    },
                )
            }
        }
        val timerActions = TimerActions(
            now = now,
            onStart = viewModel::startTimer,
            onPause = viewModel::pauseTimer,
            onResume = viewModel::resumeTimer,
            onEnd = { viewModel.endTimer(it) },
            onEndEarly = { earlyEndingId = it },
        )
        var tickingTimerId by remember { mutableStateOf<String?>(null) }

        // The stopwatch (step 56): explained the first time, then asked from when.
        // Only where its times can be read — the Statistiken tab.
        val runningStopwatches by viewModel.stopwatches.collectAsStateWithLifecycle()
        val stopwatchExplained = rememberFold("hint.stopwatch")
        var stopwatchFor by remember { mutableStateOf<String?>(null) }
        var explainingStopwatch by remember { mutableStateOf(false) }
        val stopwatchActions = StopwatchActions(
            now = now,
            running = runningStopwatches,
            onRequest = { entry ->
                stopwatchFor = entry.block.id
                explainingStopwatch = !stopwatchExplained.open
            },
            onPause = viewModel::pauseStopwatch,
            onResume = viewModel::resumeStopwatch,
            onEnd = viewModel::endStopwatch,
        ).takeIf { viewModel.hasStopwatch && LocalFeatures.current.statistics }
        stopwatchFor?.let { id ->
            val entry = state.todayBlocks.firstOrNull { it.block.id == id }
            when {
                entry == null -> stopwatchFor = null
                explainingStopwatch -> StopwatchExplainDialog(
                    onDismiss = {
                        explainingStopwatch = false
                        stopwatchFor = null
                    },
                    onUnderstood = {
                        if (!stopwatchExplained.open) stopwatchExplained.toggle()
                        explainingStopwatch = false
                    },
                )
                else -> StopwatchStartDialog(
                    entry = entry,
                    now = now,
                    onDismiss = { stopwatchFor = null },
                    onStart = { fromPlan ->
                        viewModel.startStopwatch(entry, fromPlan)
                        stopwatchFor = null
                    },
                )
            }
        }
        val timerOverflow by viewModel.timerOverflow.collectAsStateWithLifecycle()
        val timerResult by viewModel.timerResult.collectAsStateWithLifecycle()

        tickingTimerId?.let { id ->
            val entry = state.todayBlocks.firstOrNull { it.block.id == id && it.block.isOpen }
            if (entry == null) {
                tickingTimerId = null
            } else {
                TimerTickDialog(
                    entry = entry,
                    onDismiss = { tickingTimerId = null },
                    onConfirm = { worked, early ->
                        viewModel.completeTimerByHand(id, worked, early)
                        tickingTimerId = null
                    },
                )
            }
        }
        timerOverflow?.let { prompt ->
            TimerOverflowDialog(
                prompt = prompt,
                onShorten = { viewModel.answerTimerOverflow(shorten = true) },
                onExtend = { viewModel.answerTimerOverflow(shorten = false) },
                onDismiss = viewModel::dismissTimerOverflow,
            )
        }
        timerResult?.let { TimerResultDialog(result = it, onDismiss = viewModel::dismissTimerResult) }

        NowBox(
            modifier = Modifier.tutorialSpot(TutorialSpot.NOW),
            current = nowAndNext.current,
            next = nowAndNext.next,
            minuteOfDay = minuteOfDay,
            onLongPress = { entry, running -> pomodoroFor = entry to running },
            subtasks = state.subtasks,
            checked = state.checked,
            checkTimes = state.checkTimes,
            onCheckSubtask = viewModel::setSubtaskChecked,
            onConfirm = { confirming = it },
            onOpenRoutine = { routineShownId = it },
            onPullForward = viewModel::offerPullForward,
            stopwatch = stopwatchActions,
            timer = timerActions,
            stepTimers = state.stepTimers,
            stepTimer = StepTimerActions(
                onStart = viewModel::startStepTimer,
                onPause = viewModel::pauseStepTimer,
                onResume = viewModel::resumeStepTimer,
                onEnd = viewModel::endStepTimer,
            ),
            greeting = when {
                sleep?.morning == true -> "Guten Morgen!"
                sleep?.eveningOf != null -> "Gute Nacht!"
                else -> null
            },
            greetingContent = sleep?.takeIf { it.morning || it.eveningOf != null }?.let { prompts ->
                {
                    SleepGreeting(
                        prompts = prompts,
                        onWake = viewModel::recordWake,
                        onBed = viewModel::recordBed,
                    )
                }
            },
        )

        // Asked by the screen rather than inside the box: what is being agreed to is
        // that the task counts as done, points and all, and a button that did that
        // on one tap would be one slip away from a wrong day.
        val pointsVisible = LocalPointsVisible.current
        confirming?.let { entry ->
            val steps = state.subtasks[entry.item.id].orEmpty()
            val open = steps.count { it.id !in state.checked[entry.block.id].orEmpty() }
            ConfirmDialog(
                title = "Als erledigt abhaken?",
                message = buildString {
                    append("»")
                    append(entry.item.name)
                    append("« gilt damit als erledigt.")
                    if (open > 0) {
                        append(" ")
                        append(
                            if (open == 1) {
                                "Ein Schritt ist noch offen — der Abendrückblick fragt danach."
                            } else {
                                "$open Schritte sind noch offen — der Abendrückblick fragt danach."
                            },
                        )
                    }
                    if (pointsVisible) append(" Punkte werden erst am Abend verbucht.")
                },
                confirm = "Erledigt",
                onDismiss = { confirming = null },
                onConfirm = {
                    viewModel.toggleCompleted(entry)
                    confirming = null
                },
            )
        }

        routineTickId?.let { id ->
            val entry = state.todayBlocks.firstOrNull { it.block.id == id && it.block.isOpen }
            if (entry == null) {
                routineTickId = null
            } else {
                RoutineTickDialog(
                    name = entry.item.name,
                    onDismiss = { routineTickId = null },
                    onAnswer = { all ->
                        viewModel.completeRoutine(entry, allSteps = all)
                        routineTickId = null
                    },
                )
            }
        }

        // What to do with the time that just came free. Only put where the tick was
        // about now — see `askFollowUp`.
        followUp?.let { question ->
            FollowUpDialog(
                question = question,
                onBilledInFull = viewModel::setBilledInFull,
                onKeepPlan = viewModel::dismissFollowUp,
                onPullForward = { viewModel.pullNextForward(withBreak = false) },
                onBreakThenPull = { viewModel.pullNextForward(withBreak = true) },
            )
        }

        pomodoroFor?.let { (entry, running) ->
            // The freshest copy of the block, so the dialog offers "Ausschalten"
            // the moment the rhythm is on rather than after the next recomposition.
            val fresh = state.todayBlocks.firstOrNull { it.block.id == entry.block.id } ?: entry
            PomodoroDialog(
                entry = fresh,
                running = running,
                onDismiss = { pomodoroFor = null },
                onSetUp = { work, pause ->
                    viewModel.setPomodoro(fresh.block.id, work, pause, fromNow = running)
                    pomodoroFor = null
                },
                onSwitchOff = {
                    viewModel.clearPomodoro(fresh.block.id)
                    pomodoroFor = null
                },
            )
        }

        // Long press on the account: booking a correction by hand.
        var bookingPoints by remember { mutableStateOf(false) }

        // Out of sight with the points system — and the correction by hand with
        // it, since the long press that opens it is on this box.
        if (pointsVisible) {
            PointsBox(
                modifier = Modifier.tutorialSpot(TutorialSpot.POINTS),
                balance = state.balance,
                pendingHarvest = state.pendingHarvest,
                plannedYield = state.plannedYield,
                crowned = state.crowned,
                onLongPress = { bookingPoints = true },
            )
        }

        if (bookingPoints && pointsVisible) {
            ManualPointsDialog(
                balance = state.balance,
                onDismiss = { bookingPoints = false },
                onBook = { amount, note ->
                    viewModel.adjustPoints(amount, note)
                    bookingPoints = false
                },
            )
        }

        // Owed, it belongs where the eye lands. Before the planning time it is a
        // countdown rather than a demand, and the user asked for it to move out
        // of the way of the boxes that are about right now — so the same box is
        // drawn at the bottom instead. One call site, two places, rather than
        // two boxes that could drift apart.
        val phaseOwed = state.phase?.isOwed(now.toLocalDateTime(TimeZone.currentSystemDefault()))
        if (phaseOwed == true) {
            state.phase?.let { phase ->
                PhaseBox(
                    modifier = Modifier.tutorialSpot(TutorialSpot.PHASE),
                    phase = phase,
                    streak = state.streak,
                    // Off the ticking clock, so the box lights up at the minute itself.
                    owed = true,
                    onCloseDay = onCloseDay,
                    onPlanTomorrow = onPlanTomorrow,
                )
            }
        }

        // Between the account and the Quick-Add box, and only while something is
        // actually running out: a deadline is the one thing on this screen with a
        // clock of its own, and an empty box saying so every day would be a
        // permanent reminder that there is nothing to remind anyone of.
        if (state.deadlines.isNotEmpty()) {
            DeadlinesBox(deadlines = state.deadlines, now = now)
        }

        QuickAddPanel(
            viewModel = quickAddViewModel,
            modifier = Modifier.tutorialSpot(TutorialSpot.QUICK_ADD),
        )

        TasksBox(
            modifier = Modifier.tutorialSpot(TutorialSpot.TODAY_TASKS),
            title = "Heute anstehend",
            blocks = state.todayBlocks,
            foldKey = "today.tasks",
            onToggle = { entry ->
                // A Timer-Task is not simply ticked off: with its timer started
                // the tick is "Ende", and without it the screen asks first.
                val openSteps = state.subtasks[entry.item.id].orEmpty()
                    .any { it.id !in state.checked[entry.block.id].orEmpty() }
                when {
                    entry.item.routineMode && entry.block.isOpen && openSteps ->
                        routineTickId = entry.block.id
                    !entry.item.timerTask || !entry.block.isOpen -> viewModel.toggleCompleted(entry)
                    // Short of its time, ticking it is ending it early — asked.
                    entry.block.timerWasUsed && !entry.block.timerDone(now) ->
                        earlyEndingId = entry.block.id
                    entry.block.timerWasUsed -> viewModel.endTimer(entry.block.id)
                    else -> tickingTimerId = entry.block.id
                }
            },
            timer = timerActions,
            onDurationChange = { entry, duration ->
                viewModel.setActualDuration(entry.block, duration)
            },
            onStartChange = viewModel::setStart,
            onUncancel = viewModel::uncancel,
            onEdit = plannerViewModel?.let { { id: String -> editingId = id } },
            routineIds = routineIds,
            onOpenRoutine = { routineShownId = it },
        )

        // Small corrections happen in the list above. This is the way to the
        // planner itself, for the day already under way — cancelling something,
        // moving it by more than a nudge, or adding what was not foreseen.
        EtaButton(
            text = "Heute umplanen",
            style = EtaButtonStyle.Secondary,
            onClick = onReplanToday,
        )

        BlockEditFeedbackLine(editFeedback, viewModel::dismissBlockEditFeedback)

        // Not yet owed: last, under everything about the day being lived. Closing
        // the day early is still one tap away, it simply no longer sits between
        // the account and today's tasks.
        if (phaseOwed == false) {
            state.phase?.let { phase ->
                PhaseBox(
                    modifier = Modifier.tutorialSpot(TutorialSpot.PHASE),
                    phase = phase,
                    streak = state.streak,
                    owed = false,
                    onCloseDay = onCloseDay,
                    onPlanTomorrow = onPlanTomorrow,
                )
            }
        }

        Spacer(Modifier.size(EtaTheme.spacing.xl))
    }

    if (plannerViewModel != null) {
        state.todayBlocks
            .firstOrNull { it.block.id == editingId && it.block.isOpen }
            ?.let { entry ->
                TodayBlockEditor(entry, plannerViewModel, onDone = { editingId = null })
            }
    }
}

/**
 * The planner's own edit dialog, opened from "Heute anstehend".
 *
 * Everything it does goes through [plannerViewModel], exactly as it does on the
 * planner screen; this only decides which block it is about.
 */
@Composable
private fun TodayBlockEditor(
    entry: BlockWithItem,
    plannerViewModel: DayPlannerViewModel,
    onDone: () -> Unit,
) {
    val planner by plannerViewModel.uiState.collectAsStateWithLifecycle()

    BlockEditDialog(
        entry = entry,
        subtasks = planner.subtasks[entry.item.id].orEmpty(),
        foldCandidates = planner.foldable.foldCandidatesExcept(entry.item.id),
        onSubtasks = { plannerViewModel.saveSubtasks(entry.block.id, it) },
        onDismiss = onDone,
        onSave = { n, cat, start, dur, bNote, iNote, travel, back, pause, sound, rate, flex ->
            plannerViewModel.edit(
                entry, n, cat, start, dur, bNote, iNote, travel, back, pause, sound, rate, flex,
            )
            onDone()
        },
        onRemove = {
            plannerViewModel.remove(entry)
            onDone()
        },
        onCancelBlock = {
            plannerViewModel.cancel(entry)
            onDone()
        },
        onCancelExcused = {
            plannerViewModel.cancel(entry, forceMajeure = true)
            onDone()
        },
        onCopyToWeek = {
            plannerViewModel.copyToWeek(entry)
            onDone()
        },
        // This list is today's, and today's plan is a promise already made.
        cancellationCosts = true,
        // Only once the planner holds this day: its rows are what the help reads.
        conflict = planner.blocks.takeIf { planner.date == entry.block.date }
            ?.let { blockConflict(entry, it) },
        conflictBlocks = planner.blocks,
        onResolveNextFree = {
            plannerViewModel.resolveToNextFree(entry.block.id)
            onDone()
        },
        onResolveOverwrite = {
            plannerViewModel.resolveOverwriting(entry.block.id)
            onDone()
        },
    )
}

@Composable
private fun TomorrowPage(
    state: DashboardUiState,
    onPlanTomorrow: () -> Unit,
    onPlanWeek: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(EtaTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.lg),
    ) {
        PageHeader(title = "Morgen", subtitle = state.tomorrow.formatLong())

        TasksBox(
            title = "Morgen anstehend",
            blocks = state.tomorrowBlocks,
            emptyHint = "Für morgen ist noch nichts geplant.",
        )

        // Until the planning alarms exist, these are the ways into the two phases.
        Row(horizontalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            EtaButton(text = "Morgen planen", onClick = onPlanTomorrow)
            EtaButton(
                text = "Woche planen",
                style = EtaButtonStyle.Secondary,
                onClick = onPlanWeek,
            )
        }

        Spacer(Modifier.size(EtaTheme.spacing.xl))
    }
}

@Composable
private fun PageHeader(title: String, subtitle: String) {
    Column {
        EtaText(text = title, style = EtaTheme.typography.display)
        EtaText(
            text = subtitle,
            style = EtaTheme.typography.body,
            color = EtaTheme.colors.textSecondary,
        )
    }
}

/** What a start-time correction did, when it could not do exactly as asked. */
@Composable
private fun BlockEditFeedbackLine(
    feedback: BlockEditFeedback?,
    onDismiss: () -> Unit,
) {
    if (feedback == null) return

    EtaSurface(
        modifier = Modifier.fillMaxWidth(),
        borderColor = EtaTheme.colors.warning,
        contentPadding = EtaTheme.spacing.md,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EtaText(
                text = when (feedback) {
                    is BlockEditFeedback.SlotTaken ->
                        "»${feedback.name}« lässt sich nicht mehr einplanen — die Zeit " +
                            "ist inzwischen anderweitig verplant."

                    is BlockEditFeedback.Uncancelled ->
                        "»${feedback.name}« steht wieder im Plan."

                    is BlockEditFeedback.Moved ->
                        "»${feedback.name}« lag dort nicht frei — jetzt um ${feedback.to.formatClock()}."

                    is BlockEditFeedback.NoRoom ->
                        "»${feedback.name}« passt heute nirgends mehr hin."

                    is BlockEditFeedback.Overlapping ->
                        "»${feedback.name}« ist verschoben, überschneidet sich dort aber " +
                            "mit etwas anderem — siehe »Überschneidung«."
                },
                style = EtaTheme.typography.caption,
                color = EtaTheme.colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            EtaButton(text = "OK", style = EtaButtonStyle.Secondary, onClick = onDismiss)
        }
    }
}

/**
 * A clock that advances once a second, so deadline countdowns tick.
 * Only recomposes what reads it.
 */
@Composable
private fun rememberTickingNow(): Instant {
    // The tutorial's simulated day brings a clock of its own.
    val clock = LocalEtaClock.current
    var now by remember(clock) { mutableStateOf(clock.now()) }
    LaunchedEffect(clock) {
        while (true) {
            delay(1_000)
            now = clock.now()
        }
    }
    return now
}

/**
 * A routine ticked off in "Heute anstehend" while steps of it are still open
 * (step 52): do the steps count as done too? "Ja" bills the whole routine,
 * "Nur die Routine" leaves the steps to the evening, as a tick always did.
 */
@Composable
private fun RoutineTickDialog(
    name: String,
    onDismiss: () -> Unit,
    onAnswer: (allSteps: Boolean) -> Unit,
) {
    EtaDialog(title = "Ganze Routine erledigt?", onDismiss = onDismiss) {
        EtaText(
            text = "Gilt das Abhaken von »$name« für alle Schritte? Bei »Ja« werden alle " +
                "noch offenen Schritte mit abgehakt, und die Routine zählt voll.",
            style = EtaTheme.typography.body,
            color = EtaTheme.colors.textSecondary,
        )
        EtaButton(text = "Ja, alle Schritte", modifier = Modifier.fillMaxWidth(), onClick = { onAnswer(true) })
        EtaButton(
            text = "Nur die Routine",
            style = EtaButtonStyle.Secondary,
            modifier = Modifier.fillMaxWidth(),
            onClick = { onAnswer(false) },
        )
        EtaButton(text = "Abbrechen", style = EtaButtonStyle.Secondary, onClick = onDismiss)
    }
}

/** The morning's reminder of the rules to mind (step 57) stands until this hour. */
private const val REMINDER_UNTIL_HOUR = 12

/** The day the reminder was last thanked for, in the "rules" preferences. */
private const val REMINDED_KEY = "reminded"
