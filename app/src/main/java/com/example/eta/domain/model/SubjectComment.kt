package com.example.eta.domain.model

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.util.UUID
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/** What a [SubjectComment] is about. */
enum class CommentSubject { RULE, CONTRACT }

/**
 * A comment on a rule or a contract (step 60), written in the evening's journal
 * or attached in the Regelwerk tab. [evaluation] marks the feedback a rule's
 * evaluation cycle asked for — the one that starts its next cycle. [subjectId]
 * is a plain column: deleting a rule deletes its comments by hand.
 */
@Entity(tableName = "subject_comments", indices = [Index("subjectId")])
data class SubjectComment(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val subject: CommentSubject,
    val subjectId: String,
    /** The day the comment is about — the evening's day. */
    val date: LocalDate,
    val text: String,
    val evaluation: Boolean = false,
    val createdAt: Instant,
)
