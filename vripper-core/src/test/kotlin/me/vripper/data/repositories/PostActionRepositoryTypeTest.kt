package me.vripper.data.repositories

import me.vripper.data.repositories.impl.PostActionRepositoryImpl
import me.vripper.data.tables.PostActionTable
import me.vripper.data.tables.PostTable
import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.PostProcessingAction
import me.vripper.entities.ProcessingState
import me.vripper.entities.Status
import me.vripper.model.TriggerAction
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PostActionRepositoryTypeTest {

    private fun connect() {
        Database.connect("jdbc:sqlite::memory:", "org.sqlite.JDBC")
    }

    private fun insertPost(id: Long) {
        PostTable.insert {
            it[PostTable.id] = id
            it[done] = 0
            it[hosts] = ""
            it[outputPath] = "/tmp"
            it[folderName] = "folder-$id"
            it[postId] = id
            it[status] = Status.FINISHED.name
            it[threadId] = 1
            it[postTitle] = "title"
            it[threadTitle] = "thread"
            it[forum] = "forum"
            it[total] = 0
            it[url] = "url"
            it[token] = "token"
            it[downloaded] = 0
            it[size] = 0
        }
    }

    @Test
    fun `post can have a trigger and a post-processing action`() {
        connect()
        transaction {
            SchemaUtils.create(PostTable, PostActionTable)
            insertPost(1)
            val repository = PostActionRepositoryImpl()

            repository.save(
                PostActionEntity(
                    postIdRef = 1,
                    type = PostActionType.TRIGGER,
                    action = TriggerAction.MOVE,
                    state = ActionState.READY,
                )
            )
            repository.save(
                PostActionEntity(
                    postIdRef = 1,
                    type = PostActionType.POST_PROCESSING,
                    processingAction = PostProcessingAction.COMPRESS,
                    processingState = ProcessingState.PENDING,
                )
            )

            assertEquals(2, repository.findAll().count { it.postIdRef == 1L })

            val trigger = repository.findByPostIdAndType(1, PostActionType.TRIGGER)
            assertNotNull(trigger)
            assertEquals(TriggerAction.MOVE, trigger?.action)
            assertEquals(ActionState.READY, trigger?.state)

            val processing = repository.findByPostIdAndType(1, PostActionType.POST_PROCESSING)
            assertNotNull(processing)
            assertEquals(PostProcessingAction.COMPRESS, processing?.processingAction)
            assertEquals(ProcessingState.PENDING, processing?.processingState)

            repository.update(
                processing!!.copy(
                    processingState = ProcessingState.DONE,
                    artifactPath = "/tmp/folder-1.zip",
                    artifactType = ArtifactType.ZIP,
                )
            )
            val updated = repository.findByPostIdAndType(1, PostActionType.POST_PROCESSING)
            assertEquals(ProcessingState.DONE, updated?.processingState)
            assertEquals("/tmp/folder-1.zip", updated?.artifactPath)
            assertEquals(ArtifactType.ZIP, updated?.artifactType)

            repository.update(
                trigger!!.copy(
                    state = ActionState.DONE,
                    artifactPath = "/tmp/moved/folder-1.zip",
                    artifactType = ArtifactType.ZIP,
                )
            )
            val updatedTrigger = repository.findByPostIdAndType(1, PostActionType.TRIGGER)
            assertEquals(ActionState.DONE, updatedTrigger?.state)
            assertEquals("/tmp/moved/folder-1.zip", updatedTrigger?.artifactPath)
            assertEquals(ArtifactType.ZIP, updatedTrigger?.artifactType)

            repository.deleteByPostIdAndType(1, PostActionType.TRIGGER)
            assertNull(repository.findByPostIdAndType(1, PostActionType.TRIGGER))
            assertNotNull(repository.findByPostIdAndType(1, PostActionType.POST_PROCESSING))
        }
    }
}
