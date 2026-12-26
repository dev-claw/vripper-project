package me.vripper.gui.controller

import java.lang.reflect.Proxy
import java.time.LocalDateTime
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import me.vripper.model.Post
import me.vripper.model.PostChange
import me.vripper.model.PostState
import me.vripper.services.IAppEndpointService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PostStateReducerTest {

    private fun post(
        id: Long,
        revision: Long,
        title: String = "Post $id",
        resolvedNames: List<String> = emptyList(),
    ) = Post(
        id = id,
        postTitle = title,
        threadTitle = "Thread",
        forum = "Forum",
        url = "https://example.com/$id",
        token = "token",
        postId = id,
        threadId = 100,
        total = 1,
        hosts = emptySet(),
        downloadDirectory = "/tmp",
        addedOn = LocalDateTime.of(2026, 1, 1, 0, 0),
        folderName = "post-$id",
        resolvedNames = resolvedNames,
        revision = revision,
    )

    @Test
    fun `snapshot and live changes reduce by revision with tombstones and gaps`() {
        val reducer = PostStateReducer()
        val snapshot = reducer.applySnapshot(PostState(2, listOf(post(1, 1), post(2, 2))))
        assertTrue(snapshot.snapshot)
        assertEquals(listOf(1L, 2L), snapshot.upserts.map { it.id })

        assertFalse(reducer.isRevisionGap(PostChange(3, 1)))
        assertTrue(reducer.isRevisionGap(PostChange(4, 1)))

        // Changes at or below the snapshot watermark are stale.
        assertNull(reducer.applyChange(PostChange(2, 1, post = post(1, 2, "stale"))))
        assertEquals("Post 1", reducer.currentPost(1)!!.postTitle)

        val live = reducer.applyChange(PostChange(3, 1, post = post(1, 3, "live")))
        assertEquals(listOf(post(1, 3, "live")), live!!.upserts)

        val tombstone = reducer.applyChange(PostChange(4, 2, deleted = true))
        assertEquals(listOf(2L), tombstone!!.removedIds)
        assertNull(reducer.currentPost(2))

        // A late upsert older than the tombstone must not resurrect the post.
        assertNull(reducer.applyChange(PostChange(3, 2, post = post(2, 3, "resurrected"))))
        assertNull(reducer.currentPost(2))

        // A newer revision may recreate the id and clears the tombstone.
        val recreated = reducer.applyChange(PostChange(5, 2, post = post(2, 5, "recreated")))
        assertEquals("recreated", recreated!!.upserts.single().postTitle)
        assertNull(reducer.applyChange(PostChange(5, 2, post = post(2, 5, "duplicate"))))
        assertEquals("recreated", reducer.currentPost(2)!!.postTitle)
        assertFalse(reducer.isRevisionGap(PostChange(6, 1)))
        assertTrue(reducer.isRevisionGap(PostChange(7, 1)))
    }

    @Test
    fun `snapshot resync preserves newer local rows and does not regress on stale snapshots`() {
        val reducer = PostStateReducer()
        reducer.applySnapshot(
            PostState(5, listOf(post(1, 5), post(2, 3), post(3, 1)))
        )
        reducer.applyChange(PostChange(7, 2, post = post(2, 7, "newer local")))
        reducer.applyChange(PostChange(8, 3, deleted = true))

        // Snapshot at 6 cannot regress post 2 (rev 7), resurrect post 3 (tombstone 8),
        // but replaces equal-revision rows and adds new ones.
        val partial = reducer.applySnapshot(
            PostState(
                6,
                listOf(post(1, 5, "snapshot title"), post(2, 3, "old snapshot"), post(3, 4), post(4, 2)),
            )
        )
        assertEquals(listOf(1L, 4L), partial.upserts.map { it.id })
        assertTrue(partial.removedIds.isEmpty())
        assertEquals("snapshot title", reducer.currentPost(1)!!.postTitle)
        assertEquals("newer local", reducer.currentPost(2)!!.postTitle)
        assertNull(reducer.currentPost(3))
        assertEquals("Post 4", reducer.currentPost(4)!!.postTitle)

        // Snapshot at 8 is authoritative: older absent rows are removed, the older tombstone
        // is cleared, and rows are not overwritten by an older per-post revision.
        val resync = reducer.applySnapshot(
            PostState(8, listOf(post(1, 8, "resynced"), post(2, 5, "older snapshot")))
        )
        assertEquals(listOf(1L), resync.upserts.map { it.id })
        assertEquals(listOf(4L), resync.removedIds)
        assertEquals("resynced", reducer.currentPost(1)!!.postTitle)
        assertNull(reducer.currentPost(4))
        // post 2 stayed at its newer local revision and was therefore not removed.
        assertEquals("newer local", reducer.currentPost(2)!!.postTitle)

        // A stale snapshot with a lower watermark leaves everything and the watermark intact.
        val stale = reducer.applySnapshot(PostState(2, listOf(post(1, 1, "very old"))))
        assertTrue(stale.upserts.isEmpty())
        assertTrue(stale.removedIds.isEmpty())
        assertEquals("resynced", reducer.currentPost(1)!!.postTitle)
        assertFalse(reducer.isRevisionGap(PostChange(9, 1)))
        assertTrue(reducer.isRevisionGap(PostChange(10, 1)))
    }

    @Test
    fun `resync rejects equal-revision snapshot post with older per-post revision`() {
        val reducer = PostStateReducer()
        reducer.applySnapshot(PostState(5, listOf(post(1, 5, "local"))))

        // Dirty server overlays can carry an older per-post revision at a newer watermark.
        val update = reducer.applySnapshot(PostState(9, listOf(post(1, 4, "regressed"))))

        assertTrue(update.upserts.isEmpty())
        assertEquals("local", reducer.currentPost(1)!!.postTitle)
    }

    @Test
    fun `postStateFlow subscribes before snapshot and resyncs on revision gaps`() = runBlocking {
        var streamStarted = false
        var snapshots = 0
        val changes = flow {
            streamStarted = true
            emit(PostChange(2, 1, post = post(1, 2, "v2")))
            // Revision 3 is missing, so revision 4 must trigger a snapshot resync.
            emit(PostChange(4, 1, post = post(1, 4, "v4")))
        }
        val endpoint = fakeEndpoint(
            getState = {
                assertTrue(streamStarted, "change stream must be subscribed before snapshot")
                snapshots++
                when (snapshots) {
                    1 -> PostState(1, listOf(post(1, 1, "v1")))
                    else -> PostState(4, listOf(post(1, 4, "v4-snapshot")))
                }
            },
            changes = changes,
        )
        val reducer = PostStateReducer()

        val updates = endpoint.postStateFlow(reducer).toList()

        assertEquals(2, snapshots)
        assertEquals(3, updates.size)
        assertEquals(listOf(1L), updates[0].upserts.map { it.id })
        assertTrue(updates[0].snapshot)
        assertEquals("v2", updates[1].upserts.single().postTitle)
        assertFalse(updates[1].snapshot)
        assertTrue(updates[2].snapshot)
        assertEquals("v4-snapshot", updates[2].upserts.single().postTitle)
        assertEquals("v4-snapshot", reducer.currentPost(1)!!.postTitle)
    }

    private fun fakeEndpoint(
        getState: () -> PostState,
        changes: kotlinx.coroutines.flow.Flow<PostChange>,
    ): IAppEndpointService {
        val handler = java.lang.reflect.InvocationHandler { _, method, _ ->
            when (method.name) {
                "getPostState" -> getState()
                "onPostChanges" -> changes
                "toString" -> "FakeAppEndpointService"
                "hashCode" -> 1
                "equals" -> false
                else -> throw UnsupportedOperationException("Unexpected call: ${method.name}")
            }
        }
        return Proxy.newProxyInstance(
            IAppEndpointService::class.java.classLoader,
            arrayOf(IAppEndpointService::class.java),
            handler,
        ) as IAppEndpointService
    }
}
