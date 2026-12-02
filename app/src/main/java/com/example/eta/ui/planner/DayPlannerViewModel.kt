package com.example.eta.ui.planner

import com.example.eta.data.repository.ContainerRepository
import com.example.eta.data.repository.FreeFilling
import com.example.eta.domain.model.ContainerFill
import com.example.eta.domain.model.ContainerKind
import com.example.eta.domain.model.ContainerStep
import com.example.eta.domain.planning.containerRemaining
import com.example.eta.domain.planning.isContainer
import kotlinx.coroutines.flow.flowOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.eta.data.local.BlockWithItem
import com.example.eta.data.repository.AddItemResult
import com.example.eta.alarm.WakeAlarmCoordinator
import com.example.eta.data.repository.ItemRepository
import com.example.eta.data.repository.NightService
import com.example.eta.data.repository.PlanRepository
import com.example.eta.data.repository.PointsRepository
import com.example.eta.data.repository.ScheduleMaintenance
import com.example.eta.data.repository.GroupAnswers
import com.example.eta.data.repository.SubtaskGroupService
import com.example.eta.data.repository.SubtaskRepository
import com.example.eta.data.repository.SetupRepository
import com.example.eta.data.repository.WeekPlanningService
import com.example.eta.domain.model.BlockOrigin
import com.example.eta.domain.model.Category
import com.example.eta.domain.model.DayPlan
import com.example.eta.domain.model.Item
import com.example.eta.domain.model.NightOverride
import com.example.eta.domain.model.ItemRole
import com.example.eta.domain.model.ItemType
import com.example.eta.domain.model.PlannedBlock
import com.example.eta.domain.model.Priority
import com.example.eta.domain.model.Stage
import com.example.eta.domain.model.Subtask
import com.example.eta.domain.model.stampedWith
import com.example.eta.domain.model.withExtras
import com.example.eta.domain.planning.BreakFindings
import com.example.eta.domain.planning.PlacementSpan
import com.example.eta.domain.planning.PlanRelief
import com.example.eta.domain.planning.PLAN_UNDO_DEPTH
import com.example.eta.domain.planning.PlanSnapshot
import com.example.eta.domain.planning.planRestore
import com.example.eta.domain.planning.collisions
import com.example.eta.domain.planning.fittedSpan
import com.example.eta.domain.planning.planRelief
import com.example.eta.domain.planning.MINUTES_PER_DAY
import com.example.eta.domain.planning.PlannerWarning
import com.example.eta.domain.planning.checkBreaks
import com.example.eta.domain.planning.canPlace
import com.example.eta.domain.planning.coveringMinute
import com.example.eta.domain.planning.firstFreeStart
import com.example.eta.domain.planning.fitsSomewhere
import com.example.eta.domain.planning.minuteToLocalTime
import com.example.eta.domain.planning.priorityTier
import com.example.eta.domain.planning.sleepStretches
import com.example.eta.domain.planning.snapToGrid
import com.example.eta.domain.planning.startMinute
import com.example.eta.domain.planning.claimsItsSlot
import com.example.eta.domain.planning.occupiesTime
import com.example.eta.domain.planning.standing
import com.example.eta.domain.reevaluation.isOneOffBreak
import com.example.eta.domain.reevaluation.returnedToCollection
import com.example.eta.domain.reward.CUSTOM_EARN_POINTS_PER_HOUR
import com.example.eta.domain.reward.CUSTOM_SPEND_POINTS_PER_HOUR
import com.example.eta.domain.reward.plannedYield
import com.example.eta.domain.setup.UserSetup
import com.example.eta.ui.attributes.TodoAttributes
import com.example.eta.ui.subtasks.SubtaskSetting
import com.example.eta.ui.subtasks.addedDuration
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn

/**
 * Which day the planner is on.
 *
 * [TOMORROW] is the planning phase proper. [TODAY] is the same screen turned on
 * the day already running, so an event can be called off, moved or added once it
 * turns out the evening's plan was wrong. The two differ in their date and in
 * what confirmation means — see [PlannerUiState.isToday].
 */
enum class PlannerDay { TODAY, TOMORROW }

/**
 * The two points entries a box on the day can become.
 *
 * They were chambers of a second revolver until step 41, with a neutral
 * "Social" beside them; now they are the two answers behind "Custom", and an
 * hour that neither earns nor costs is one of these with its rate set to 0.
 */
enum class SpendKind(val label: String, val pointsPerHour: Double) {
    CUSTOM_EARN("Custom Earn", CUSTOM_EARN_POINTS_PER_HOUR),
    CUSTOM_SPEND("Custom Spend", CUSTOM_SPEND_POINTS_PER_HOUR),
}

data class PlannerUiState(
    val date: LocalDate,
    /** What still stands on the day, and what a placement has to work around. */
    val blocks: List<BlockWithItem> = emptyList(),
    /**
     * Finished blocks: drawn as a green stretch rather than as a block.
     *
     * They have released their slot — something else can be planned into it — and
     * leaving it empty costs nothing, because the settlement still counts the
     * hours a completed block carried. See `claimsItsSlot`.
     */
    val freed: List<BlockWithItem> = emptyList(),
    /** The week's ToDos of the highest outstanding priority — what the revolver holds. */
    val revolver: List<Item> = emptyList(),
    val revolverPriority: Priority? = null,
    /** Priorities being held back below the one on offer. */
    val lockedPriorities: Int = 0,
    /** Higher priorities passed by themselves, nothing of them fitting the day. */
    val passedPriorities: Int = 0,
    /** Whether "Überspringen" is offered — the Flexibilität setting. */
    val canSkipPriority: Boolean = false,
    /** Whether tiers have been waved past by hand, so there is a way back to offer. */
    val prioritySkipped: Boolean = false,
    /**
     * Whether a ToDo may be made on the spot by holding an empty stretch.
     *
     * Not while the week list still holds something that could go on this day
     * instead — unless the Flexibilität setting says otherwise. "Could go" is
     * the same test the priority gate applies: a card that fits nowhere on the
     * day is not one that is being dodged.
     */
    val canCreateTodo: Boolean = true,
    /**
     * The standing answers and the nights changed for one date — what the
     * window behind a long press on the shaded night is drawn from.
     */
    val setup: UserSetup? = null,
    val nightOverrides: Map<LocalDate, NightOverride> = emptyMap(),
    /** What the Pausenchecker found, or null while it is switched off. */
    val breaks: BreakFindings? = null,
    /** The warnings waved away for this day. */
    val dismissedWarnings: Set<PlannerWarning> = emptySet(),
    /** Minutes of the day the night covers; shaded rather than drawn as blocks. */
    val sleep: List<IntRange> = emptyList(),
    val isConfirmed: Boolean = false,
    /**
     * Whether this is the day being lived rather than the one being planned.
     * A day under way is always open for editing: it was confirmed last night,
     * and honouring that would put a long press in front of every correction.
     */
    val isToday: Boolean = false,
    /** Whether the day holds any free time at all — worth saying when it does not. */
    val hasFreeTime: Boolean = true,
    /** What the day is worth once everything on it is done — the forecast. */
    val plannedYield: Double = 0.0,
    /** The steps inside each card that has any, by item id. */
    val subtasks: Map<String, List<Subtask>> = emptyMap(),
    /** Which steps this day has ticked off, by block id. */
    val checked: Map<String, Set<String>> = emptyMap(),
    /** ToDos a group can swallow as steps: the week's goals and the backlog. */
    val foldable: List<Item> = emptyList(),
    /**
     * Step 60: the day's Container-Tasks, each with what fills it — the ToDos
     * inside (which are not in [blocks]: they are drawn as the container's
     * lines), its "Frei" filling and steps.
     */
    val containers: List<ContainerState> = emptyList(),
    /** The week's ToDos a container may be filled from — the revolver's pool, ungated. */
    val containerPool: List<Item> = emptyList(),
    /** What the timeline draws inside a block: real steps, and a container's lines. */
    val drawnSteps: Map<String, List<Subtask>> = emptyMap(),
    val drawnChecked: Map<String, Set<String>> = emptyMap(),
) {
    /** Containers still to be filled — they hold tomorrow's confirmation shut. */
    val unfilled: List<ContainerState> get() = containers.filter { !it.filled && it.entry.block.isOpen }
}

