package com.example.eta.domain.planning

import com.example.eta.data.local.BlockWithItem
import com.example.eta.domain.model.ContainerFill
import com.example.eta.domain.model.ContainerKind
import com.example.eta.domain.model.Item
import com.example.eta.domain.model.PlannedBlock
import com.example.eta.domain.model.Priority
import kotlin.time.Duration
import kotlinx.datetime.LocalDate

/**
 * Container-Tasks (step 60): a standing task that is a placeholder — "Uni",
 * "ToDos" — and is filled the evening before, for the next day only.
 *
 * A "ToDos" container is filled with ToDos of the week list: each becomes a
 * block of its own **inside** the container's time ([PlannedBlock.containerId]),
 * laid one after the other from its start, journeys and break included. Such a
 * block never collides with its container (`overlaps`), pays as any ToDo, is
 * ticked in "Heute anstehend" and asked about in the evening — and goes back to
 * the week list when it was not done. A "Frei" container is filled with a
 * description and, if wanted, steps.
 */

/** Whether this block is a Container-Task's occurrence. */
val BlockWithItem.isContainer: Boolean get() = item.containerKind != null

/** The time a ToDo takes inside a container: itself, its journeys and its break. */
fun Item.containerSpan(): Duration? {
    val own = estimatedDuration ?: return null
    return own + (travelBefore ?: Duration.ZERO) + (returnAfter ?: Duration.ZERO) + (breakAfter ?: Duration.ZERO)
}

/** The span a block takes inside a container, margins included. */
fun PlannedBlock.containerSpan(): Duration =
    effectiveDuration + (travelBefore ?: Duration.ZERO) + (returnAfter ?: Duration.ZERO) + (breakAfter ?: Duration.ZERO)

/** What is left of [container]'s time once [inside] — its assigned ToDos — are counted. */
fun containerRemaining(container: PlannedBlock, inside: List<PlannedBlock>): Duration {
    val used = inside.filter { !it.isDiscarded }.fold(Duration.ZERO) { sum, block -> sum + block.containerSpan() }
    return (container.effectiveDuration - used).coerceAtLeast(Duration.ZERO)
}

/**
 * The ToDos the assignment list offers: concretized, unlocked on [date], not
 * already on that day, and fitting into [remaining] whole — journeys and break
 * counted. Sorted by priority, then by name.
 */
fun containerCandidates(
    weekItems: List<Item>,
    remaining: Duration,
    date: LocalDate,
    placedIds: Set<String>,
): List<Item> = weekItems
    .filter { it.id !in placedIds && it.isConcretized && it.recurrenceRule == null }
    .filter { it.ultraHigh || it.isAvailableOn(date) }
    .filter { item -> item.containerSpan()?.let { it <= remaining } == true }
    .sortedWith(compareBy<Item>({ it.priority?.ordinal ?: Int.MAX_VALUE }, { it.name.lowercase() }))

/**
 * The priority tiers among [candidates], highest first — what the list switches
 * through. The highest is shown first; a null priority sorts last.
 */
fun containerTiers(candidates: List<Item>): List<Priority?> =
    candidates.map { it.priority }.distinct().sortedBy { it?.ordinal ?: Int.MAX_VALUE }

/**
 * Where each ToDo inside [container] starts: one after the other from the
 * container's start, each after its own journey. Returns the blocks with their
 * new start; their order is kept.
 */
fun layoutInside(container: PlannedBlock, inside: List<PlannedBlock>): List<PlannedBlock> {
    var cursor = container.startMinute()
    return inside.map { block ->
        val travel = block.travelBefore?.inWholeMinutes?.toInt() ?: 0
        val start = (cursor + travel).coerceIn(0, MINUTES_PER_DAY - 1)
        cursor += block.containerSpan().inWholeMinutes.toInt()
        block.copy(start = minuteToLocalTime(start))
    }
}

/**
 * Whether a container occurrence counts as filled for the planning gate: it
 * has a [ContainerFill] row — written when ToDos were assigned, a description
 * saved, or an empty "ToDos" container let go when nothing was left to offer.
 */
fun isFilled(container: BlockWithItem, fills: Map<String, ContainerFill>): Boolean =
    container.block.id in fills

/**
 * The containers of a day that still have to be filled before its planning can
 * be confirmed: open, not called off, without a filling.
 */
fun unfilledContainers(blocks: List<BlockWithItem>, fills: Map<String, ContainerFill>): List<BlockWithItem> =
    blocks.filter { it.isContainer && it.block.isOpen && !isFilled(it, fills) }

/** The kind's word for the gate's message. */
fun ContainerKind.fillVerb(): String = when (this) {
    ContainerKind.TODOS -> "mit ToDos füllen"
    ContainerKind.FREE -> "beschreiben"
}
