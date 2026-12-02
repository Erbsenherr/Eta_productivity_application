package com.example.eta.ui.rules

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.eta.data.repository.RuleDraft
import com.example.eta.domain.model.Rule
import com.example.eta.domain.model.CommentSubject
import com.example.eta.domain.model.EvaluationUnit
import com.example.eta.domain.model.SubjectComment
import com.example.eta.domain.rules.cycleLabel
import com.example.eta.domain.rules.nextEvaluation
import com.example.eta.ui.components.EtaStepper
import com.example.eta.ui.format.formatLong
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import com.example.eta.ui.attributes.CheckRow
import com.example.eta.ui.components.ConfirmDialog
import com.example.eta.ui.components.EtaButton
import com.example.eta.ui.components.EtaButtonStyle
import com.example.eta.ui.components.EtaDialog
import com.example.eta.ui.components.EtaField
import com.example.eta.ui.components.EtaScreen
import com.example.eta.ui.components.EtaSurface
import com.example.eta.ui.components.EtaText
import com.example.eta.ui.components.EtaTextField
import com.example.eta.ui.theme.EtaTheme
import com.example.eta.ui.theme.signalRed

/** The rule in the editor: an existing one, or a new one that has no row yet. */
private data class Editing(val rule: Rule?)

/**
 * The Regelwerk tab (step 53): rules in question-and-answer form.
 *
 * A tap on a question unfolds its answer, and folds it again; holding a rule
 * opens it for changing or deleting; "Regel hinzufügen" writes a new one. The
 * rules are the user's word to themselves — nothing in the app enforces them.
 */
@Composable
fun RulesScreen(viewModel: RulesViewModel) {
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val comments by viewModel.comments.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Editing?>(null) }
    var deleting by remember { mutableStateOf<Rule?>(null) }
    // Step 60: feedback being attached to a rule.
    var commenting by remember { mutableStateOf<Rule?>(null) }
    val today = viewModel.today()

    EtaScreen(bottomInset = false) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(EtaTheme.spacing.lg),
            verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.lg),
        ) {
            Column {
                EtaText(text = "Regelwerk", style = EtaTheme.typography.title)
                EtaText(
                    text = "Was gilt, wenn …? Einmal entschieden, muss es am Tag selbst nicht " +
                        "mehr entschieden werden. Antippen zeigt die Regel, gedrückt halten " +
                        "bearbeitet oder löscht sie.",
                    style = EtaTheme.typography.caption,
                    color = EtaTheme.colors.textSecondary,
                )
            }

            EtaButton(text = "Regel hinzufügen", onClick = { editing = Editing(null) })

            if (rules.isEmpty()) {
                EtaText(
                    text = "Noch keine Regeln. Zum Beispiel: »Was passiert, wenn ich krank " +
                        "bin?« — und darunter, was dann gilt.",
                    style = EtaTheme.typography.body,
                    color = EtaTheme.colors.textMuted,
                )
            }

            // Keyed by id: an unfolded answer belongs to its rule, not to a slot.
            rules.forEach { rule ->
                key(rule.id) {
                    RuleCard(
                        rule = rule,
                        comments = comments.filter {
                            it.subject == CommentSubject.RULE && it.subjectId == rule.id
                        },
                        nextEvaluation = rule.nextEvaluation(comments, viewModel.zone),
                        today = today,
                        onLongPress = { editing = Editing(rule) },
                        onComment = { commenting = rule },
                    )
                }
            }
        }
    }

    editing?.let { current ->
        RuleEditDialog(
            rule = current.rule,
            onDismiss = { editing = null },
            onSave = { draft ->
                viewModel.save(current.rule?.id, draft)
                editing = null
            },
            onDelete = current.rule?.let { rule ->
                {
                    editing = null
                    deleting = rule
                }
            },
        )
    }

    commenting?.let { rule ->
        RuleFeedbackDialog(
            rule = rule,
            onDismiss = { commenting = null },
            onSave = { text, evaluation ->
                viewModel.comment(rule.id, text, evaluation)
                commenting = null
            },
        )
    }

    // Asked by the screen, not inside the editor: a window on top of a window.
    deleting?.let { rule ->
        ConfirmDialog(
            title = "Regel löschen?",
            message = "»${rule.question}« und was dazu festgehalten ist, sind danach weg.",
            confirm = "Löschen",
            onDismiss = { deleting = null },
            onConfirm = {
                viewModel.delete(rule.id)
                deleting = null
            },
        )
    }
}

