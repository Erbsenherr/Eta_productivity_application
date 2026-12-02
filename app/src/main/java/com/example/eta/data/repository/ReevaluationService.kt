package com.example.eta.data.repository

import com.example.eta.data.local.BlockWithItem
import com.example.eta.data.local.ItemDao
import com.example.eta.data.local.JournalDao
import com.example.eta.data.local.PlannedBlockDao
import com.example.eta.domain.contract.contractsToCheck
import com.example.eta.domain.model.ItemRole
import com.example.eta.domain.model.Stage
import com.example.eta.domain.recurrence.matches
import com.example.eta.domain.model.Contract
import com.example.eta.domain.model.JournalEntry
import com.example.eta.domain.model.JournalKind
import com.example.eta.domain.model.PointsReason
import com.example.eta.domain.planning.MINUTES_PER_DAY
import com.example.eta.domain.reevaluation.ContractVerdict
import com.example.eta.domain.reevaluation.DailySettlement
import com.example.eta.domain.reevaluation.DeferredTask
import com.example.eta.domain.reevaluation.UNPLANNED_PENALTY_PER_HOUR
import com.example.eta.domain.reevaluation.settleDay
import com.example.eta.domain.reward.Earning
import com.example.eta.domain.model.ContractState
import com.example.eta.domain.reevaluation.CONTRACT_BREACH_PENALTY
import com.example.eta.domain.streak.StreakOutcome
import com.example.eta.domain.streak.seriesOutcome
import com.example.eta.domain.streak.streakOutcomes
import com.example.eta.domain.reward.sleepEarnings
import com.example.eta.domain.reward.yieldOf
import com.example.eta.domain.setup.DEFAULT_CANCELLATION_PENALTY
import com.example.eta.domain.setup.UserSetup
import com.example.eta.domain.planning.sleepStretches
import kotlin.time.Clock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.minus
import kotlinx.datetime.LocalDate

/**
 * The evening reevaluation, as far as it touches more than one table.
 *
 * This is the only place that writes HARVEST rows: the concept keeps the reward
 * out of the dashboard's checkbox on purpose, so that checking something off and
 * being paid for it stay separate acts.
 */
