package me.vripper.data.repositories.impl

import me.vripper.data.repositories.PostRepository
import me.vripper.data.tables.PostRevisionTable
import me.vripper.data.tables.PostTable
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.utilities.ApplicationProperties
import me.vripper.utilities.PathUtils
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import java.nio.file.Path
import java.sql.Connection

internal class PostRepositoryImpl(
    private val portableDir: Path? = ApplicationProperties.PORTABLE_DIR,
) : PostRepository {

    private val delimiter = ";"
    private val maxQueryParameters = 500

    override fun save(postEntities: List<PostEntity>): List<PostEntity> {
        return PostTable.batchInsert(postEntities, shouldReturnGeneratedValues = true) { post ->
            this[PostTable.status] = post.status.name
            this[PostTable.done] = post.done
            this[PostTable.total] = post.total
            this[PostTable.hosts] = post.hosts.joinToString(delimiter)
            this[PostTable.outputPath] = PathUtils.toSavedPath(post.downloadDirectory, portableDir)
            this[PostTable.folderName] = post.folderName
            this[PostTable.postId] = post.vgPostId
            this[PostTable.threadId] = post.vgThreadId
            this[PostTable.postTitle] = post.postTitle
            this[PostTable.threadTitle] = post.threadTitle
            this[PostTable.forum] = post.forum
            this[PostTable.prefixId] = post.prefixId
            this[PostTable.url] = post.url
            this[PostTable.token] = post.token
            this[PostTable.addedAt] = post.addedOn
            this[PostTable.size] = post.size
            this[PostTable.downloaded] = post.downloaded
            this[PostTable.author] = post.author
            this[PostTable.userId] = post.userId
            this[PostTable.postDate] = post.postDate
            this[PostTable.edited] = post.edited
            this[PostTable.revision] = post.revision
        }.map(::transform)
    }

    override fun findCompleted(): List<Long> {
        return PostTable.select(PostTable.id).where {
            (PostTable.status eq Status.FINISHED.name) and (PostTable.done greaterEq PostTable.total)
        }.map { it[PostTable.id].value }
    }

    override fun findById(id: Long): PostEntity? {
        val result = PostTable.selectAll().where {
            PostTable.id eq id
        }.map { transform(it) }
        return result.firstOrNull()
    }

    override fun findByIds(ids: List<Long>): List<PostEntity> {
        return ids.distinct().chunked(maxQueryParameters).flatMap { chunk ->
            PostTable.selectAll().where { PostTable.id inList chunk }.map { transform(it) }
        }
    }

    override fun findAll(): List<PostEntity> {
        return PostTable.selectAll().map { transform(it) }
    }

    override fun findAllIds(): List<Long> {
        return PostTable.select(PostTable.id).map { it[PostTable.id].value }
    }

    override fun existByPostEntityId(postEntityId: Long): Boolean {
        return PostTable.select(PostTable.id).where { PostTable.id eq postEntityId }.count() > 0
    }

    override fun existByPostId(postId: Long): Boolean {
        return PostTable.select(PostTable.postId).where { PostTable.postId eq postId }.count() > 0
    }

    override fun update(postEntity: PostEntity) {
        PostTable.update({ PostTable.id eq postEntity.id }) {
            it[status] = postEntity.status.name
            it[done] = postEntity.done
            it[size] = postEntity.size
            it[downloaded] = postEntity.downloaded
            it[folderName] = postEntity.folderName
            it[outputPath] = PathUtils.toSavedPath(postEntity.downloadDirectory, portableDir)
            it[prefixId] = postEntity.prefixId
            it[author] = postEntity.author
            it[userId] = postEntity.userId
            it[postDate] = postEntity.postDate
            it[edited] = postEntity.edited
            it[revision] = postEntity.revision
        }
    }

    override fun update(postEntities: List<PostEntity>) {
        PostTable.batchUpsert(postEntities, shouldReturnGeneratedValues = false) { post ->
            this[PostTable.id] = post.id
            this[PostTable.status] = post.status.name
            this[PostTable.done] = post.done
            this[PostTable.total] = post.total
            this[PostTable.hosts] = post.hosts.joinToString(delimiter)
            this[PostTable.outputPath] = PathUtils.toSavedPath(post.downloadDirectory, portableDir)
            this[PostTable.folderName] = post.folderName
            this[PostTable.postId] = post.vgPostId
            this[PostTable.threadId] = post.vgThreadId
            this[PostTable.postTitle] = post.postTitle
            this[PostTable.threadTitle] = post.threadTitle
            this[PostTable.forum] = post.forum
            this[PostTable.prefixId] = post.prefixId
            this[PostTable.url] = post.url
            this[PostTable.token] = post.token
            this[PostTable.size] = post.size
            this[PostTable.downloaded] = post.downloaded
            this[PostTable.addedAt] = post.addedOn
            this[PostTable.author] = post.author
            this[PostTable.userId] = post.userId
            this[PostTable.postDate] = post.postDate
            this[PostTable.edited] = post.edited
            this[PostTable.revision] = post.revision
        }
    }

    override fun deleteAll(postEntityIds: List<Long>) {
        if (postEntityIds.isEmpty()) {
            return
        }
        val conn = TransactionManager.current().connection.connection as Connection
        conn.prepareStatement("CREATE TEMPORARY TABLE IF NOT EXISTS POSTS_DELETE(ID BIGINT PRIMARY KEY)")
            .use {
                it.execute()
            }

        conn.prepareStatement("DELETE FROM POSTS_DELETE").use {
            it.execute()
        }

        conn.prepareStatement("INSERT INTO POSTS_DELETE VALUES ( ? )").use { ps ->
            postEntityIds.forEach {
                ps.setLong(1, it)
                ps.addBatch()
            }
            ps.executeBatch()
        }

        conn.prepareStatement("DELETE FROM POST WHERE ID IN (SELECT ID FROM POSTS_DELETE)")
            .use {
                it.execute()
            }

        conn.prepareStatement("DELETE FROM POSTS_DELETE").use {
            it.execute()
        }
    }

    override fun findAllNonCompletedPostEntityIds(): List<Long> {
        return PostTable.select(PostTable.id).where {
            PostTable.status neq Status.FINISHED.name
        }.map { it[PostTable.id].value }
    }

    override fun findCurrentRevision(): Long =
        PostRevisionTable.select(PostRevisionTable.revision)
            .where { PostRevisionTable.id eq 1 }
            .firstOrNull()
            ?.get(PostRevisionTable.revision)
            ?: 0L

    override fun allocateRevision(): Long {
        val current = PostRevisionTable.select(PostRevisionTable.revision)
            .where { PostRevisionTable.id eq 1 }
            .firstOrNull()
            ?.get(PostRevisionTable.revision)
        return if (current == null) {
            PostRevisionTable.insert {
                it[id] = 1
                it[revision] = 1L
            }
            1L
        } else {
            val next = current + 1L
            PostRevisionTable.update({ PostRevisionTable.id eq 1 }) {
                it[revision] = next
            }
            next
        }
    }

    private fun transform(resultRow: ResultRow): PostEntity {
        val id = resultRow[PostTable.id].value
        val status = Status.valueOf(resultRow[PostTable.status])
        val postId = resultRow[PostTable.postId]
        val threadId = resultRow[PostTable.threadId]
        val postTitle = resultRow[PostTable.postTitle]
        val threadTitle = resultRow[PostTable.threadTitle]
        val forum = resultRow[PostTable.forum]
        val url = resultRow[PostTable.url]
        val token = resultRow[PostTable.token]
        val done = resultRow[PostTable.done]
        val total = resultRow[PostTable.total]
        val hosts =
            resultRow[PostTable.hosts].split(delimiter).dropLastWhile { it.isEmpty() }.toSet()
        val downloadDirectory = PathUtils.fromSavedPath(resultRow[PostTable.outputPath], portableDir)
        val folderName = resultRow[PostTable.folderName]
        val addedOn = resultRow[PostTable.addedAt]
        val size = resultRow[PostTable.size]
        val downloaded = resultRow[PostTable.downloaded]
        return PostEntity(
            id,
            postTitle,
            threadTitle,
            forum,
            resultRow[PostTable.prefixId] ?: "",
            url,
            token,
            postId,
            threadId,
            total,
            hosts,
            downloadDirectory,
            addedOn,
            folderName,
            status,
            done,
            size,
            downloaded,
            author = resultRow[PostTable.author] ?: "",
            userId = resultRow[PostTable.userId] ?: -1,
            postDate = resultRow[PostTable.postDate] ?: "",
            edited = resultRow[PostTable.edited] ?: "",
            // Liquibase's SQLite ADD COLUMN cannot enforce NOT NULL/defaults on existing
            // tables, so legacy rows can briefly hold NULL until migration 0023 backfills
            // them. Treat a missing revision as 0 instead of failing the whole read.
            revision = resultRow.getOrNull(PostTable.revision) ?: 0L,
        )
    }
}
