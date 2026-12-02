package com.example.eta.data.repository

import com.example.eta.data.local.RuleDao
import com.example.eta.data.local.CommentDao
import com.example.eta.domain.model.CommentSubject
import com.example.eta.domain.model.EvaluationUnit
import com.example.eta.domain.model.SubjectComment
import kotlinx.coroutines.flow.flowOf
import com.example.eta.domain.model.ItemRole
import com.example.eta.domain.model.Rule
import com.example.eta.domain.model.RuleBreach
import com.example.eta.domain.rules.withConsequenceNote
import com.example.eta.domain.rules.withoutConsequenceNote
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/** What a rule says, as the editor hands it over. */
data class RuleDraft(
    val question: String,
    val answer: String,
    val exception: String? = null,
    val consequence: String? = null,
    val consequenceOnFreeTime: Boolean = false,
    /** Step 60: the evaluation cycle, every [evaluationEvery] [evaluationUnit]s; null for none. */
    val evaluationEvery: Int? = null,
    val evaluationUnit: EvaluationUnit? = null,
)

/** The rules of the Regelwerk — see [Rule] — and the breaches reported (step 57). */
class RuleRepository(
    private val dao: RuleDao,
    private val planRepository: PlanRepository,
    private val clock: Clock = Clock.System,
    /** Step 60: comments on rules and contracts, and a rule's evaluations. */
    private val commentDao: CommentDao? = null,
) {

    fun observeComments(): Flow<List<SubjectComment>> = commentDao?.observeAll() ?: flowOf(emptyList())

    /**
     * A comment on a rule or a contract, about [date]. [evaluation] marks the
     * feedback a rule's cycle asked for, which starts its next cycle. Blank
     * text writes nothing.
     */
    suspend fun comment(subject: CommentSubject, subjectId: String, date: LocalDate, text: String, evaluation: Boolean) {
        val dao = commentDao ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        dao.upsert(
            SubjectComment(
                subject = subject,
                subjectId = subjectId,
                date = date,
                text = trimmed,
                evaluation = evaluation,
                createdAt = clock.now(),
            ),
        )
    }

    suspend fun deleteComment(id: String) {
        commentDao?.delete(id)
    }

    fun observe(): Flow<List<Rule>> = dao.observeAll()

    fun observeBreaches(): Flow<List<RuleBreach>> = dao.observeBreaches()

    /** Saves a rule: a new one, last in the list, for a null [id]; otherwise the one it names. */
    suspend fun save(id: String?, draft: RuleDraft) {
        val now = clock.now()
        val existing = id?.let { dao.find(it) }
        val consequence = draft.consequence?.trim()?.ifBlank { null }
        val fields = { rule: Rule ->
            rule.copy(
                question = draft.question.trim(),
                answer = draft.answer.trim(),
                exception = draft.exception?.trim()?.ifBlank { null },
                consequence = consequence,
                // Nothing to tie to the free time without a consequence to say.
                consequenceOnFreeTime = draft.consequenceOnFreeTime && consequence != null,
                evaluationEvery = draft.evaluationEvery?.takeIf { it > 0 && draft.evaluationUnit != null },
                evaluationUnit = draft.evaluationUnit.takeIf { (draft.evaluationEvery ?: 0) > 0 },
                updatedAt = now,
            )
        }
        dao.upsert(
            if (existing != null) {
                fields(existing)
            } else {
                fields(
                    Rule(
                        question = "",
                        answer = "",
                        position = dao.lastPosition() + 1,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            },
        )
    }

    /** A rule and every breach reported of it. */
    suspend fun delete(id: String) {
        dao.deleteBreachesOf(id)
        commentDao?.deleteFor(id)
        dao.delete(id)
    }

    /**
     * "Regelverstoß melden": [ruleId] broken on [date]. A rule tied to the free
     * time writes its consequence into the note of that day's free time —
     * once, however often it is reported.
     */
    suspend fun report(ruleId: String, date: LocalDate) {
        val rule = dao.find(ruleId) ?: return
        val now = clock.now()
        dao.upsertBreach(RuleBreach(ruleId = ruleId, date = date, createdAt = now, updatedAt = now))
        val consequence = rule.consequence ?: return
        if (!rule.consequenceOnFreeTime) return
        planRepository.addBlocks(
            planRepository.findDay(date)
                .filter { it.item.role == ItemRole.FREE_TIME }
                .map { it.block }
                .mapNotNull { block ->
                    val note = withConsequenceNote(block.note, consequence)
                    block.takeIf { note != it.note }?.copy(note = note, updatedAt = now)
                },
        )
    }

    /**
     * A report taken back. The note's line goes with it unless the same rule
     * stands reported for that day once more.
     */
    suspend fun withdraw(breachId: String) {
        val breach = dao.findBreach(breachId) ?: return
        dao.deleteBreach(breachId)
        val rule = dao.find(breach.ruleId) ?: return
        val consequence = rule.consequence ?: return
        if (!rule.consequenceOnFreeTime) return
        if (dao.breachesOn(breach.date).any { it.ruleId == rule.id }) return
        val now = clock.now()
        planRepository.addBlocks(
            planRepository.findDay(breach.date)
                .filter { it.item.role == ItemRole.FREE_TIME }
                .map { it.block }
                .mapNotNull { block ->
                    val note = withoutConsequenceNote(block.note, consequence)
                    block.takeIf { note != it.note }?.copy(note = note, updatedAt = now)
                },
        )
    }
}
