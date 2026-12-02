package com.example.eta.domain.rules

import com.example.eta.domain.model.CommentSubject
import com.example.eta.domain.model.EvaluationUnit
import com.example.eta.domain.model.Rule
import com.example.eta.domain.model.SubjectComment
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/** The period of a cycle: every [every] [unit]s. */
fun cyclePeriod(every: Int, unit: EvaluationUnit): DatePeriod = when (unit) {
    EvaluationUnit.DAYS -> DatePeriod(days = every)
    EvaluationUnit.WEEKS -> DatePeriod(days = every * 7)
    EvaluationUnit.MONTHS -> DatePeriod(months = every)
}

/**
 * When a rule's evaluation is next due (step 60): one period after the last
 * evaluation given, or after the rule was written when there is none. Null for
 * a rule without a cycle.
 */
fun Rule.nextEvaluation(comments: List<SubjectComment>, timeZone: TimeZone): LocalDate? {
    val every = evaluationEvery?.takeIf { it > 0 } ?: return null
    val unit = evaluationUnit ?: return null
    val last = comments
        .filter { it.subject == CommentSubject.RULE && it.subjectId == id && it.evaluation }
        .maxOfOrNull { it.date }
        ?: createdAt.toLocalDateTime(timeZone).date
    return last.plus(cyclePeriod(every, unit))
}

/** Whether the evening of [today] asks for the rule's feedback. */
fun Rule.evaluationDue(today: LocalDate, comments: List<SubjectComment>, timeZone: TimeZone): Boolean =
    nextEvaluation(comments, timeZone)?.let { it <= today } ?: false

/** "alle 2 Wochen", "jeden Tag", "jeden Monat". */
fun cycleLabel(every: Int, unit: EvaluationUnit): String =
    if (every == 1) {
        when (unit) {
            EvaluationUnit.DAYS -> "jeden Tag"
            EvaluationUnit.WEEKS -> "jede Woche"
            EvaluationUnit.MONTHS -> "jeden Monat"
        }
    } else {
        "alle $every ${unit.plural}"
    }
