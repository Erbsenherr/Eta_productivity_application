package com.example.eta.ui.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.example.eta.data.repository.FreeFilling
import com.example.eta.domain.model.ContainerKind
import com.example.eta.domain.model.Item
import com.example.eta.domain.model.Priority
import com.example.eta.domain.planning.containerCandidates
import com.example.eta.domain.planning.containerSpan
import com.example.eta.domain.planning.containerTiers
import com.example.eta.domain.planning.endMinute
import com.example.eta.domain.planning.minuteToLocalTime
import com.example.eta.ui.attributes.CheckRow
import com.example.eta.ui.components.EtaButton
import com.example.eta.ui.components.EtaButtonStyle
import com.example.eta.ui.components.EtaDialog
import com.example.eta.ui.components.EtaField
import com.example.eta.ui.components.EtaSurface
import com.example.eta.ui.components.EtaText
import com.example.eta.ui.components.EtaTextField
import com.example.eta.ui.format.formatClock
import com.example.eta.ui.format.formatLong
import com.example.eta.ui.format.formatShort
import com.example.eta.ui.theme.EtaTheme
import kotlinx.datetime.LocalDate

/**
 * The day's Container-Tasks above the footer (step 60): each with what fills
 * it, and the button that fills it. While one of tomorrow's is empty the day
 * cannot be confirmed, and this says so.
 */
@Composable
fun ContainerBar(
    containers: List<ContainerState>,
    blocking: Boolean,
    onOpen: (String) -> Unit,
) {
    if (containers.isEmpty()) return
    EtaSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EtaTheme.spacing.lg),
        borderColor = if (blocking) EtaTheme.colors.warning else EtaTheme.colors.border,
        contentPadding = EtaTheme.spacing.md,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            if (blocking) {
                EtaText(
                    text = "Erst die Container füllen, dann lässt sich der Tag bestätigen.",
                    style = EtaTheme.typography.caption,
                    color = EtaTheme.colors.warning,
                )
            }
            containers.forEach { container ->
                key(container.entry.block.id) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            EtaText(
                                text = "${container.entry.item.name} · ${container.entry.block.start.formatClock()}",
                                style = EtaTheme.typography.bodyStrong,
                            )
                            EtaText(
                                text = containerSummary(container),
                                style = EtaTheme.typography.caption,
                                color = if (container.filled) EtaTheme.colors.textSecondary else EtaTheme.colors.warning,
                            )
                        }
                        EtaButton(
                            text = if (container.filled) "Ändern" else "Füllen",
                            style = if (container.filled) EtaButtonStyle.Secondary else EtaButtonStyle.Primary,
                            onClick = { onOpen(container.entry.block.id) },
                        )
                    }
                }
            }
        }
    }
}

private fun containerSummary(container: ContainerState): String = when {
    !container.filled -> "Noch leer — ${container.kind.label}"
    container.kind == ContainerKind.TODOS && container.inside.isEmpty() -> "Leer gelassen"
    container.kind == ContainerKind.TODOS ->
        "${container.inside.size} ToDo${if (container.inside.size == 1) "" else "s"} · " +
            "${container.remaining.formatShort()} frei"
    else -> container.fill?.description?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: "${container.steps.size} Schritte"
}

/**
 * Filling a "ToDos" container (step 60): what is in it, with the way back out,
 * and the week's ToDos that still fit — journeys and break counted — one
 * priority at a time, the highest first, switched by hand.
 */