/** One Container-Task occurrence in the planner (step 60). */
data class ContainerState(
    val entry: BlockWithItem,
    val kind: ContainerKind,
    val fill: ContainerFill?,
    val inside: List<BlockWithItem>,
    val steps: List<ContainerStep>,
) {
    val filled: Boolean get() = fill != null
    val remaining: Duration get() = containerRemaining(entry.block, inside.map { it.block })
}

/**
 * The reason stored for a cancellation excused by holding "Absagen" down.
 *
 * The evening's own excuse asks for a sentence; this one is given in the moment
 * and has none, so the record says how it came about instead.
 */
const val FORCE_MAJEURE_ON_THE_SPOT = "beim Absagen angegeben"

/** Told to the user after a drop, when the plan did something other than asked. */
sealed interface PlacementFeedback {
    data class Moved(val name: String, val to: LocalTime) : PlacementFeedback
    data class NoRoom(val name: String) : PlacementFeedback

    /** The Sperrliste refused this name. */
    data class Blocked(val name: String) : PlacementFeedback

    /** A card was copied into the week list to be carried on with. */
    data class CopiedToWeek(val name: String) : PlacementFeedback

    /** A card was dropped back on the revolver and is a week goal again. */
    data class ReturnedToWeek(val name: String) : PlacementFeedback

    /** A break was dropped back on the revolver, and is simply gone. */
    data class Removed(val name: String) : PlacementFeedback

    /** "Rückgängig" put the day back as it stood before the last change. */
    data object Undone : PlacementFeedback

    /** The whole day was called off at once; [count] cards were dealt with. */
    data class DayCleared(val count: Int) : PlacementFeedback

    /**
     * A group was made, but the day had no stretch long enough for it — so it
     * stands where it was and overlaps what follows.
     *
     * Said rather than refused: the merge is about the tasks, and taking the
     * answer back at the last step because the afternoon is full would be worse
     * than an overlap the Überschneidungs-Box on the dashboard reports anyway.
     */
    data class Overlapping(val name: String) : PlacementFeedback
}

/**
 * A movable block was dropped on another one, which is two questions at once:
 * group them, or just move it there as the planner always did.
 *
 * Held as **ids**. The blocks behind them are resolved wherever they are needed —
 * the screen redraws the dialog from the current state and closes it if either has
 * gone, and the write reads both rows itself. See [SubtaskGroupService].
 */
data class MergeRequest(
    val draggedId: String,
    val targetId: String,
    val toMinute: Int,
)

/**
 * Something about to be put on the day, held until it is known where and how.
 *
 * Four shapes because four things reach the day: a finished card out of the
 * revolver, and the three a box held into the day can become. All go through the
 * same placement, which is why all of them can be asked the same question — see
 * [OverlapPrompt].
 */
sealed interface PendingPlacement {
    val name: String

    /** The note for this one occurrence, if the form asked for one. */
    val note: String get() = ""

    data class FromRevolver(val item: Item) : PendingPlacement {
        override val name: String get() = item.name
    }

    data class Todo(
        override val name: String,
        val attributes: TodoAttributes,
        override val note: String,
        /** A "Termin": the same card, laid down as [BlockOrigin.APPOINTMENT] and fixed there. */
        val appointment: Boolean = false,
    ) : PendingPlacement

    data class Spend(
        val kind: SpendKind,
        override val name: String,
        val pointsPerHour: Double,
        override val note: String,
    ) : PendingPlacement

    data class Break(override val note: String) : PendingPlacement {
        override val name: String get() = "Pause"
    }
}

/**
 * A card was put where something already stands.
 *
 * Asked rather than decided. The planner used to slide the card to the next free
 * hour, or refuse it when the day had none — which is the app choosing a time
 * the user did not choose. The three answers: put it there regardless, let the
 * card give way ([fitted], null when nothing of it would be left), or let the
 * plan give way ([relief], one entry per block in its path).
 *
 * [fitted] and [relief] are what the dialog **shows**. Both are worked out again
 * from the day as it then stands when an answer is given.
 */
data class OverlapPrompt(
    val pending: PendingPlacement,
    val wanted: PlacementSpan,
    val fitted: PlacementSpan?,
    val relief: List<PlanRelief>,
)

/**
 * A block already on the day was moved onto time something else holds (step 53).
 *
 * Asked rather than slid: the planner used to put it at the next free stretch,
 * or leave it where it was when the day had none — a time the user did not
 * choose, or nothing at all. Three answers: the next free stretch ([nextFree],
 * null when the day has none), the place it was dropped on with what stands
 * there cut or cleared ([relief], as "Plan anpassen" does for a new card), or
 * neither — back to the week list where it came from one ([canReturn]),
 * otherwise where it stood.
 *
 * Held by the block's **id**; the row and both answers are worked out again
 * when one is given.
 */
data class MovePrompt(
    val blockId: String,
    val name: String,
    val wanted: PlacementSpan,
    val nextFree: Int?,
    val relief: List<PlanRelief>,
    val canReturn: Boolean,
)

/**
 * A block that already stands in a conflict, and the two ways out the edit
 * window offers for it (step 54) — the answers of [MovePrompt], for a block
 * that is not being moved but is already in the way of something.
 */
data class BlockConflict(
    val span: PlacementSpan,
    /** What is in the way, and what "Überschreiben" would make of each. */
    val relief: List<PlanRelief>,
    /** Where it fits next on the day; null when nothing does or it cannot move. */
    val nextFree: Int?,
    /** False for a standing occurrence or an import: those are not moved. */
    val movable: Boolean,
)

/**
 * Whether [entry] overlaps anything on its day, read off [blocks] — null when
 * it does not, or when it holds no time (done, called off).
 */
fun blockConflict(entry: BlockWithItem, blocks: List<BlockWithItem>): BlockConflict? {
    if (!entry.claimsItsSlot()) return null
    val block = entry.block
    val others = blocks.filter { it.block.id != block.id && it.block.date == block.date }.standing()
    val span = PlacementSpan(
        startMinute = block.startMinute(),
        duration = block.effectiveDuration,
        travelBefore = block.travelBefore,
        returnAfter = block.returnAfter,
        breakAfter = block.breakAfter,
    )
    val relief = planRelief(others, span)
    if (relief.isEmpty()) return null
    val movable = block.isMovable
    return BlockConflict(
        span = span,
        relief = relief,
        nextFree = if (!movable) {
            null
        } else {
            firstFreeStart(
                others,
                block.effectiveDuration,
                block.startMinute(),
                ignoreId = block.id,
                leadIn = block.travelBefore,
                tailOut = block.returnAfter,
                tailOutExtra = block.breakAfter,
            )
        },
        movable = movable,
    )
}

