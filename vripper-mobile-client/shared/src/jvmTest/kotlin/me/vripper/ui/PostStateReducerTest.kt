package me.vripper.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import me.vripper.data.Post
import me.vripper.data.PostChange
import me.vripper.data.PostState

class PostStateReducerTest {

    private fun post(
        id: Long,
        revision: Long,
        title: String = "Post $id",
        resolvedNames: List<String> = emptyList(),
    ) = Post(
        id = id,
        postId = id,
        threadId = 100,
        title = title,
        threadTitle = "Thread",
        forum = "Forum",
        url = "https://example.com/$id",
        status = "PENDING",
        done = 0,
        total = 1,
        size = -1,
        downloaded = 0,
        hosts = emptyList(),
        addedOn = "2026-01-01 00:00:00",
        folderName = "post-$id",
        downloadDirectory = "/tmp",
        author = "Author",
        resolvedNames = resolvedNames,
        revision = revision,
    )

    @Test
    fun `snapshot and live changes reduce by revision with tombstones and gaps`() = runBlocking {
        val reducer = PostStateReducer()
        val snapshot = reducer.applySnapshot(PostState(2, listOf(post(1, 1), post(2, 2))))
        assertTrue(snapshot.snapshot)
        assertEquals(listOf(1L, 2L), snapshot.upserts.map { it.id })

        assertFalse(reducer.isRevisionGap(PostChange(3, 1)))
        assertTrue(reducer.isRevisionGap(PostChange(4, 1)))

        assertNull(reducer.applyChange(PostChange(2, 1, post = post(1, 2, "stale"))))
        assertEquals("Post 1", reducer.postsSnapshot().first { it.id == 1L }.title)

        val live = reducer.applyChange(PostChange(3, 1, post = post(1, 3, "live")))
        assertEquals("live", live!!.upserts.single().title)

        val tombstone = reducer.applyChange(PostChange(4, 2, deleted = true))
        assertEquals(listOf(2L), tombstone!!.removedIds)
        assertNull(reducer.applyChange(PostChange(3, 2, post = post(2, 3, "resurrected"))))
        assertEquals(listOf(1L), reducer.postsSnapshot().map { it.id })

        val recreated = reducer.applyChange(PostChange(5, 2, post = post(2, 5, "recreated")))
        assertEquals("recreated", recreated!!.upserts.single().title)
        assertNull(reducer.applyChange(PostChange(5, 2, post = post(2, 5, "duplicate"))))
        assertEquals("recreated", reducer.postsSnapshot().first { it.id == 2L }.title)
        assertFalse(reducer.isRevisionGap(PostChange(6, 1)))
        assertTrue(reducer.isRevisionGap(PostChange(7, 1)))
    }

    @Test
    fun `snapshot resync preserves newer local rows and does not regress on stale snapshots`() =
        runBlocking {
            val reducer = PostStateReducer()
            reducer.applySnapshot(PostState(5, listOf(post(1, 5), post(2, 3), post(3, 1))))
            reducer.applyChange(PostChange(7, 2, post = post(2, 7, "newer local")))
            reducer.applyChange(PostChange(8, 3, deleted = true))

            val partial = reducer.applySnapshot(
                PostState(
                    6,
                    listOf(post(1, 5, "snapshot title"), post(2, 3, "old snapshot"), post(3, 4), post(4, 2)),
                )
            )
            assertEquals(listOf(1L, 4L), partial.upserts.map { it.id })
            assertTrue(partial.removedIds.isEmpty())
            val afterPartial = reducer.postsSnapshot().associateBy { it.id }
            assertEquals("snapshot title", afterPartial.getValue(1).title)
            assertEquals("newer local", afterPartial.getValue(2).title)
            assertNull(afterPartial[3])
            assertEquals("Post 4", afterPartial.getValue(4).title)

            val resync = reducer.applySnapshot(
                PostState(8, listOf(post(1, 8, "resynced"), post(2, 5, "older snapshot")))
            )
            assertEquals(listOf(1L), resync.upserts.map { it.id })
            assertEquals(listOf(4L), resync.removedIds)
            val afterResync = reducer.postsSnapshot().associateBy { it.id }
            assertEquals("resynced", afterResync.getValue(1).title)
            assertEquals("newer local", afterResync.getValue(2).title)
            assertNull(afterResync[4])

            val stale = reducer.applySnapshot(PostState(2, listOf(post(1, 1, "very old"))))
            assertTrue(stale.upserts.isEmpty())
            assertTrue(stale.removedIds.isEmpty())
            assertEquals("resynced", reducer.postsSnapshot().first { it.id == 1L }.title)
            assertFalse(reducer.isRevisionGap(PostChange(9, 1)))
            assertTrue(reducer.isRevisionGap(PostChange(10, 1)))
        }

    @Test
    fun `resync rejects snapshot post with older per-post revision`() = runBlocking {
        val reducer = PostStateReducer()
        reducer.applySnapshot(PostState(5, listOf(post(1, 5, "local"))))

        val update = reducer.applySnapshot(PostState(9, listOf(post(1, 4, "regressed"))))

        assertTrue(update.upserts.isEmpty())
        assertEquals("local", reducer.postsSnapshot().single().title)
    }

    @Test
    fun `postStateUpdates subscribes before snapshot and resyncs on revision gaps`() = runBlocking {
        var streamStarted = false
        var snapshots = 0
        val changes = flow {
            streamStarted = true
            emit(PostChange(2, 1, post = post(1, 2, "v2")))
            // Revision 3 is missing, so revision 4 must trigger a snapshot resync.
            emit(PostChange(4, 1, post = post(1, 4, "v4")))
        }
        val api = object : FakeEndpointApi() {
            override fun onPostChanges(): Flow<PostChange> = changes
            override suspend fun getPostState(): PostState {
                assertTrue(streamStarted, "change stream must be subscribed before snapshot")
                snapshots++
                return when (snapshots) {
                    1 -> PostState(1, listOf(post(1, 1, "v1")))
                    else -> PostState(4, listOf(post(1, 4, "v4-snapshot")))
                }
            }
        }
        val reducer = PostStateReducer()

        val updates = api.postStateUpdates(reducer).toList()

        assertEquals(2, snapshots)
        assertEquals(3, updates.size)
        assertEquals(listOf(1L), updates[0].upserts.map { it.id })
        assertTrue(updates[0].snapshot)
        assertEquals("v2", updates[1].upserts.single().title)
        assertFalse(updates[1].snapshot)
        assertTrue(updates[2].snapshot)
        assertEquals("v4-snapshot", updates[2].upserts.single().title)
        assertEquals("v4-snapshot", reducer.postsSnapshot().single().title)
    }
}
