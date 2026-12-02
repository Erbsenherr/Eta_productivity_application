package com.example.eta.domain

import com.example.eta.data.local.BlockWithItem
import com.example.eta.domain.model.BlockOrigin
import com.example.eta.domain.model.Category
import com.example.eta.domain.model.CommentSubject
import com.example.eta.domain.model.ContainerKind
import com.example.eta.domain.model.EvaluationUnit
import com.example.eta.domain.model.Item
import com.example.eta.domain.model.ItemRole
import com.example.eta.domain.model.PlannedBlock
import com.example.eta.domain.model.Priority
import com.example.eta.domain.model.RecurrenceRule
import com.example.eta.domain.model.Rule
import com.example.eta.domain.model.Stage
import com.example.eta.domain.model.SubjectComment
import com.example.eta.domain.planning.Lane
import com.example.eta.domain.planning.LaneSpan
import com.example.eta.domain.planning.TIMER_NUDGE_EVERY
import com.example.eta.domain.planning.canPlace
import com.example.eta.domain.planning.containerCandidates
import com.example.eta.domain.planning.containerRemaining
import com.example.eta.domain.planning.laneLayout
import com.example.eta.domain.planning.layoutInside
import com.example.eta.domain.planning.snoozedFrom
import com.example.eta.domain.planning.startsAt
import com.example.eta.domain.planning.timerNudges
import com.example.eta.domain.reward.yieldOf
import com.example.eta.domain.rules.evaluationDue
import com.example.eta.domain.setup.UserSetup
import com.example.eta.domain.setup.planningItems
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Step 60: lanes, the timer nudge, snoozes, planning blocks, containers, a rule's cycle. */
class Step60Test {

    private val now = Instant.parse("2026-12-01T08:00:00Z")
    private val date = LocalDate(2026, 12, 2)
    private val zone = TimeZone.UTC

    private fun block(item: Item, start: LocalTime, length: Duration = 1.hours, containerId: String? = null) =
        PlannedBlock(
            itemId = item.id,
            date = date,
            start = start,
            plannedDuration = length,
            origin = BlockOrigin.DRAGGED,
            containerId = containerId,
            createdAt = now,
            updatedAt = now,
        )

    private fun todo(name: String, length: Duration, priority: Priority = Priority.MUST) =
        Item.newQuickTodo(name, now).copy(
            stage = Stage.WEEK,
            category = Category.FOKUS,
            priority = priority,
            estimatedDuration = length,
        )

    // --- Side by side ---------------------------------------------------------------

    @Test
    fun `blocks that touch nothing keep the whole width`() {
        val lanes = laneLayout(listOf(LaneSpan("a", 0, 60), LaneSpan("b", 60, 120)))
        assertEquals(Lane(0, 1), lanes["a"])
        assertEquals(Lane(0, 1), lanes["b"])
    }

    @Test
    fun `colliding blocks stand beside each other`() {
        val lanes = laneLayout(
            listOf(LaneSpan("a", 0, 120), LaneSpan("b", 60, 90), LaneSpan("c", 90, 150), LaneSpan("d", 200, 230)),
        )
        assertEquals(Lane(0, 2), lanes["a"])
        assertEquals(Lane(1, 2), lanes["b"])
        // c reuses b's column once b has ended.
        assertEquals(Lane(1, 2), lanes["c"])
        assertEquals(Lane(0, 1), lanes["d"])
    }

    // --- The timer nudge ------------------------------------------------------------

    @Test
    fun `an unstarted timer task asks every five minutes until its end`() {
        val item = todo("Lesen", 30.minutes).copy(timerTask = true, recurrenceRule = RecurrenceRule.Daily)
        val entry = BlockWithItem(block(item, LocalTime(10, 0), 30.minutes), item)
        val nudges = timerNudges(entry, zone)
        val start = entry.block.startsAt(zone)
        assertEquals((1..5).map { start + TIMER_NUDGE_EVERY * it }, nudges)
    }