/** What becomes of a block "Plan anpassen" or "Ganzen Tag absagen" clears away. */
enum class RemovalFate { DELETED, BACK_TO_WEEK, CALLED_OFF }

/**
 * Which of the three a block gets, and it follows from what the block is: a
 * break made for this day is simply gone, a ToDo the user dragged in goes back
 * to the week list, and everything else — the standing schedule, a points entry
 * — is called off, there being no list for it to return to.
 */
fun BlockWithItem.removalFate(): RemovalFate = when {
    block.isHandPlaced && item.isOneOffBreak -> RemovalFate.DELETED
    block.isHandPlaced && item.type == ItemType.TODO -> RemovalFate.BACK_TO_WEEK
    else -> RemovalFate.CALLED_OFF
}

/** The standing answers, and what this day carries beside its blocks. */
private data class DayFrame(
    val setup: UserSetup?,
    val overrides: Map<LocalDate, NightOverride>,
    val dismissed: Set<PlannerWarning>,
)

/** The four things about one day that are always read together. */
private data class DayState(
    val blocks: List<BlockWithItem>,
    val dayPlan: DayPlan?,
    val subtasks: Map<String, List<Subtask>>,
    val checked: Map<String, Set<String>>,
    val fills: Map<String, ContainerFill> = emptyMap(),
    val steps: Map<String, List<ContainerStep>> = emptyMap(),
)