class ReevaluationService(
    private val itemDao: ItemDao,
    private val blockDao: PlannedBlockDao,
    private val journalDao: JournalDao,
    private val contractRepository: ContractRepository,
    private val itemRepository: ItemRepository,
    private val planRepository: PlanRepository,
    private val pointsRepository: PointsRepository,
    private val setupRepository: SetupRepository,
    private val growthService: GrowthService,
    private val rewardRepository: RewardRepository,
    private val clock: Clock = Clock.System,
    /** Nights changed for one date; null where there are none to ask about. */
    private val nightService: NightService? = null,
    /** What was said about getting up and going to bed; null books no bonus. */
    private val sleepLogRepository: SleepLogRepository? = null,
    /** The Streaks tab's rows (step 48); null counts none. */
    private val streakRepository: StreakRepository? = null,
) {

    /** Contracts that still owe an answer for [date]. */
    suspend fun contractsAwaitingCheck(date: LocalDate): List<Contract> =
        contractsToCheck(contractRepository.findRunning(), date)

    /** How much of [date] the night took, so unplanned time is only charged awake. */
    private suspend fun sleepMinutes(setup: UserSetup?, date: LocalDate): Int =
        // The night as it falls on this calendar day — the same stretches the
        // planner shades — so a weekend night, one that begins after midnight,
        // or one changed for this date alone is counted on the day it actually
        // takes hours from.
        setup?.sleepStretches(date, nightService?.overrides().orEmpty())
            ?.sumOf { it.last - it.first + 1 }
            ?.coerceIn(0, MINUTES_PER_DAY) ?: 0

    /**
     * The daily free time the standing schedule provides for on [date] — the
     * ceiling on what a forfeit pays.
     *
     * Read off the `FREE_TIME` definitions rather than the questionnaire's answer.
     * Free time is a standing task now, edited on the Listen tab like any other,
     * and a cap still reading the answer from the first day would let the two
     * drift apart the first time it was changed.
     */
    private suspend fun freeTimeAllowanceMinutes(date: LocalDate): Int =
        itemDao.findRecurringDefinitions()
            .filter { it.role == ItemRole.FREE_TIME && it.stage != Stage.COLLECTION }
            .filter { it.recurrenceRule?.matches(date) == true }
            .sumOf { it.estimatedDuration?.inWholeMinutes?.toInt() ?: 0 }
            .coerceAtLeast(0)

    /**
     * What the day would settle at, without writing anything.
     *
     * The reevaluation shows this to the user before booking it — "Belohnung!" is
     * a step of its own in the concept, not a silent side effect.
     */
    suspend fun preview(
        date: LocalDate,
        verdicts: List<ContractVerdict>,
        streaks: List<StreakOutcome>? = null,
    ): DailySettlement {
        val setup = setupRepository.find()
        return settleDay(
            blocks = blockDao.findForDateWithItems(date),
            verdicts = verdicts,
            sleepMinutes = sleepMinutes(setup, date),
            freeTimeAllowanceMinutes = freeTimeAllowanceMinutes(date),
            // What a called-off hour costs, from the standing configuration.
            cancellationPenaltyPerHour = setup?.cancellationPenaltyPerHour
                ?: DEFAULT_CANCELLATION_PENALTY,
            unplannedPenaltyPerHour = setup?.unplannedRate ?: UNPLANNED_PENALTY_PER_HOUR,
            wokeOnTime = wokeOnTime(date),
            bedOnTime = bedOnTime(date),
            wakePoints = wakePoints(date),
            bedPoints = bedPoints(date),
            streaks = streaks ?: previewStreaks(date),
            deferred = deferredTasks(date),
        )
    }

    /**
     * Step 59: commitments from earlier evenings still owed — what tonight's
     * first page asks about, done or not.
     */
    suspend fun owedCommitments(date: LocalDate): List<BlockWithItem> =
        planRepository.owedCommitments(date)

    /** Of [owedCommitments], those done since: "Verzögerte Tasks", each with its yield. */
    private suspend fun deferredTasks(date: LocalDate): List<DeferredTask> =
        owedCommitments(date)
            .filter { it.block.isCompleted }
            .map { DeferredTask(it.block.id, it.item.name, yieldOf(it.item, it.block)) }

    /**
     * What tonight does to every streak, without writing anything (step 48).
     *
     * Nothing while the feature is off — no streak counted, paid or broken, the
     * Tagesabschluss-Serie included. The series' row is made here the first
     * time an evening asks for it.
     */
    suspend fun previewStreaks(date: LocalDate): List<StreakOutcome> {
        val repository = streakRepository ?: return emptyList()
        if (setupRepository.find()?.streaks != true) return emptyList()
        val series = seriesOutcome(repository.series(), planRepository.settledDates(), date)
        return streakOutcomes(
            streaks = repository.running(),
            date = date,
            blocks = blockDao.findForDateWithItems(date),
            wokeOnTime = wokeOnTime(date),
            bedOnTime = bedOnTime(date),
            series = series,
        )
    }

    /**
     * What closing [date] now would pour into the Belohn-o-mat, without writing.
     *
     * A null head is also what tells the evening it has no page to show: with
     * no reward being filled there is nothing to watch fill.
     */
    suspend fun previewRewards(date: LocalDate): RewardOutlook =
        rewardRepository.outlook(
            blockDao.findForDateWithItems(date) + owedCommitments(date).filter { it.block.isCompleted },
            sleepEarningsOf(date),
        )

    /**
     * The evening's two half points as the Belohn-o-mat sees them (step 48) —
     * the same answers [preview] books.
     */
    private suspend fun sleepEarningsOf(date: LocalDate): List<Earning> {
        val settlement = settleDay(
            blocks = emptyList(),
            verdicts = emptyList(),
            sleepMinutes = 0,
            freeTimeAllowanceMinutes = 0,
            wakePoints = wakePoints(date),
            bedPoints = bedPoints(date),
        )
        return sleepEarnings(settlement.wakeBonus, settlement.bedBonus)
    }

    /** This morning, graded (step 59) — negative when late. */
    private suspend fun wakePoints(date: LocalDate): Double =
        sleepLogRepository?.find(date)?.wakePoints ?: 0.0

    /** Last night, graded — filed under the day before. */
    private suspend fun bedPoints(date: LocalDate): Double =
        sleepLogRepository?.find(date.minus(DatePeriod(days = 1)))?.bedPoints ?: 0.0

    /** This morning's answer. */
    private suspend fun wokeOnTime(date: LocalDate): Boolean =
        sleepLogRepository?.find(date)?.wokeOnTime == true

    /** The night this day woke from — filed under the day before, whose evening it was. */
    private suspend fun bedOnTime(date: LocalDate): Boolean =
        sleepLogRepository?.find(date.minus(DatePeriod(days = 1)))?.bedOnTime == true

    /**
     * Books the day: contract verdicts, then every points movement as its own
     * ledger row.
     *
     * Separate rows rather than one net figure, because the balance is a ledger —
     * a month later it still has to be possible to see what the harvest was and
     * what the unplanned hours cost.
     */
    suspend fun settle(
        date: LocalDate,
        verdicts: List<ContractVerdict>,
        journal: Map<String, String>,
        /** Broken streaks the user chose to start again; the rest are let go. */
        restartStreaks: Set<String> = emptySet(),
        /**
         * False for a day made up after the fact: streaks are attested on the
         * evening itself, like contracts, and are left alone.
         */
        evening: Boolean = true,
    ): DailySettlement {
        // Before the verdicts are written: the states they are read against.
        val streaks = if (evening) previewStreaks(date) else emptyList()
        val settlement = preview(date, verdicts, streaks)

        verdicts.forEach {
            contractRepository.recordVerdict(it.contract, it.kept, date, it.keepServing)
        }

        if (settlement.harvest != 0.0) {
            pointsRepository.record(settlement.harvest, PointsReason.HARVEST, note = date.toString())
        }
        settlement.deferred.forEach { task ->
            if (task.points != 0.0) {
                pointsRepository.record(task.points, PointsReason.DEFERRED_TASK, note = task.name)
            }
        }
        if (settlement.contractPayout != 0.0) {
            pointsRepository.record(settlement.contractPayout, PointsReason.CONTRACT)
        }
        if (settlement.legacyCredited != 0.0) {
            pointsRepository.record(
                amount = settlement.legacyCredited,
                reason = PointsReason.LEGACY_CONTRACT,
                // What the cap swallowed is worth recording; it is the crown's reason.
                note = if (settlement.crowned) "gedeckelt von ${settlement.legacyGross}" else null,
            )
        }
        if (settlement.freeTimeForgone != 0.0) {
            pointsRepository.record(settlement.freeTimeForgone, PointsReason.FREE_TIME_FORGONE)
        }
        if (settlement.wakeBonus != 0.0) {
            pointsRepository.record(settlement.wakeBonus, PointsReason.PUNCTUAL_WAKE, note = date.toString())
        }
        if (settlement.bedBonus != 0.0) {
            pointsRepository.record(settlement.bedBonus, PointsReason.PUNCTUAL_BED, note = date.toString())
        }
        verdicts.filter { !it.kept && it.contract.state == ContractState.ACTIVE }.forEach {
            pointsRepository.record(-CONTRACT_BREACH_PENALTY, PointsReason.CONTRACT_BREACH, note = it.contract.title)
        }
        streaks.forEach { outcome ->
            if (outcome.payout > 0.0) {
                pointsRepository.record(outcome.payout, PointsReason.STREAK, note = outcome.streak.label)
            }
            if (outcome.penalty > 0.0) {
                pointsRepository.record(-outcome.penalty, PointsReason.STREAK_BROKEN, note = outcome.streak.label)
            }
        }
        streakRepository?.apply(streaks, restartStreaks, date)

        if (settlement.cancellationPenalty != 0.0) {
            pointsRepository.record(
                amount = -settlement.cancellationPenalty,
                reason = PointsReason.CANCELLATION,
                note = "${settlement.cancelledHours} h abgesagt",
            )
        }
        if (settlement.unplannedPenalty != 0.0) {
            pointsRepository.record(
                amount = -settlement.unplannedPenalty,
                reason = PointsReason.UNPLANNED_TIME,
                note = "${settlement.unplannedHours} h unverplant",
            )
        }

        // The Belohn-o-mat fills from the same blocks the harvest was just read
        // off, and here rather than anywhere else for the same reason HARVEST is
        // written here: a day is settled once, so a reward is filled once.
        // Step 59: what was committed to on an earlier evening is settled
        // tonight — done ones poured and grown with tonight's, the rest let go.
        val owed = owedCommitments(date)
        val deferredDone = owed.filter { it.block.isCompleted }
        rewardRepository.pour(
            blockDao.findForDateWithItems(date) + deferredDone,
            sleepEarnings(settlement.wakeBonus, settlement.bedBonus),
        )
        growthService.advanceDeferred(deferredDone)
        owed.forEach { planRepository.settleCommitment(it.block.id, date) }
        deferredDone.map { it.block.date }.distinct().forEach { itemRepository.retireCompletedTodos(it) }
        // Committed to tonight and answered before closing after all: paid
        // tonight like any other block, so nothing is owed tomorrow.
        blockDao.findForDateWithItems(date)
            .filter { it.block.committedAt != null && !it.block.isOpen }
            .forEach { planRepository.settleCommitment(it.block.id, date) }

        val answered = journal.filterValues { it.isNotBlank() }
        if (answered.isNotEmpty()) {
            val now = clock.now()
            journalDao.insertAll(
                answered.map { (question, answer) ->
                    JournalEntry(
                        kind = JournalKind.DAILY,
                        date = date,
                        question = question,
                        answer = answer,
                        createdAt = now,
                    )
                },
            )
        }

        // A finished one-shot ToDo leaves the active lists here — nothing else
        // ever set Stage.DONE, and the week-goal gate has to see it as done.
        itemRepository.retireCompletedTodos(date)

        // A growth task grows one step for every completion the evening confirms,
        // which is this moment and no other: the same reasoning that keeps the
        // harvest out of the dashboard's tick. Before `markSettled`, because that
        // mark is what stops a second run from growing the same task twice.
        growthService.advanceFor(date)

        // The day is now accounted for. Without this mark the alarm would read a
        // planned-ahead tomorrow as "phase done" and never ask again.
        planRepository.markSettled(date)

        return settlement
    }

    /**
     * Books one completion that arrived after its own day had been settled.
     *
     * The harvest belongs to the evening, and normally that is enough: something
     * ticked off during the day is paid for when the day is closed. A card
     * finished *after* that — the Listen tab's "Erledigt", used late — would
     * otherwise earn nothing at all and say nothing about why, which is the one
     * way the reward can silently go missing.
     *
     * Here rather than in the view model that calls it, so the sentence in this
     * class's own header stays true: HARVEST is written in one place. The note
     * marks it, because a ledger read a month later has to be able to tell a
     * day's harvest from something added to it afterwards.
     *
     * Returns what it booked, or zero if the day is still open — in which case
     * the ordinary settlement will pick the block up.
     */
    suspend fun harvestLate(entry: BlockWithItem): Double {
        val date = entry.block.date
        if (planRepository.findDayPlan(date)?.isSettled != true) return 0.0
        // Committed to (step 59): paid with the next settlement, as promised.
        if (planRepository.findBlock(entry.block.id)?.isCommitmentOwed == true) return 0.0
        val amount = yieldOf(entry.item, entry.block)
        if (amount != 0.0) {
            pointsRepository.record(amount, PointsReason.HARVEST, note = "$date nachgetragen")
            // The evening that would have poured it into a reward has been and
            // gone as well, so it is carried there with the same stroke.
            rewardRepository.pour(listOf(entry))
        }
        return amount
    }

    suspend fun blocksOf(date: LocalDate): List<BlockWithItem> {
        val blocks = blockDao.findForDateWithItems(date)
        // Step 60: a planning block is done by being in the evening's
        // reevaluation — it is what is happening — and asks nothing of it.
        val planning = blocks.filter { it.item.role == ItemRole.PLANNING && it.block.isOpen }
        if (planning.isEmpty()) return blocks
        val now = clock.now()
        planning.forEach { entry ->
            blockDao.upsert(entry.block.copy(completedAt = now, updatedAt = now))
        }
        return blockDao.findForDateWithItems(date)
    }
}