@Composable
fun ContainerTodosDialog(
    container: ContainerState,
    pool: List<Item>,
    date: LocalDate,
    onAssign: (Item) -> Unit,
    onUnassign: (String) -> Unit,
    onLeaveEmpty: () -> Unit,
    onTopUpWeek: () -> Unit,
    onDismiss: () -> Unit,
) {
    val remaining = container.remaining
    val candidates = containerCandidates(pool, remaining, date, placedIds = emptySet())
    val tiers = containerTiers(candidates)
    var tierIndex by remember(container.entry.block.id) { mutableStateOf(0) }
    val index = tierIndex.coerceIn(0, (tiers.size - 1).coerceAtLeast(0))
    val shown: List<Item> = tiers.getOrNull(index)?.let { tier -> candidates.filter { it.priority == tier } }
        ?: candidates.filter { it.priority == null }

    EtaDialog(title = container.entry.item.name, onDismiss = onDismiss) {
        val block = container.entry.block
        EtaText(
            text = "${date.formatLong()} · ${block.start.formatClock()} – " +
                "${minuteToLocalTime(block.endMinute()).formatClock()} · noch ${remaining.formatShort()} frei",
            style = EtaTheme.typography.caption,
            color = EtaTheme.colors.textSecondary,
        )

        if (container.inside.isNotEmpty()) {
            EtaField(label = "Im Container") {
                Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.xs)) {
                    container.inside.forEach { inside ->
                        key(inside.block.id) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                EtaText(
                                    text = "${inside.block.start.formatClock()} · ${inside.item.name} · " +
                                        inside.block.containerSpan().formatShort(),
                                    style = EtaTheme.typography.body,
                                    modifier = Modifier.weight(1f),
                                )
                                EtaButton(
                                    text = "×",
                                    style = EtaButtonStyle.Secondary,
                                    onClick = { onUnassign(inside.block.id) },
                                )
                            }
                        }
                    }
                }
            }
        }

        EtaField(
            label = "Aus der Wochenliste",
            hint = "Nur was noch hineinpasst — Anfahrt, Rückfahrt und Pause zählen mit. " +
                "Antippen fügt hinzu.",
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
                if (tiers.size > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EtaButton(
                            text = "‹",
                            style = EtaButtonStyle.Secondary,
                            enabled = index > 0,
                            onClick = { tierIndex = index - 1 },
                        )
                        EtaText(
                            text = tierLabel(tiers[index]),
                            style = EtaTheme.typography.label,
                            color = EtaTheme.colors.accent,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = EtaTheme.spacing.sm),
                        )
                        EtaButton(
                            text = "›",
                            style = EtaButtonStyle.Secondary,
                            enabled = index < tiers.lastIndex,
                            onClick = { tierIndex = index + 1 },
                        )
                    }
                } else if (tiers.size == 1) {
                    EtaText(
                        text = tierLabel(tiers[0]),
                        style = EtaTheme.typography.label,
                        color = EtaTheme.colors.accent,
                    )
                }
                if (shown.isEmpty()) {
                    EtaText(
                        text = "Nichts aus der Wochenliste passt mehr hinein.",
                        style = EtaTheme.typography.body,
                        color = EtaTheme.colors.textMuted,
                    )
                }
                shown.forEach { item ->
                    key(item.id) {
                        EtaText(
                            text = "+ ${item.name} · ${item.containerSpan()?.formatShort().orEmpty()}",
                            style = EtaTheme.typography.body,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onAssign(item) }
                                .padding(vertical = EtaTheme.spacing.xs),
                        )
                    }
                }
                // The shortcut the user asked for: an empty week list is filled
                // from here rather than by leaving the planning.
                EtaButton(
                    text = "Wochenliste füllen",
                    style = EtaButtonStyle.Secondary,
                    onClick = onTopUpWeek,
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            // Empty is a filling only when nothing at all is left to offer.
            if (container.inside.isEmpty() && candidates.isEmpty()) {
                EtaButton(text = "Leer lassen", style = EtaButtonStyle.Secondary, onClick = onLeaveEmpty)
            }
            Spacer(Modifier.weight(1f))
            EtaButton(text = "Fertig", onClick = onDismiss)
        }
    }
}

private fun tierLabel(priority: Priority?): String = priority?.formatLong() ?: "Ohne Priorität"

/**
 * Filling a "Frei" container (step 60): a description of what the time is for,
 * and steps if wanted — ticked on the day, one at a time in Routine-Modus.
 */
@Composable
fun ContainerFreeDialog(
    container: ContainerState,
    onSave: (FreeFilling) -> Unit,
    onDismiss: () -> Unit,
) {
    val id = container.entry.block.id
    var description by remember(id) { mutableStateOf(container.fill?.description.orEmpty()) }
    var steps by remember(id) { mutableStateOf(container.steps.map { it.name }) }
    var routine by remember(id) { mutableStateOf(container.fill?.routine ?: false) }

    EtaDialog(title = container.entry.item.name, onDismiss = onDismiss) {
        EtaField(label = "Was steht an?", hint = "Gilt nur für diesen einen Tag.") {
            EtaTextField(
                value = description,
                onValueChange = { description = it },
                placeholder = "z. B. Vorlesung Analysis, danach Übungsblatt",
                singleLine = false,
            )
        }
        EtaField(label = "Schritte (optional)") {
            Column(verticalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
                steps.forEachIndexed { index, step ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EtaTextField(
                            value = step,
                            onValueChange = { text -> steps = steps.toMutableList().also { it[index] = text } },
                            placeholder = "Schritt ${index + 1}",
                            modifier = Modifier.weight(1f),
                        )
                        EtaButton(
                            text = "×",
                            style = EtaButtonStyle.Secondary,
                            onClick = { steps = steps.toMutableList().also { it.removeAt(index) } },
                        )
                    }
                }
                EtaButton(
                    text = "Schritt hinzufügen",
                    style = EtaButtonStyle.Secondary,
                    onClick = { steps = steps + "" },
                )
            }
        }
        if (steps.any { it.isNotBlank() }) {
            CheckRow(
                checked = routine,
                onCheckedChange = { routine = it },
                label = "Routine-Modus",
                hint = "Die Schritte erscheinen einer nach dem anderen.",
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(EtaTheme.spacing.sm)) {
            EtaButton(text = "Abbrechen", style = EtaButtonStyle.Secondary, onClick = onDismiss)
            Spacer(Modifier.weight(1f))
            EtaButton(
                text = "Sichern",
                enabled = description.isNotBlank() || steps.any { it.isNotBlank() },
                onClick = { onSave(FreeFilling(description, steps, routine)) },
            )
        }
    }
}