    @Test
    fun `a snooze holds the nudges back and a started timer stops them`() {
        val item = todo("Lesen", 30.minutes).copy(timerTask = true, recurrenceRule = RecurrenceRule.Daily)
        val entry = BlockWithItem(block(item, LocalTime(10, 0), 30.minutes), item)
        val start = entry.block.startsAt(zone)
        val snoozed = timerNudges(entry, zone, snoozedUntil = start + 17.minutes)
        assertEquals(listOf(start + 20.minutes, start + 25.minutes), snoozed)

        val started = entry.copy(block = entry.block.copy(timerGoal = 30.minutes))
        assertTrue(timerNudges(started, zone).isEmpty())
    }

    @Test
    fun `a planning snooze lasts what was chosen`() {
        assertEquals(now + 30.minutes, snoozedFrom(now, 30))
        assertEquals(now + 5.minutes, snoozedFrom(now))
    }

    // --- The planning blocks --------------------------------------------------------

    @Test
    fun `the planning phases stand in the plan as long as the setup says`() {
        val setup = UserSetup.draft(now).copy(planningDuration = 20.minutes)
        val items = setup.planningItems(now)
        assertEquals(2, items.size)
        assertTrue(items.all { it.role == ItemRole.PLANNING && it.estimatedDuration == 20.minutes })
        assertEquals(setup.dailyPlanningTime, items.first().startTime)
        assertTrue(setup.copy(planningDuration = Duration.ZERO).planningItems(now).isEmpty())
    }

    // --- Containers -----------------------------------------------------------------

    @Test
    fun `only todos that still fit are offered, journeys counted`() {
        val small = todo("Klein", 30.minutes)
        val travelling = todo("Mit Weg", 45.minutes).copy(travelBefore = 15.minutes, returnAfter = 15.minutes)
        val big = todo("Groß", 2.hours)
        val offered = containerCandidates(listOf(small, travelling, big), 1.hours + 30.minutes, date, emptySet())
        assertEquals(listOf("Klein"), offered.map { it.name }.filter { it == "Klein" })
        assertFalse(offered.any { it.name == "Groß" })
        // 45 + 15 + 15 = 75 minutes, inside 90.
        assertTrue(offered.any { it.name == "Mit Weg" })
        assertFalse(containerCandidates(listOf(travelling), 1.hours, date, emptySet()).any())
    }

    @Test
    fun `todos inside a container are laid one after the other and never collide with it`() {
        val uni = todo("Uni", 2.hours).copy(containerKind = ContainerKind.TODOS, recurrenceRule = RecurrenceRule.Daily)
        val container = block(uni, LocalTime(9, 0), 2.hours)
        val a = block(todo("A", 30.minutes), LocalTime(0, 0), 30.minutes, container.id)
        val b = block(todo("B", 45.minutes), LocalTime(0, 0), 45.minutes, container.id).copy(travelBefore = 15.minutes)
        val laid = layoutInside(container, listOf(a, b))
        assertEquals(LocalTime(9, 0), laid[0].start)
        assertEquals(LocalTime(9, 45), laid[1].start)
        assertEquals(30.minutes, containerRemaining(container, laid))
        assertTrue(canPlace(listOf(container), laid[0]))
        assertEquals(0.0, yieldOf(uni, container), 0.0)
    }

    // --- A rule's evaluation cycle --------------------------------------------------

    @Test
    fun `a rule asks for feedback once its cycle has come round`() {
        val written = Instant.parse("2026-11-01T10:00:00Z")
        val rule = Rule(
            question = "Was, wenn ich krank bin?",
            answer = "Dann ruhe ich mich aus.",
            evaluationEvery = 2,
            evaluationUnit = EvaluationUnit.WEEKS,
            position = 0,
            createdAt = written,
            updatedAt = written,
        )
        assertFalse(rule.evaluationDue(LocalDate(2026, 11, 14), emptyList(), zone))
        assertTrue(rule.evaluationDue(LocalDate(2026, 11, 15), emptyList(), zone))
        val feedback = SubjectComment(
            subject = CommentSubject.RULE,
            subjectId = rule.id,
            date = LocalDate(2026, 11, 15),
            text = "Hält.",
            evaluation = true,
            createdAt = written,
        )
        assertFalse(rule.evaluationDue(LocalDate(2026, 11, 20), listOf(feedback), zone))
        assertTrue(rule.evaluationDue(LocalDate(2026, 11, 29), listOf(feedback), zone))
        assertFalse(rule.copy(evaluationEvery = null).evaluationDue(LocalDate(2027, 1, 1), emptyList(), zone))
    }
}
