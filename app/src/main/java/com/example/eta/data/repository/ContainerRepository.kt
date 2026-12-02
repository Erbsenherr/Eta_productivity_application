package com.example.eta.data.repository

import com.example.eta.data.local.ContainerDao
import com.example.eta.data.local.PlannedBlockDao
import com.example.eta.domain.model.BlockOrigin
import com.example.eta.domain.model.ContainerFill
import com.example.eta.domain.model.ContainerStep
import com.example.eta.domain.model.Item
import com.example.eta.domain.model.PlannedBlock
import com.example.eta.domain.model.Stage
import com.example.eta.domain.model.stampedWith
import com.example.eta.domain.planning.containerRemaining
import com.example.eta.domain.planning.containerSpan
import com.example.eta.domain.planning.layoutInside
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** What a "Frei" container is filled with, as the dialog hands it over. */
data class FreeFilling(
    val description: String,
    val steps: List<String>,
    val routine: Boolean,
)

/**
 * Filling Container-Tasks (step 60) — see `domain/planning/Containers.kt`.
 *
 * A ToDo assigned is a block of its own inside the container, so everything a
 * ToDo on a day is — ticked, harvested, asked about in the evening — it is
 * without a line of its own here.
 */
class ContainerRepository(
    private val dao: ContainerDao,
    private val blockDao: PlannedBlockDao,
    private val itemRepository: ItemRepository,
    private val clock: Clock = Clock.System,
) {

    fun observeFills(): Flow<Map<String, ContainerFill>> =
        dao.observeAllFills().map { fills -> fills.associateBy { it.blockId } }

    fun observeSteps(): Flow<Map<String, List<ContainerStep>>> =
        dao.observeAllSteps().map { steps -> steps.groupBy { it.blockId } }

    /** The ToDos already inside [containerBlockId], in the order they stand. */
    private suspend fun inside(container: PlannedBlock): List<PlannedBlock> =
        blockDao.findForDateWithItems(container.date)
            .map { it.block }
            .filter { it.containerId == container.id }
            .sortedBy { it.start }

    /**
     * Assigns [item] into the container, after what is already there. Refused
     * (false) when it does not fit what is left of the container's time.
     */
    suspend fun assign(containerBlockId: String, item: Item): Boolean {
        val container = blockDao.findById(containerBlockId) ?: return false
        val span = item.containerSpan() ?: return false
        val inside = inside(container)
        if (span > containerRemaining(container, inside)) return false
        val now = clock.now()
        val block = PlannedBlock(
            itemId = item.id,
            date = container.date,
            start = container.start,
            plannedDuration = item.estimatedDuration ?: return false,
            travelBefore = item.travelBefore,
            returnAfter = item.returnAfter,
            breakAfter = item.breakAfter,
            origin = BlockOrigin.DRAGGED,
            containerId = container.id,
            createdAt = now,
            updatedAt = now,
        ).stampedWith(item)
        blockDao.upsertAll(layoutInside(container, inside + block))
        // Planned, as a card out of the revolver is: off the week list.
        itemRepository.moveTo(item, Stage.DAY)
        markFilled(container.id)
        return true
    }

    /** Takes a ToDo back out of its container, into the week list. */
    suspend fun unassign(blockId: String) {
        val block = blockDao.findById(blockId) ?: return
        val containerId = block.containerId ?: return
        blockDao.delete(block)
        itemRepository.findById(block.itemId)?.let { itemRepository.moveTo(it, Stage.WEEK) }
        val container = blockDao.findById(containerId) ?: return
        val rest = inside(container)
        if (rest.isEmpty()) {
            dao.deleteFill(containerId)
        } else {
            blockDao.upsertAll(layoutInside(container, rest))
        }
    }

    /** A "ToDos" container let go empty — offered only when nothing fits it. */
    suspend fun leaveEmpty(containerBlockId: String) = markFilled(containerBlockId)

    /** A "Frei" container's filling; steps keep their tick when their name stays. */
    suspend fun saveFree(containerBlockId: String, filling: FreeFilling) {
        val now = clock.now()
        dao.upsertFill(
            ContainerFill(
                blockId = containerBlockId,
                description = filling.description.trim(),
                routine = filling.routine,
                filledAt = dao.findFill(containerBlockId)?.filledAt ?: now,
                updatedAt = now,
            ),
        )
        val old = dao.stepsOf(containerBlockId).associateBy { it.name }
        dao.deleteSteps(containerBlockId)
        dao.upsertSteps(
            filling.steps.map { it.trim() }.filter { it.isNotEmpty() }.mapIndexed { index, name ->
                ContainerStep(
                    blockId = containerBlockId,
                    position = index,
                    name = name,
                    checkedAt = old[name]?.checkedAt,
                    createdAt = now,
                )
            },
        )
    }

    suspend fun setStepChecked(stepId: String, checked: Boolean) {
        dao.setStepChecked(stepId, if (checked) clock.now() else null)
    }

    private suspend fun markFilled(containerBlockId: String) {
        val now = clock.now()
        val existing = dao.findFill(containerBlockId)
        dao.upsertFill(existing?.copy(updatedAt = now) ?: ContainerFill(blockId = containerBlockId, filledAt = now, updatedAt = now))
    }
}