class DayPlannerViewModel(
    private val itemRepository: ItemRepository,
    private val planRepository: PlanRepository,
    private val subtaskRepository: SubtaskRepository,
    private val subtaskGroupService: SubtaskGroupService,
    setupRepository: SetupRepository,
    private val scheduleMaintenance: ScheduleMaintenance,
    private val weekPlanningService: WeekPlanningService,
    pointsRepository: PointsRepository,
    private val nightService: NightService,
    private val wakeAlarmCoordinator: WakeAlarmCoordinator,
    private val day: PlannerDay = PlannerDay.TOMORROW,
    private val clock: Clock = Clock.System,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
    /** Step 60: filling Container-Tasks; null fills none (the tutorial). */
    private val containerRepository: ContainerRepository? = null,
) : ViewModel() {

    /**
     * The day on the screen. `Planungsphase.md` plans the next one; the same
     * screen also serves today, which is how a plan can still be changed while
     * the day it describes is running.
     */
    val date: LocalDate = clock.todayIn(timeZone)
        .let { if (day == PlannerDay.TOMORROW) it.plus(DatePeriod(days = 1)) else it }

    /** The real today, for the cycle stamp a released step carries. */
    private val today: LocalDate = clock.todayIn(timeZone)

    private val _feedback = MutableStateFlow<PlacementFeedback?>(null)
    val feedback: StateFlow<PlacementFeedback?> = _feedback.asStateFlow()

    private val _overlapPrompt = MutableStateFlow<OverlapPrompt?>(null)
    val overlapPrompt: StateFlow<OverlapPrompt?> = _overlapPrompt.asStateFlow()

    private val _mergeRequest = MutableStateFlow<MergeRequest?>(null)
    val mergeRequest: StateFlow<MergeRequest?> = _mergeRequest.asStateFlow()

    private val _movePrompt = MutableStateFlow<MovePrompt?>(null)
    val movePrompt: StateFlow<MovePrompt?> = _movePrompt.asStateFlow()

    /**
     * The day as it stood before each change, newest last — "Rückgängig"
     * (step 53). In memory: leaving the planner and coming back is a new
     * sitting, and a change from yesterday is not one to take back by a tap.
     */
    private val undoStack = MutableStateFlow<List<PlanSnapshot>>(emptyList())
    val canUndo: StateFlow<Boolean> = undoStack
        .map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** One change at a time, so a snapshot is never taken in the middle of another. */
    private val writes = Mutex()

    init {
        // The phase materializes what it is about to plan. Idempotent, so opening
        // the planner twice costs nothing.
        viewModelScope.launch { scheduleMaintenance.topUpUntil(date) }
    }

    /**
     * How many priority tiers the user has stepped past (step 60: always, both
     * ways), and whether this sitting has already said "höhere Gewalt" for it.
     */
    private val skippedTiers = MutableStateFlow(TierChoice())

    /**
     * Whether a Custom Spend may be planned: only with points to spend.
     *
     * The account as it stands, not as tonight will leave it — points are
     * credited in the evening, and spending against a harvest that has not
     * happened is how an account goes below zero and stays there. True until the
     * balance has been read, so the card is not shown locked for a frame.
     */
    val canSpend: StateFlow<Boolean> = pointsRepository.observeBalance()
        .map { it > 0.0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** The day, its plan and the steps inside its cards — read together. */
    private val containerState = combine(
        containerRepository?.observeFills() ?: flowOf(emptyMap()),
        containerRepository?.observeSteps() ?: flowOf(emptyMap()),
    ) { fills, steps -> fills to steps }

    private val dayState = combine(
        planRepository.observeDay(date),
        planRepository.observeDayPlan(date),
        subtaskRepository.observeByItem(),
        subtaskRepository.observeChecked(date),
        containerState,
    ) { blocks, dayPlan, subtasks, checked, fillsAndSteps ->
        DayState(blocks, dayPlan, subtasks, checked, fillsAndSteps.first, fillsAndSteps.second)
    }

    private val frame = combine(
        setupRepository.observe(),
        nightService.observeOverrides(),
        nightService.observeDismissed(date),
    ) { setup, overrides, dismissed -> DayFrame(setup, overrides, dismissed) }

    // The week list, and every "Ultra-High" card of the Sammelliste: those do
    // not wait for the week to take them on (step 54).
    private val revolverItems = combine(
        itemRepository.observeStage(Stage.WEEK),
        itemRepository.observeStage(Stage.COLLECTION),
    ) { week, collection -> week + collection.filter { it.ultraHigh } }

    val uiState: StateFlow<PlannerUiState> = combine(
        dayState,
        revolverItems,
        frame,
        skippedTiers,
        itemRepository.observeFoldCandidates(),
    ) { read, weekItems, frame, choice, foldable ->
        val skipped = choice.skipped
        val (everyBlock, dayPlan, subtasks, checked) = read
        // Step 60: a ToDo inside a container is drawn as one of its lines, not
        // as a block of its own; everything else about it is a block's.
        val (insideBlocks, allBlocks) = everyBlock.partition { it.block.containerId != null }
        val containers = allBlocks.filter { it.isContainer }.map { entry ->
            ContainerState(
                entry = entry,
                kind = entry.item.containerKind!!,
                fill = read.fills[entry.block.id],
                inside = insideBlocks
                    .filter { it.block.containerId == entry.block.id && !it.block.isDiscarded }
                    .sortedBy { it.block.start },
                steps = read.steps[entry.block.id].orEmpty(),
            )
        }
        val containerLines = containers.associate { container ->
            val lines = when (container.kind) {
                ContainerKind.TODOS -> container.inside.mapIndexed { index, inside ->
                    containerLine(inside.block.id, container.entry.item.id, index, inside.item.name)
                }
                ContainerKind.FREE -> container.steps.map { step ->
                    containerLine(step.id, container.entry.item.id, step.position, step.name)
                }.ifEmpty {
                    listOfNotNull(
                        container.fill?.description?.takeIf { it.isNotBlank() }?.let {
                            containerLine(container.entry.block.id + ":desc", container.entry.item.id, 0, it)
                        },
                    )
                }
            }
            container.entry.item.id to lines
        }
        val containerTicks = containers.associate { container ->
            container.entry.block.id to when (container.kind) {
                ContainerKind.TODOS -> container.inside.filter { it.block.isCompleted }.map { it.block.id }.toSet()
                ContainerKind.FREE -> container.steps.filter { it.checkedAt != null }.map { it.id }.toSet()
            }
        }
        val onTheDay = everyBlock.map { it.item.id }.toSet()
        val setup = frame.setup
        // Two ways a block leaves the plan, and they look different on screen. A
        // **cancellation** gives its hours back and is not drawn at all. A
        // **completed** block has been dealt with: the stretch it held is free
        // again, and the day shades it green rather than leaving a finished task
        // standing in the way of the afternoon.
        val accounted = allBlocks.filter { it.occupiesTime() }
        val blocks = allBlocks.filter { it.claimsItsSlot() }
        val freed = accounted.filter { it.block.isCompleted }
        // The item behind a finished block is still placed: it must not come back
        // out of the revolver because its stretch was released.
        val placed = accounted.map { it.item.id }.toSet()
        val available = weekItems.filter {
            it.id !in placed && it.isConcretized && (it.ultraHigh || it.isAvailableOn(date))
        }
        // "Ultra-High" goes in front of whatever tier is on offer, and is not
        // part of the gate: it would otherwise hold its own tier shut.
        val (ultra, candidates) = available.partition { it.ultraHigh }
        // Only the highest outstanding priority is offered; the rest waits — a
        // tier of which nothing fits the day any more is passed by itself, and
        // by hand only where the settings allow that.
        val standing = blocks.standing()
        val fits = { item: Item ->
            val duration = item.estimatedDuration
            duration != null && fitsSomewhere(
                standing,
                duration,
                preferredStart = 0,
                leadIn = item.travelBefore,
                tailOut = item.returnAfter,
            )
        }
        // Step 60: the tiers below can always be cycled to. Passing one that
        // still holds something that fits asks once per sitting — höhere
        // Gewalt — unless Flexibilität waives the question.
        val tier = priorityTier(candidates, skipped, fits)

        PlannerUiState(
            date = date,
            blocks = blocks,
            freed = freed,
            revolver = ultra + tier.items,
            revolverPriority = tier.priority,
            lockedPriorities = tier.lockedBelow,
            passedPriorities = tier.passedAbove,
            canSkipPriority = setup?.allowPrioritySkip == true || choice.excused,
            prioritySkipped = skipped > 0,
            canCreateTodo = setup?.allowTodoBesideWeek == true || available.none(fits),
            sleep = setup?.sleepStretches(date, frame.overrides).orEmpty(),
            setup = setup,
            nightOverrides = frame.overrides,
            breaks = setup?.takeIf { it.breakChecker }?.let {
                checkBreaks(allBlocks, it.breakPerTwoHours, it.breakMaxStretch)
            },
            dismissedWarnings = frame.dismissed,
            // Today is never locked by its confirmation: that confirmation was
            // last night's planning, and this screen exists to correct it.
            isConfirmed = day == PlannerDay.TOMORROW && dayPlan?.isConfirmed == true,
            isToday = day == PlannerDay.TODAY,
            // Off everything the day accounts for, not off what is still
            // standing: an hour of free time already taken is still free time the
            // day provided for, and saying it has none would be wrong.
            hasFreeTime = accounted.any { it.item.role == ItemRole.FREE_TIME },
            plannedYield = plannedYield(allBlocks),
            subtasks = subtasks,
            checked = checked,
            foldable = foldable,
            containers = containers,
            containerPool = available.filter { it.id !in onTheDay },
            drawnSteps = subtasks + containerLines,
            drawnChecked = checked + containerTicks,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PlannerUiState(date = date),
    )

    /**
     * Drops a ToDo onto the day, at the minute it was dropped on.
     *
     * A drop onto occupied time is a question — see [OverlapPrompt].
     */
    fun place(item: Item, atMinute: Int) {
        val duration = item.estimatedDuration ?: return
        request(
            PendingPlacement.FromRevolver(item),
            spanAt(atMinute, duration, item.travelBefore, item.returnAfter, item.breakAfter),
        )
    }

    private fun spanAt(
        atMinute: Int,
        duration: Duration,
        travelBefore: Duration? = null,
        returnAfter: Duration? = null,
        breakAfter: Duration? = null,
    ) = PlacementSpan(
        startMinute = snapToGrid(atMinute).coerceIn(0, MINUTES_PER_DAY - 1),
        duration = duration,
        travelBefore = travelBefore,
        returnAfter = returnAfter,
        breakAfter = breakAfter,
    )

    /**
     * The one way anything new reaches the day: written at once where it fits,
     * asked about where it does not.
     *
     * Compared as containers, so a card whose break alone runs into the next
     * task is asked about as well — and "ToDo anpassen" then answers by leaving
     * the break out, which is what the planner's own question about a break
     * that does not fit used to be.
     */
    private fun request(pending: PendingPlacement, wanted: PlacementSpan) {
        val existing = uiState.value.blocks.standing()
        if (wanted.collisions(existing).isEmpty()) {
            undoable { commit(pending, wanted) }
            return
        }
        _overlapPrompt.value = OverlapPrompt(
            pending = pending,
            wanted = wanted,
            fitted = fittedSpan(existing, wanted),
            relief = planRelief(existing, wanted),
        )
    }

    /** "Dennoch setzen": where it was put, overlap and all. */
    fun placeAnyway() {
        val prompt = _overlapPrompt.value ?: return
        _overlapPrompt.value = null
        undoable { commit(prompt.pending, prompt.wanted) }
    }

    /**
     * "ToDo anpassen": the card is cut to the stretch that is free.
     *
     * Worked out again rather than taken from the prompt — the day is the one
     * thing here that can have changed while a dialog stood open.
     */
    fun placeFitted() {
        val prompt = _overlapPrompt.value ?: return
        _overlapPrompt.value = null
        val fitted = fittedSpan(uiState.value.blocks.standing(), prompt.wanted)
        if (fitted == null) {
            _feedback.value = PlacementFeedback.NoRoom(prompt.pending.name)
            return
        }
        undoable { commit(prompt.pending, fitted) }
    }

    /** "Plan anpassen": the card stands, and what is in its way is cut or cleared. */
    fun placeAdjustingPlan() {
        val prompt = _overlapPrompt.value ?: return
        _overlapPrompt.value = null
        undoable { commit(prompt.pending, prompt.wanted, adjustPlan = true) }
    }

    // --- Rückgängig (step 53) -----------------------------------------------

    /**
     * Runs a change to the day and remembers how the day stood before it.
     *
     * The snapshot is pushed only when the change changed something: a card the
     * Sperrliste refused, or a move that found no room, leaves nothing to undo.
     */
    private fun undoable(change: suspend () -> Unit) {
        viewModelScope.launch {
            writes.withLock {
                val before = snapshot()
                change()
                if (!snapshot().sameRowsAs(before)) {
                    undoStack.update { (it + before).takeLast(PLAN_UNDO_DEPTH) }
                }
            }
        }
    }

    /** The day's blocks, and every card a change on it can reach. */
    private suspend fun snapshot(): PlanSnapshot {
        val takenAt = clock.now()
        val day = planRepository.findDay(date)
        val loose = itemRepository.observeStage(Stage.WEEK).first() +
            itemRepository.observeStage(Stage.COLLECTION).first()
        return PlanSnapshot(
            blocks = day.map { it.block },
            items = (day.map { it.item } + loose).distinctBy { it.id },
            takenAt = takenAt,
        )
    }

    /**
     * "Rückgängig": the day goes back to how it stood before the last change.
     *
     * Rows are written back as they were — the blocks the change laid down
     * first, so the old ones find their slot free under the one-a-day index,
     * and every card before its blocks.
     */
    fun undo() {
        viewModelScope.launch {
            writes.withLock {
                val before = undoStack.value.lastOrNull() ?: return@withLock
                undoStack.update { it.dropLast(1) }
                val now = clock.now()
                val restore = planRestore(before, snapshot())
                restore.removeBlocks.forEach { planRepository.removeBlock(it) }
                restore.restoreItems.forEach { itemRepository.update(it) }
                restore.restoreBlocks.forEach { planRepository.addBlock(it.copy(updatedAt = now)) }
                restore.deleteItems.forEach { itemRepository.delete(it) }
                _feedback.value = PlacementFeedback.Undone
            }
        }
    }

    /**
     * A change the undo cannot reach — steps, a group, a night — ends what can
     * be undone: an older snapshot written back over it would undo half of it.
     */
    private fun forgetUndo() {
        undoStack.value = emptyList()
    }

    fun dismissOverlap() {
        _overlapPrompt.value = null
    }

    /**
     * Writes a placement: the card first, then the room for it, then the block.
     *
     * In that order because the Sperrliste can still refuse a new card, and a
     * plan cut open for something that then never arrives would be the worst of
     * the three outcomes.
     */
    private suspend fun commit(
        pending: PendingPlacement,
        span: PlacementSpan,
        adjustPlan: Boolean = false,
    ) {
        val now = clock.now()
        val item = itemFor(pending, span, now) ?: return
        if (adjustPlan) makeRoomFor(span, now)

        planRepository.addBlock(
            PlannedBlock(
                itemId = item.id,
                date = date,
                start = minuteToLocalTime(span.startMinute),
                plannedDuration = span.duration,
                travelBefore = span.travelBefore,
                returnAfter = span.returnAfter,
                breakAfter = span.breakAfter,
                // On the block: a card made for one slot has one occurrence, and
                // this is the note the edit dialog shows for it.
                note = pending.note.ifBlank { null },
                origin = if (pending is PendingPlacement.Todo && pending.appointment) {
                    BlockOrigin.APPOINTMENT
                } else {
                    BlockOrigin.DRAGGED
                },
                createdAt = now,
                updatedAt = now,
            ).stampedWith(item),
        )
        // Planning it is what takes it out of the week list.
        if (pending is PendingPlacement.FromRevolver) itemRepository.moveTo(item, Stage.DAY)
    }

    /**
     * The card behind a placement — the revolver's own, or one written now.
     *
     * Null when the Sperrliste refused the name, which has been said by then.
     * Ignoring that refusal once left a block pointing at an item that was never
     * written: a foreign key violation, and a crash rather than a message.
     */
    private suspend fun itemFor(pending: PendingPlacement, span: PlacementSpan, now: Instant): Item? =
        when (pending) {
            is PendingPlacement.FromRevolver -> pending.item

            is PendingPlacement.Todo -> {
                val attributes = pending.attributes
                val item = Item.newTodo(
                    name = pending.name,
                    category = attributes.category,
                    // Planned by hand for a specific slot: it must happen then. The
                    // form does ask for a priority, but putting it on an hour has
                    // already said something stronger than any of the four.
                    priority = Priority.URGENT_MUST,
                    targetDate = date,
                    // What the form said, not what "ToDo anpassen" left of it: the
                    // card is that long, this occurrence of it is shorter.
                    estimatedDuration = attributes.duration,
                    now = now,
                ).copy(
                    stage = Stage.DAY,
                    travelBefore = attributes.travelBefore,
                    returnAfter = attributes.returnAfter,
                    breakAfter = attributes.breakAfter,
                    endSound = attributes.endSound,
                ).withExtras(attributes.extras)
                item.takeUnless { refused(itemRepository.add(it, attributes.subtasks, attributes.foldedItemIds), it) }
            }

            is PendingPlacement.Spend -> {
                val item = Item.newSpend(
                    name = pending.name,
                    pointsPerHour = pending.pointsPerHour,
                    now = now,
                )
                item.takeUnless { refused(itemRepository.add(it), it) }
            }

            // The card the dashboard slips in after a finished task, planned
            // ahead: `ItemRole.BREAK` and no category, so it neither earns nor
            // costs. A new one per break — the unique index allows an item one
            // occurrence a day — and the Sperrliste is not consulted: "Pause"
            // is not an idea being hoarded.
            is PendingPlacement.Break -> Item.spontaneousBreak(span.duration, now).also {
                itemRepository.addWithoutLockCheck(it)
            }
        }

    /** Whether the Sperrliste turned [item] away — and says so if it did. */
    private fun refused(result: AddItemResult, item: Item): Boolean {
        if (result !is AddItemResult.BlockedByLock) return false
        _feedback.value = PlacementFeedback.Blocked(item.name)
        return true
    }

    /** Cuts or clears what stands in [span]'s way — "Plan anpassen". */
    private suspend fun makeRoomFor(span: PlacementSpan, now: Instant, ignoreId: String? = null) {
        val standing = uiState.value.blocks.filter { it.claimsItsSlot() && it.block.id != ignoreId }
        planRelief(standing.map { it.block }, span).forEach { relief ->
            when (relief) {
                is PlanRelief.EndsEarlier -> planRepository.addBlock(relief.result.copy(updatedAt = now))
                is PlanRelief.StartsLater -> planRepository.addBlock(relief.result.copy(updatedAt = now))
                is PlanRelief.Removed ->
                    standing.firstOrNull { it.block.id == relief.block.id }?.let { clearFromDay(it) }

                is PlanRelief.Kept -> Unit
            }
        }
    }

    /** Takes one block off the day by the route its kind has — see [removalFate]. */
    private suspend fun clearFromDay(entry: BlockWithItem) {
        when (entry.removalFate()) {
            RemovalFate.DELETED -> {
                planRepository.removeBlock(entry.block)
                itemRepository.delete(entry.item)
            }

            RemovalFate.BACK_TO_WEEK -> {
                planRepository.removeBlock(entry.block)
                if (entry.item.stage == Stage.DAY) itemRepository.moveTo(entry.item, Stage.WEEK)
            }

            RemovalFate.CALLED_OFF -> planRepository.discard(entry.block)
        }
    }

    /**
     * Moving a block already on the day; recurring and imported ones stay put.
     *
     * Takes an **id**, and looks the row up in its own state. A view model handed
     * a row cannot tell how old it is, and the one the day planner used to hand it
     * was captured by a gesture that outlived the composition it came from — so a
     * drag after an edit wrote the pre-edit block straight back, margins and all.
     * See *Step 12*.
     */
    fun move(blockId: String, toMinute: Int) {
        val state = uiState.value
        val entry = state.blocks.firstOrNull { it.block.id == blockId } ?: return
        if (!entry.block.isMovable) return

        // Dropped on top of another movable task? Then this is a question, not a
        // slide: the two may be meant as one activity. The old behaviour is one of
        // the answers, because dropping onto occupied time in order to get to the
        // next free slot is a gesture the planner has always had and a dense day
        // needs.
        //
        // Only movable targets. A recurring occurrence and an imported appointment
        // cannot be dragged, so they can be neither grouped nor grouped into —
        // which is what keeps a merge from being able to swallow a standing task.
        val landedOn = state.blocks
            .filterNot { it.block.id == blockId }
            .filter { it.block.isHandPlaced }
            .coveringMinute(toMinute.coerceIn(0, MINUTES_PER_DAY - 1))
            .firstOrNull()
        // Hand-placed on both sides: a flexible occurrence of a standing task
        // can be dragged, but it is still that task and is not to be grouped.
        if (landedOn != null && entry.block.isHandPlaced) {
            _mergeRequest.value = MergeRequest(
                draggedId = blockId,
                targetId = landedOn.block.id,
                toMinute = toMinute,
            )
            return
        }
        moveAnyway(blockId, toMinute)
    }

    /**
     * A move, and the "nur verschieben" answer: written where it was dropped if
     * that is free, asked about if it is not — see [MovePrompt].
     */
    fun moveAnyway(blockId: String, toMinute: Int) {
        _mergeRequest.value = null
        val entry = uiState.value.blocks.firstOrNull { it.block.id == blockId } ?: return
        val block = entry.block
        if (!block.isMovable) return
        val existing = uiState.value.blocks.standing()
        val wanted = snapToGrid(toMinute).coerceIn(0, MINUTES_PER_DAY - 1)
        val moved = block.copy(start = minuteToLocalTime(wanted), updatedAt = clock.now())

        if (canPlace(existing, moved)) {
            undoable { planRepository.addBlock(moved) }
            return
        }
        val span = spanOf(moved)
        _movePrompt.value = MovePrompt(
            blockId = blockId,
            name = entry.item.name,
            wanted = span,
            nextFree = nextFreeFor(block, wanted),
            relief = planRelief(existing.filterNot { it.id == blockId }, span),
            canReturn = block.isHandPlaced,
        )
    }

    /**
     * A movable block pulled longer or shorter by its edges (step 60) — what the
     * draft's pinch always did, now for a ToDo on the day as well. Written as
     * pulled: onto occupied time the two are drawn side by side and the
     * Überschneidung box reports it, as for a start changed by hand.
     */
    fun resize(blockId: String, startMinute: Int, durationMinutes: Int) {
        val entry = uiState.value.blocks.firstOrNull { it.block.id == blockId } ?: return
        if (!entry.block.isMovable || durationMinutes <= 0) return
        val block = entry.block
        val resized = block.copy(
            start = minuteToLocalTime(startMinute.coerceIn(0, MINUTES_PER_DAY - 1)),
            plannedDuration = durationMinutes.minutes,
            actualDuration = null,
            updatedAt = clock.now(),
        )
        if (resized.start == block.start && resized.plannedDuration == block.effectiveDuration) return
        undoable { planRepository.addBlock(resized) }
    }

    /** The span a block takes at its start, margins and all. */
    private fun spanOf(block: PlannedBlock) = PlacementSpan(
        startMinute = block.startMinute(),
        duration = block.effectiveDuration,
        travelBefore = block.travelBefore,
        returnAfter = block.returnAfter,
        breakAfter = block.breakAfter,
    )

    /** The next stretch the block fits, from where it was dropped on. */
    private fun nextFreeFor(block: PlannedBlock, wanted: Int): Int? = firstFreeStart(
        uiState.value.blocks.standing(),
        block.effectiveDuration,
        wanted,
        ignoreId = block.id,
        leadIn = block.travelBefore,
        tailOut = block.returnAfter,
        tailOutExtra = block.breakAfter,
    )

    /** "Nächster freier Platz": the slide the planner always did, now chosen. */
    fun moveToNextFree() {
        val prompt = _movePrompt.value ?: return
        _movePrompt.value = null
        val block = uiState.value.blocks.firstOrNull { it.block.id == prompt.blockId }?.block ?: return
        val start = nextFreeFor(block, prompt.wanted.startMinute)
        if (start == null) {
            _feedback.value = PlacementFeedback.NoRoom(prompt.name)
            return
        }
        undoable {
            planRepository.addBlock(block.copy(start = minuteToLocalTime(start), updatedAt = clock.now()))
        }
    }

    /**
     * "Überschreiben": the block stands where it was dropped, and what is in
     * its way is cut or cleared — "Plan anpassen" for a block that is moved.
     */
    fun moveOverwriting() {
        val prompt = _movePrompt.value ?: return
        _movePrompt.value = null
        val block = uiState.value.blocks.firstOrNull { it.block.id == prompt.blockId }?.block ?: return
        undoable {
            val now = clock.now()
            makeRoomFor(prompt.wanted, now, ignoreId = block.id)
            planRepository.addBlock(block.copy(start = minuteToLocalTime(prompt.wanted.startMinute), updatedAt = now))
        }
    }

    /**
     * "Abbrechen": a card from the week list goes back to it; anything else —
     * a flexible standing occurrence — stays where it stood.
     */
    fun cancelMove() {
        val prompt = _movePrompt.value ?: return
        _movePrompt.value = null
        if (prompt.canReturn) returnToWeek(prompt.blockId)
    }

    /**
     * The edit window's "Nächster freier Platz", for a block already standing
     * in a conflict: it goes to the next stretch it fits, from where it stands.
     */
    fun resolveToNextFree(blockId: String) {
        val entry = uiState.value.blocks.firstOrNull { it.block.id == blockId } ?: return
        val conflict = blockConflict(entry, uiState.value.blocks) ?: return
        val start = conflict.nextFree
        if (start == null) {
            _feedback.value = PlacementFeedback.NoRoom(entry.item.name)
            return
        }
        undoable {
            planRepository.addBlock(
                entry.block.copy(start = minuteToLocalTime(start), updatedAt = clock.now()),
            )
        }
    }

    /**
     * The edit window's "Überschreiben": the block stays, and what is in its
     * way is cut or cleared — as [moveOverwriting] does for a moved one.
     */
    fun resolveOverwriting(blockId: String) {
        val entry = uiState.value.blocks.firstOrNull { it.block.id == blockId } ?: return
        val conflict = blockConflict(entry, uiState.value.blocks) ?: return
        undoable { makeRoomFor(conflict.span, clock.now(), ignoreId = blockId) }
    }

    /** The dialog closed beside its buttons: nothing moves. */
    fun dismissMove() {
        _movePrompt.value = null
    }

    /**
     * Saves a group's steps from the block dialog, and everything that decision
     * dragged along with it.
     *
     * Written here rather than handed back to a form: the card exists already, and
     * the builder's own Sichern is the commit point. Three consequences travel with
     * the list — a rename, the tasks it swallowed, and the steps taken back out:
     *
     * - **Folding adds time.** The swallowed task's minutes go to this occurrence
     *   *and* to the definition, so the next one is as long as this one. The block
     *   is not slid to make room: the user is editing what stands here, and the
     *   Überschneidungs-Box says so if it now runs into the afternoon.
     * - **A released step becomes an unfinished card** in the week list — name and
     *   note are all it ever had. The Sperrliste is not consulted, for the reason a
     *   make-up is not: it follows from work already under way.
     */
    fun saveSubtasks(blockId: String, setting: SubtaskSetting) {
        forgetUndo()
        viewModelScope.launch {
            val block = planRepository.findBlock(blockId) ?: return@launch
            val item = itemRepository.findById(block.itemId) ?: return@launch
            val now = clock.now()
            val added = setting.folded.addedDuration()

            subtaskRepository.save(item.id, setting.subtasks)

            val renamed = if (setting.groupName.isNotBlank() && setting.groupName != item.name) {
                item.renamed(setting.groupName, now)
            } else {
                item
            }
            itemRepository.update(
                renamed.copy(
                    estimatedDuration = (item.estimatedDuration ?: block.effectiveDuration) + added,
                ),
            )
            if (added > Duration.ZERO) {
                planRepository.addBlock(
                    block.copy(plannedDuration = block.plannedDuration + added, updatedAt = now),
                )
            }
            itemRepository.retireFolded(setting.folded.map { it.itemId })
            setting.released.forEach { draft ->
                itemRepository.addWithoutLockCheck(
                    Item.releasedSubtask(
                        name = draft.name,
                        note = draft.note,
                        today = today,
                        now = now,
                    ),
                )
            }
        }
    }

    fun dismissMerge() {
        _mergeRequest.value = null
    }

    /**
     * Folds one of the two blocks into the other, wherever the question came from.
     *
     * The group starts where the **target** block started — the drop names a time,
     * and that block is the time it named. It is longer than either part was, so it
     * may no longer fit there: then it slides to the next stretch that holds it,
     * exactly as a drop does. If the day has no such stretch it stays put and
     * overlaps, and the user is told — see [PlacementFeedback.Overlapping].
     */
    fun fold(survivorId: String, dissolvedId: String, answers: GroupAnswers) {
        val request = _mergeRequest.value
        _mergeRequest.value = null
        val state = uiState.value
        val anchorId = request?.targetId ?: survivorId
        val wanted = state.blocks.firstOrNull { it.block.id == anchorId }?.block?.startMinute()
            ?: return
        forgetUndo()

        viewModelScope.launch {
            val obstacles = state.blocks
                .filterNot { it.block.id == survivorId || it.block.id == dissolvedId }
                .standing()
            val start = firstFreeStart(
                obstacles,
                answers.duration,
                wanted,
                leadIn = answers.travelBefore,
                tailOut = answers.returnAfter,
                tailOutExtra = answers.breakAfter,
            )
            val placed = start ?: wanted
            if (!subtaskGroupService.fold(survivorId, dissolvedId, answers, placed)) return@launch

            _feedback.value = when {
                start == null -> PlacementFeedback.Overlapping(answers.name)
                placed != wanted -> PlacementFeedback.Moved(answers.name, minuteToLocalTime(placed))
                else -> null
            }
        }
    }

    /**
     * Takes a block off the day. A dragged ToDo goes back to the week list so it
     * can be planned again.
     *
     * The dialog's button and a drop onto the revolver are the same act, so they
     * are the same call — see [returnToWeek].
     */
    fun remove(entry: BlockWithItem) = returnToWeek(entry.block.id)

    /**
     * Calls an occurrence off without taking it out of the schedule.
     *
     * Offered for **every** block, not only the ones that cannot be handed back:
     * calling a ToDo off and taking it off the day mean different things, and only
     * one of them costs. Deleting a recurring occurrence would not stick anyway —
     * expansion runs forward from today and would lay it down again — so the row
     * stays and is marked discarded, which is also how the evening knows to charge
     * for it. No catch-up is offered: calling something off in advance is a
     * decision, not the evening's admission that it did not happen.
     */
    fun cancel(entry: BlockWithItem, forceMajeure: Boolean = false) {
        undoable {
            // Held down rather than tapped: called off, and excused in the same
            // breath. The evening then has no charge to book for it.
            planRepository.discard(
                entry.block,
                forceMajeure = FORCE_MAJEURE_ON_THE_SPOT.takeIf { forceMajeure },
            )
            // The same consequence the evening's "Fällt aus" has, and for the same
            // reason: a called-off ToDo would otherwise sit in `Stage.DAY` with no
            // block to show it, invisible in every list. `returnedToCollection`
            // rather than `moveTo`, because the one-month clock must not restart —
            // a ToDo planned and dropped over and over is what the Sperrliste is
            // for.
            // Not a break, though: that one stays the day's own and is on no list.
            if (entry.item.type == ItemType.TODO && entry.item.stage == Stage.DAY &&
                !entry.item.isOneOffBreak
            ) {
                itemRepository.update(entry.item.returnedToCollection(clock.now()))
            }
        }
    }

    /**
     * Hands a planned ToDo back to the week list.
     *
     * What a drop onto the revolver means, and what "Vom Tag nehmen" always meant:
     * the day gives the hours up, the task does not. Free, unlike [cancel] — the
     * task is still going to happen, just not here.
     */
    fun returnToWeek(blockId: String) {
        val entry = uiState.value.blocks.firstOrNull { it.block.id == blockId } ?: return
        if (!entry.block.isHandPlaced) return
        undoable {
            planRepository.removeBlock(entry.block)
            // A break has no week list to go back to: it was made for this
            // day, so taking it off the day takes it away.
            if (entry.item.isOneOffBreak) {
                itemRepository.delete(entry.item)
                _feedback.value = PlacementFeedback.Removed(entry.item.name)
                return@undoable
            }
            if (entry.item.stage == Stage.DAY) itemRepository.moveTo(entry.item, Stage.WEEK)
            _feedback.value = PlacementFeedback.ReturnedToWeek(entry.item.name)
        }
    }

    /**
     * Calls the whole day off in one gesture.
     *
     * One button, two different acts, and which one a card gets follows from what
     * the card is rather than from a second question to the user: a ToDo that was
     * dragged onto the day goes **back to the week list**, where it can be planned
     * on another day; everything else — the standing schedule, a points entry, an
     * imported appointment — is **called off**, because there is no list for it to
     * return to and deleting it would not stick anyway.
     *
     * Only open blocks. What is already done happened, and what is already called
     * off has been decided; asking either of them again would only be a way to
     * rewrite the day's record.
     */
    fun cancelWholeDay() {
        undoable {
            val entries = uiState.value.blocks.filter { it.block.isOpen }
            entries.forEach { clearFromDay(it) }
            _feedback.value = PlacementFeedback.DayCleared(entries.size)
        }
    }

    /**
     * Carries a card on into the week list, as a copy.
     *
     * For the case the user named: the time allotted ran out and the task is not
     * finished. The occurrence stays where it is — it happened, and the
     * Erfolgsliste says so — while a fresh ToDo takes over what is left of it.
     *
     * The copy skips the Sperrliste check, for the same reason a "Nachholen von …"
     * does: it follows from work already under way rather than from an idea being
     * hoarded. It has no target date, so it can be planned at once.
     */
    fun copyToWeek(entry: BlockWithItem) {
        undoable {
            val now = clock.now()
            val copy = Item(
                type = ItemType.TODO,
                name = entry.item.name,
                stage = Stage.WEEK,
                category = entry.item.category,
                note = entry.item.note,
                // Something already being worked on has to happen; a card that
                // never carried a priority still gets one, or the revolver's
                // priority gate would offer it last.
                priority = entry.item.priority ?: Priority.MUST,
                estimatedDuration = entry.block.effectiveDuration,
                // The rest of the same work: it still needs the same journey,
                // still earns the same break, still ends the same way.
                travelBefore = entry.block.travelBefore,
                returnAfter = entry.block.returnAfter,
                breakAfter = entry.block.breakAfter,
                endSound = entry.item.endSound,
                enteredCollectionAt = now,
                createdAt = now,
                updatedAt = now,
            )
            itemRepository.takeIntoWeek(copy, weekPlanningService.cycleStart())
            _feedback.value = PlacementFeedback.CopiedToWeek(copy.name)
        }
    }

    /**
     * Long-press editing: everything a card carries that this screen can change.
     *
     * Name, category and the standing note belong to the **item** and so change
     * every future occurrence; start, duration and the day's note belong to this
     * **block** alone. The dialog says which is which rather than hiding it.
     *
     * [pointsPerHour] is the rate of a points entry from the second revolver, and
     * lives on the item as well — such an item has exactly the one block, so there
     * is no other occurrence it could leak into.
     */
    fun edit(
        entry: BlockWithItem,
        name: String,
        category: Category?,
        start: LocalTime,
        duration: Duration,
        blockNote: String,
        itemNote: String,
        travelBefore: Duration?,
        returnAfter: Duration?,
        breakAfter: Duration?,
        endSound: Boolean,
        pointsPerHour: Double?,
        flexible: Boolean = entry.block.flexible,
    ) {
        undoable {
            val now = clock.now()
            val newItemNote = itemNote.ifBlank { null }
            if (name != entry.item.name ||
                category != entry.item.category ||
                newItemNote != entry.item.note ||
                endSound != entry.item.endSound ||
                pointsPerHour != entry.item.pointsPerHour
            ) {
                itemRepository.update(
                    entry.item.renamed(name, now).copy(
                        category = category,
                        note = newItemNote,
                        endSound = endSound,
                        pointsPerHour = pointsPerHour,
                    ),
                )
            }
            planRepository.addBlock(
                entry.block.copy(
                    start = start,
                    plannedDuration = duration,
                    actualDuration = null,
                    note = blockNote.ifBlank { null },
                    // Per occurrence: the definition keeps its own defaults, so
                    // adding a journey to today does not add one to every Tuesday.
                    travelBefore = travelBefore,
                    returnAfter = returnAfter,
                    breakAfter = breakAfter,
                    // Only a standing occurrence can be made flexible; anything
                    // else either moves already or is the calendar's.
                    flexible = flexible && entry.block.origin == BlockOrigin.RECURRING,
                    updatedAt = now,
                ),
            )
        }
    }

    /**
     * A ToDo thought of on the spot, for the box that was held into the day.
     *
     * The ordinary route — Quick-Add, weekly planning, concretizing — is right for
     * an idea that needs a week to settle, and wrong for one that belongs at
     * half past four tomorrow. This creates it already concretized and already on
     * the day, so a spontaneous thought does not have to wait for a phase.
     */
    fun createTodo(
        name: String,
        attributes: TodoAttributes,
        note: String,
        atMinute: Int,
        appointment: Boolean = false,
    ) {
        request(
            PendingPlacement.Todo(name, attributes, note, appointment),
            spanAt(
                atMinute,
                attributes.duration,
                attributes.travelBefore,
                attributes.returnAfter,
                attributes.breakAfter,
            ),
        )
    }

    /** "Custom": a named one-off that earns or spends, as long as its box. */
    fun createSpend(
        kind: SpendKind,
        name: String,
        pointsPerHour: Double,
        note: String,
        atMinute: Int,
        duration: Duration,
    ) {
        request(
            PendingPlacement.Spend(kind, name.ifBlank { kind.label }, pointsPerHour, note),
            spanAt(atMinute, duration),
        )
    }

    /** "Pause": a break as long as its box, placed like any card and worth nothing. */
    fun createBreak(note: String, atMinute: Int, duration: Duration) {
        request(PendingPlacement.Break(note), spanAt(atMinute, duration))
    }

    /**
     * The night that ends on [wakeDate] gets hours of its own — that night and
     * no other. See [NightService.overrideNight] for what moves with it.
     */
    fun changeNight(wakeDate: LocalDate, sleep: LocalTime, wake: LocalTime) {
        forgetUndo()
        viewModelScope.launch {
            nightService.overrideNight(wakeDate, sleep, wake)
            wakeAlarmCoordinator.reschedule()
        }
    }

    fun resetNight(wakeDate: LocalDate) {
        forgetUndo()
        viewModelScope.launch {
            nightService.clearOverride(wakeDate)
            wakeAlarmCoordinator.reschedule()
        }
    }

    /** "Ignorieren" under a warning: gone for this day, and it stays gone. */
    fun dismissWarning(warning: PlannerWarning) {
        viewModelScope.launch { nightService.dismiss(date, warning) }
    }

    /**
     * Ends the planning phase; the day then reads as the "Liste für Morgen".
     * Not while a Container-Task of the day is still empty (step 60).
     */
    fun confirm() {
        if (uiState.value.unfilled.isNotEmpty()) return
        viewModelScope.launch { planRepository.confirmDayPlan(date) }
    }

    /** Step 60: a ToDo of the week list into a container. */
    fun assignToContainer(containerBlockId: String, item: Item) {
        val repository = containerRepository ?: return
        viewModelScope.launch { repository.assign(containerBlockId, item) }
    }

    /** A ToDo taken back out of its container, back to the week list. */
    fun unassignFromContainer(blockId: String) {
        val repository = containerRepository ?: return
        viewModelScope.launch { repository.unassign(blockId) }
    }

    /** A "ToDos" container let go empty, nothing in the week fitting it. */
    fun leaveContainerEmpty(containerBlockId: String) {
        val repository = containerRepository ?: return
        viewModelScope.launch { repository.leaveEmpty(containerBlockId) }
    }

    /** A "Frei" container described. */
    fun fillFreeContainer(containerBlockId: String, filling: FreeFilling) {
        val repository = containerRepository ?: return
        viewModelScope.launch { repository.saveFree(containerBlockId, filling) }
    }

    /** The long press on the confirmed list, which brings the revolver back out. */
    fun reopen() {
        viewModelScope.launch { planRepository.reopenDayPlan(date) }
    }

    /**
     * Waves the offered priority past to reach the one below.
     *
     * Only counted while the Flexibilität setting allows it — see `uiState`. A
     * tier that cannot be placed needs no waving: it is passed by itself.
     */
    fun skipPriority() {
        skippedTiers.update { it.copy(skipped = it.skipped + 1, excused = true) }
    }

    /** One tier back up, towards the most important (step 60). */
    fun previousPriority() {
        skippedTiers.update { it.copy(skipped = (it.skipped - 1).coerceAtLeast(0)) }
    }

    /** Back to offering the most important thing again. */
    fun resetPriority() {
        skippedTiers.update { it.copy(skipped = 0) }
    }

    fun dismissFeedback() {
        _feedback.value = null
    }
}

/**
 * Where the priority revolver stands (step 60): [skipped] tiers below the one
 * the gate would offer, and whether "höhere Gewalt" was given this sitting —
 * asked once, at the first step past a tier that still had something to plan.
 */
private data class TierChoice(val skipped: Int = 0, val excused: Boolean = false)

/** A line drawn inside a container block: a ToDo in it, or a step. */
private fun containerLine(id: String, itemId: String, position: Int, name: String) = Subtask(
    id = id,
    itemId = itemId,
    position = position,
    name = name,
    createdAt = Instant.DISTANT_PAST,
    updatedAt = Instant.DISTANT_PAST,
)