/** One rule: the question, and the answer under it once tapped. */
@Composable
private fun RuleCard(
    rule: Rule,
    comments: List<SubjectComment>,
    nextEvaluation: LocalDate?,
    today: LocalDate,
    onLongPress: () -> Unit,
    onComment: () -> Unit,
) {
    var open by rememberSaveable(rule.id) { mutableStateOf(false) }
    // Through State: `pointerInput` keeps the lambda it launched with.
    val latestOnLongPress by rememberUpdatedState(onLongPress)

    EtaSurface(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(rule.id) {
                detectTapGestures(
                    onTap = { open = !open },
                    onLongPress = { latestOnLongPress() },
                )
            },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EtaText(
                    text = rule.question,
                    style = EtaTheme.typography.bodyStrong,
                    modifier = Modifier.weight(1f),
                )
                EtaText(
                    text = if (open) "▴" else "▾",
                    style = EtaTheme.typography.label,
                    color = EtaTheme.colors.textMuted,
                )
            }
            if (open) {
                EtaText(
                    text = rule.answer.ifBlank { "Noch nichts festgehalten." },
                    style = EtaTheme.typography.body,
                    color = if (rule.answer.isBlank()) EtaTheme.colors.textMuted else EtaTheme.colors.textSecondary,
                )
                rule.exception?.let {
                    EtaText(
                        text = "Ausnahmesituation: $it",
                        style = EtaTheme.typography.caption,
                        color = EtaTheme.colors.textSecondary,
                    )
                }
                rule.consequence?.let {
                    EtaText(
                        text = "Konsequenz: $it" +
                            if (rule.consequenceOnFreeTime) " · an die Freizeit geknüpft" else "",
                        style = EtaTheme.typography.caption,
                        color = EtaTheme.colors.signalRed,
                    )
                }
                // Step 60: the cycle, and what was said about the rule.
                val every = rule.evaluationEvery
                val unit = rule.evaluationUnit
                if (every != null && unit != null && nextEvaluation != null) {
                    EtaText(
                        text = "Evaluation ${cycleLabel(every, unit)} · " +
                            if (nextEvaluation <= today) "heute Abend fällig" else "nächste am ${nextEvaluation.formatLong()}",
                        style = EtaTheme.typography.caption,
                        color = if (nextEvaluation <= today) EtaTheme.colors.warning else EtaTheme.colors.textSecondary,
                    )
                }
                comments.take(COMMENTS_SHOWN).forEach { comment ->
                    EtaText(
                        text = "${comment.date.formatLong()}${if (comment.evaluation) " · Evaluation" else ""}: " +
                            comment.text,
                        style = EtaTheme.typography.caption,
                        color = EtaTheme.colors.textSecondary,
                    )
                }
                if (comments.size > COMMENTS_SHOWN) {
                    EtaText(
                        text = "+${comments.size - COMMENTS_SHOWN} ältere",
                        style = EtaTheme.typography.caption,
                        color = EtaTheme.colors.textMuted,
                    )
                }
                EtaButton(
                    text = "Feedback anhängen",
                    style = EtaButtonStyle.Secondary,
                    onClick = onComment,
                )
            }
        }
    }
}

