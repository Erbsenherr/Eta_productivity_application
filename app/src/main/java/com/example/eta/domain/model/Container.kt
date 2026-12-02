package com.example.eta.domain.model

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.util.UUID
import kotlin.time.Instant

/**
 * A Container-Task (step 60): a standing task that is a placeholder — "Uni",
 * "ToDos" — filled the evening before for the next day only.
 */
enum class ContainerKind(val label: String) {
    /** Filled with ToDos of the week list that fit into its time. */
    TODOS("ToDos"),

    /** Filled with a description, and steps if wanted. */
    FREE("Frei"),
}

/**
 * How one container occurrence was filled (step 60), keyed by its block.
 *
 * For a "ToDos" container the ToDos themselves are blocks pointing at the
 * container ([PlannedBlock.containerId]); this row only says it was filled. For
 * a "Frei" one, [description] is the filling and [ContainerStep]s the optional
 * steps; [routine] shows them one at a time.
 */
@Entity(tableName = "container_fills")
data class ContainerFill(
    @PrimaryKey val blockId: String,
    val description: String = "",
    val routine: Boolean = false,
    val filledAt: Instant,
    val updatedAt: Instant,
)

/** One step of a "Frei" container's filling, ticked on its day. */
@Entity(tableName = "container_steps", indices = [Index("blockId")])
data class ContainerStep(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val blockId: String,
    val position: Int,
    val name: String,
    val checkedAt: Instant? = null,
    val createdAt: Instant,
)
