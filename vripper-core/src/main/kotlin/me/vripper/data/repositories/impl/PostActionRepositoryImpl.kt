package me.vripper.data.repositories.impl

import kotlinx.serialization.json.Json
import me.vripper.data.repositories.PostActionRepository
import me.vripper.data.tables.PostActionTable
import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.PostProcessingAction
import me.vripper.entities.ProcessingState
import me.vripper.model.TriggerAction
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.statements.UpdateBuilder

internal class PostActionRepositoryImpl : PostActionRepository {

    private val json = Json { ignoreUnknownKeys = true }

    override fun save(postAction: PostActionEntity): PostActionEntity {
        val id = PostActionTable.insert {
            it[postIdRef] = postAction.postIdRef
            it[type] = postAction.type.name
            writeAction(it, postAction)
            it[attempts] = postAction.attempts
            it[lastError] = postAction.lastError
            it[missingFields] = json.encodeToString(postAction.missingFields)
            it[artifactPath] = postAction.artifactPath.takeIf { path -> path.isNotBlank() }
            it[artifactType] = postAction.artifactType?.name
            it[createdAt] = postAction.createdAt
            it[updatedAt] = postAction.updatedAt
        } get PostActionTable.id
        return postAction.copy(id = id.value)
    }

    override fun findByPostIdAndType(postIdRef: Long, type: PostActionType): PostActionEntity? =
        PostActionTable.selectAll().where {
            (PostActionTable.postIdRef eq postIdRef) and (PostActionTable.type eq type.name)
        }.map(::transform).firstOrNull()

    override fun findAll(): List<PostActionEntity> =
        PostActionTable.selectAll().map(::transform)

    override fun findNonTerminal(): List<PostActionEntity> =
        PostActionTable.selectAll().where {
            PostActionTable.state inList listOf(
                ActionState.AWAITING_REVIEW.name,
                ActionState.READY.name,
                ActionState.RUNNING.name,
                ProcessingState.PENDING.name,
                ProcessingState.COMPRESSING.name,
            )
        }.map(::transform)

    override fun update(postAction: PostActionEntity) {
        PostActionTable.update({ PostActionTable.id eq postAction.id }) {
            it[type] = postAction.type.name
            writeAction(it, postAction)
            it[attempts] = postAction.attempts
            it[lastError] = postAction.lastError
            it[missingFields] = json.encodeToString(postAction.missingFields)
            it[artifactPath] = postAction.artifactPath.takeIf { path -> path.isNotBlank() }
            it[artifactType] = postAction.artifactType?.name
            it[updatedAt] = postAction.updatedAt
        }
    }

    override fun deleteByPostId(postIdRef: Long) {
        PostActionTable.deleteWhere { PostActionTable.postIdRef eq postIdRef }
    }

    override fun deleteByPostIdAndType(postIdRef: Long, type: PostActionType) {
        PostActionTable.deleteWhere {
            (PostActionTable.postIdRef eq postIdRef) and (PostActionTable.type eq type.name)
        }
    }

    override fun deleteAllByPostIds(postIds: List<Long>) {
        postIds.forEach(::deleteByPostId)
    }

    private fun writeAction(update: UpdateBuilder<*>, postAction: PostActionEntity) {
        when (postAction.type) {
            PostActionType.POST_PROCESSING -> {
                update[PostActionTable.action] = postAction.processingAction.name
                update[PostActionTable.state] = postAction.processingState.name
            }

            PostActionType.TRIGGER -> {
                update[PostActionTable.action] = postAction.action.name
                update[PostActionTable.state] = postAction.state.name
            }
        }
    }

    private fun transform(row: ResultRow): PostActionEntity {
        val type = runCatching { PostActionType.valueOf(row[PostActionTable.type]) }
            .getOrDefault(PostActionType.TRIGGER)
        val rawAction = row[PostActionTable.action]
        val rawState = row[PostActionTable.state]
        val action: TriggerAction
        val state: ActionState
        val processingAction: PostProcessingAction
        val processingState: ProcessingState
        when (type) {
            PostActionType.POST_PROCESSING -> {
                action = TriggerAction.NONE
                state = ActionState.NONE
                processingAction = runCatching { PostProcessingAction.valueOf(rawAction) }
                    .getOrDefault(PostProcessingAction.NONE)
                processingState = runCatching { ProcessingState.valueOf(rawState) }
                    .getOrDefault(ProcessingState.NONE)
            }

            PostActionType.TRIGGER -> {
                action = runCatching { TriggerAction.valueOf(rawAction) }.getOrDefault(TriggerAction.NONE)
                state = runCatching { ActionState.valueOf(rawState) }.getOrDefault(ActionState.NONE)
                processingAction = PostProcessingAction.NONE
                processingState = ProcessingState.NONE
            }
        }
        val missingFields = row[PostActionTable.missingFields]
        return PostActionEntity(
            id = row[PostActionTable.id].value,
            postIdRef = row[PostActionTable.postIdRef],
            type = type,
            action = action,
            state = state,
            processingAction = processingAction,
            processingState = processingState,
            attempts = row[PostActionTable.attempts],
            lastError = row[PostActionTable.lastError],
            missingFields = if (missingFields.isBlank()) emptyList() else json.decodeFromString(missingFields),
            artifactPath = row[PostActionTable.artifactPath].orEmpty(),
            artifactType = row[PostActionTable.artifactType]
                ?.let { runCatching { ArtifactType.valueOf(it) }.getOrNull() },
            createdAt = row[PostActionTable.createdAt],
            updatedAt = row[PostActionTable.updatedAt],
        )
    }
}