/** Writing a rule, or changing one — then with deleting as the way out beside it. */
@Composable
private fun RuleEditDialog(
    rule: Rule?,
    onDismiss: () -> Unit,
    onSave: (RuleDraft) -> Unit,
    /** Null for a new rule, which has nothing to delete. */
    onDelete: (() -> Unit)?,
) {
    var question by remember(rule?.id) { mutableStateOf(rule?.question.orEmpty()) }
    var answer by remember(rule?.id) { mutableStateOf(rule?.answer.orEmpty()) }
    var exception by remember(rule?.id) { mutableStateOf(rule?.exception.orEmpty()) }
    var consequence by remember(rule?.id) { mutableStateOf(rule?.consequence.orEmpty()) }
    var onFreeTime by remember(rule?.id) { mutableStateOf(rule?.consequenceOnFreeTime ?: false) }
    var cycleEvery by remember(rule?.id) { mutableStateOf(rule?.evaluationEvery) }
    var cycleUnit by remember(rule?.id) { mutableStateOf(rule?.evaluationUnit ?: EvaluationUnit.WEEKS) }

    EtaDialog(title = if (rule == null) "Neue Regel" else "Regel bearbeiten", onDismiss = onDismiss) {
        EtaField(label = "Frage") {
            EtaTextField(
                value = question,
                onValueChange = { question = it },
                placeholder = "Was passiert, wenn …?",
            )
        }
        EtaField(label = "Regel") {
            EtaTextField(
                value = answer,
                onValueChange = { answer = it },
                placeholder = "Dann gilt …",
                singleLine = false,
            )
        }
        EtaField(label = "Ausnahmesituation", hint = "Wann gilt die Regel nicht? Optional.") {
            EtaTextField(
                value = exception,
                onValueChange = { exception = it },
                placeholder = "Außer, wenn …",
                singleLine = false,
            )
        }
        EtaField(
            label = "Konsequenz",
            hint = "Was gilt am Tag eines Verstoßes? Steht dann rot auf dem Dashboard. Optional.",
        ) {
            EtaTextField(
                value = consequence,
                onValueChange = { consequence = it },
                placeholder = "z. B. heute keine Bildschirmzeit",
                singleLine = false,
            )
        }
        if (consequence.isNotBlank()) {
            CheckRow(
                checked = onFreeTime,
                onCheckedChange = { onFreeTime = it },
                label = "An die Freizeit knüpfen",
                hint = "Am Tag des Verstoßes ist die Freizeit überall rot schraffiert und trägt " +
                    "die Konsequenz als Notiz.",
            )
        }
        // Step 60: how often the evening asks what became of the rule.
        CheckRow(
            checked = cycleEvery != null,
            onCheckedChange = { cycleEvery = if (it) 1 else null },
            label = "Evaluationszyklus",
            hint = "Bittet dich am Abend in diesem Abstand um Feedback zu der Regel. Feedback " +
                "aus dem Regelwerk-Reiter zählt auch und startet den Zyklus neu.",
        )
        cycleEvery?.let { every ->
            Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
                EtaStepper(
                    value = cycleLabel(every, cycleUnit),
                    valueWidth = 140.dp,
                    onDecrement = { cycleEvery = (every - 1).coerceAtLeast(1) },
                    onIncrement = { cycleEvery = (every + 1).coerceAtMost(MAX_CYCLE) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
                    EvaluationUnit.entries.forEach { unit ->
                        EtaButton(
                            text = unit.plural,
                            style = if (unit == cycleUnit) EtaButtonStyle.Primary else EtaButtonStyle.Secondary,
                            onClick = { cycleUnit = unit },
                        )
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            if (onDelete != null) {
                EtaButton(text = "Löschen", style = EtaButtonStyle.Secondary, onClick = onDelete)
            } else {
                EtaButton(text = "Abbrechen", style = EtaButtonStyle.Secondary, onClick = onDismiss)
            }
            Spacer(Modifier.weight(1f))
            EtaButton(
                text = "Sichern",
                enabled = question.isNotBlank(),
                onClick = {
                    onSave(
                        RuleDraft(
                            question,
                            answer,
                            exception,
                            consequence,
                            onFreeTime,
                            evaluationEvery = cycleEvery,
                            evaluationUnit = cycleUnit.takeIf { cycleEvery != null },
                        ),
                    )
                },
            )
        }
    }
}

/** How many comments a rule's card lists. */
private const val COMMENTS_SHOWN = 5

/** The longest cycle the stepper offers, in its unit. */
private const val MAX_CYCLE = 52

/**
 * Feedback on a rule, attached in the tab (step 60). For a rule with a cycle
 * it counts as the evaluation unless unticked, and starts the next cycle.
 */
@Composable
private fun RuleFeedbackDialog(
    rule: Rule,
    onDismiss: () -> Unit,
    onSave: (text: String, evaluation: Boolean) -> Unit,
) {
    var text by remember(rule.id) { mutableStateOf("") }
    val hasCycle = rule.evaluationEvery != null
    var evaluation by remember(rule.id) { mutableStateOf(hasCycle) }

    EtaDialog(title = "Feedback zur Regel", onDismiss = onDismiss) {
        EtaText(
            text = rule.question,
            style = EtaTheme.typography.bodyStrong,
        )
        EtaField(label = "Wie läuft es mit dieser Regel?") {
            EtaTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = "Hält sie? Muss sie angepasst werden?",
                singleLine = false,
            )
        }
        if (hasCycle) {
            CheckRow(
                checked = evaluation,
                onCheckedChange = { evaluation = it },
                label = "Als Evaluation werten",
                hint = "Startet den Evaluationszyklus neu.",
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            EtaButton(text = "Abbrechen", style = EtaButtonStyle.Secondary, onClick = onDismiss)
            Spacer(Modifier.weight(1f))
            EtaButton(
                text = "Sichern",
                enabled = text.isNotBlank(),
                onClick = { onSave(text, evaluation) },
            )
        }
    }
}
