package com.example.eta.data.local

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.example.eta.domain.model.ContainerFill
import com.example.eta.domain.model.ContainerStep
import com.example.eta.domain.model.SubjectComment
import kotlinx.coroutines.flow.Flow

/** How Container-Tasks were filled (step 60). */
@Dao
interface ContainerDao {

    @Upsert
    suspend fun upsertFill(fill: ContainerFill)

    @Query("SELECT * FROM container_fills WHERE blockId = :blockId")
    suspend fun findFill(blockId: String): ContainerFill?

    @Query("SELECT * FROM container_fills WHERE blockId IN (:blockIds)")
    fun observeFills(blockIds: List<String>): Flow<List<ContainerFill>>

    @Query("SELECT * FROM container_fills")
    fun observeAllFills(): Flow<List<ContainerFill>>

    @Query("DELETE FROM container_fills WHERE blockId = :blockId")
    suspend fun deleteFill(blockId: String)

    @Upsert
    suspend fun upsertSteps(steps: List<ContainerStep>)

    @Query("SELECT * FROM container_steps ORDER BY blockId, position")
    fun observeAllSteps(): Flow<List<ContainerStep>>

    @Query("SELECT * FROM container_steps WHERE blockId = :blockId ORDER BY position")
    suspend fun stepsOf(blockId: String): List<ContainerStep>

    @Query("DELETE FROM container_steps WHERE blockId = :blockId")
    suspend fun deleteSteps(blockId: String)

    @Query("UPDATE container_steps SET checkedAt = :checkedAt WHERE id = :id")
    suspend fun setStepChecked(id: String, checkedAt: kotlin.time.Instant?)

}

/** Comments on rules and contracts, and a rule's evaluations (step 60). */
@Dao
interface CommentDao {

    @Upsert
    suspend fun upsert(comment: SubjectComment)

    @Query("SELECT * FROM subject_comments ORDER BY date DESC, createdAt DESC")
    fun observeAll(): Flow<List<SubjectComment>>

    @Query("SELECT * FROM subject_comments WHERE date = :date")
    fun observeOn(date: kotlinx.datetime.LocalDate): Flow<List<SubjectComment>>

    @Query("DELETE FROM subject_comments WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM subject_comments WHERE subjectId = :subjectId")
    suspend fun deleteFor(subjectId: String)

}
