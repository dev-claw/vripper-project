# Scaling VRipper to tens of thousands of posts

This document describes how VRipper's download pipeline and database layer are designed to
stay responsive with very large libraries (20,000+ posts, millions of images), and how to
reproduce the measurements with the bundled benchmark tool.

If you are looking for the short version:

- The queue is **two-level**: a compact per-post backlog plus a bounded working set of
  images that are actually ready to download.
- Database writes on the download hot path are **batched** (write-behind) instead of one
  transaction per image.
- Queue events and post-status reconciliation are **coalesced**, so the UI sees a steady
  stream of updates instead of one event per image.
- Stopping, restarting and finishing many posts uses **bulk** queries instead of a
  read/write transaction per post.

Every design decision below exists because of a concrete failure mode that appeared when
the naive implementation was run against a large dataset. Those failure modes are called
out so the invariants are not accidentally "simplified" away later.

## Where the time and memory went

A straightforward implementation keeps everything in memory and writes every change
immediately:

| Symptom (before) | Root cause |
| --- | --- |
| Startup takes minutes / OOM on Start All | every image of every post is loaded into one `pending` list |
| Slow downloads on fast hosts | one SQLite transaction (and fsync) per downloaded image |
| UI freezes during downloads | one queue-state event per image completion |
| "Stop All" takes seconds | one `SELECT` + one `UPDATE` transaction per post |
| Stalled queue at the very end | post counters reloaded from a database that lags behind the write-behind buffer |

## The two-level queue

`QueueManager` owns a single ordered `ArrayDeque<QueueEntry>` with two kinds of entries:

```text
queue: [ DeferredPost(1, 120), DeferredPost(2, 120), ..., MaterializedPost(7, [img..]), ... ]
        \____________________ backlog ____________________/  \______ ready to run ______/
```

- `DeferredPost` keeps only `postEntityId` and the number of remaining images. Queuing
  20,000 posts costs a few hundred kilobytes, and the scheduler never touches these
  entries.
- `MaterializedPost` holds the actual `ImageQueueElement`s. Only a bounded window of posts
  is materialized at a time.

Keeping both kinds in the **same** deque is what makes `move()` work for posts that have
not been loaded yet: the logical order is independent of materialization state.

### Materialization

Materialization is the step that turns a `DeferredPost` into a `MaterializedPost`:

1. `DownloadService.materializeNextPost()` takes the first non-materializing deferred entry
   (it is flagged `materializing = true` but **stays in the deque**, preserving order).
2. It loads the post's unfinished images from SQLite **outside** `downloadManagerLock`.
3. It resets the images to `PENDING` and persists them.
4. `QueueManager.completeMaterialization()` swaps the deferred entry for the materialized
   one in place and updates the counters.

If loading a post fails, `QueueManager.requeueFailedMaterialization()` clears the loading
flag and moves the entry to the **back** of the backlog instead of leaving it at the head.
Otherwise a single post that keeps failing to load (for example a corrupt row) would block
every post behind it, because the materializer always picks the first deferred entry. A
systemic failure (database unavailable) still backs off to one attempt per scheduler tick,
since the materializer stops its pass after the first failure.

Why the watermarks exist (`DownloadService`):

```kotlin
PENDING_LOW_WATERMARK_IMAGES  = 500    // scheduler asks for a refill below this
PENDING_HIGH_WATERMARK_IMAGES = 1_000  // materializer stops at this
PENDING_HIGH_WATERMARK_POSTS  = 1_000  // cap for one-image-per-post libraries
```

Memory therefore scales with the **working set**, not with the library size. A dataset of
20,000 posts with 120 images each never has more than ~1,000 image rows plus ~1,000 queue
entries in memory, regardless of whether it holds 40,000 or 2.4 million images.

The materializer runs on a single background virtual thread ("Queue Materializer") and only
one materialization pass can be scheduled at a time. That preserves backlog order and
prevents two passes from racing over the same post.

Tests and callers that use `restartAll()` without `init()` (no executor) fall back to
`materializeInitialBacklog()`, a synchronous in-place materialization. It follows the same
watermarks and the same replace-in-place rule, so the behaviour is identical, just without
the background thread.

### What materialization is *not*

Materialization is not a "load everything once" cache. It is a bounded pipeline:

- images are loaded in backlog order,
- a post's entry keeps its position while it is being loaded,
- a stopped post is discarded even if its images were already read,
- posts that produce no images are reconciled immediately instead of being retried forever.

## Write-behind persistence

`DataAccessService` keeps the latest snapshot of every dirty post and image:

```text
updatePostAndImage(post, image)   -> pendingPostPersists[post.id]  = post.copy()
                                     pendingImagePersists[image.id] = image.copy()
                                     (no SQLite transaction)
```

A background flusher writes the whole batch in one transaction every 200 ms. A synchronous
writer (`updatePost`, `updateImage`, `updatePosts`, `updateImages`, …) takes
`persistenceFlushLock`, removes the entry from the dirty map, and only then writes, so an
older batch can never overwrite a newer synchronous write.

Two invariants keep this correct:

1. **The dirty map always holds the newest snapshot.** Mutations of a cached `PostEntity`
   are followed by storing a copy in the map.
2. **Reads that decide state must see the newest snapshot.** `finishPost()` reads the cached
   instance (authoritative) and writes the post row together with its not-yet-flushed image
   rows in one transaction. `finishPosts()` (bulk stop) flushes first because it reads rows
   directly.

### The stall that this fixes

With more posts than `MAX_CACHED_POSTS` (10,000), `restartAll()` fills the cache with all
20,000 posts and Caffeine immediately evicts half of them. When a post's cache entry was
missing, `findPostByEntityId()` reloaded it **from SQLite**, which can lag up to one flush
interval behind. For a post whose two images downloaded concurrently, the second
completion then started from `done = 0` instead of `done = 1`. Both images were FINISHED,
but the post was finalized as `STOPPED` with `done = 1, total = 2`, and the queue drained
with a few hundred "active" posts that would never finish.

The cache loader (`DataAccessService.loadPost`) now reads the dirty snapshot first and
takes `persistenceFlushLock`, so a cache miss observes the same state as the hot path. The
async accessor `findPostByEntityIdAsync()` (REST/gRPC post snapshots) uses the same loader;
it must not `put` a raw SQLite row into the cache on a miss, or it would overwrite the
authoritative progress in the same way. The regression tests are
`LiveAddEnqueueTest.post counters survive a cache miss while progress is still buffered`
and `...async post load sees buffered counters on a cache miss`.

## Event and status coalescing

- `reportQueueState()` publishes immediately and is used for structural changes (start,
  stop, move, clear).
- `reportQueueProgress()` is the hot path: it publishes a rank-less snapshot at most once
  per 100 ms, so 2.4 million completions do not produce 2.4 million events.
- Post-status reconciliation (`PENDING` ↔ `DOWNLOADING`) is level-triggered and runs at most
  once per 250 ms. Only materialized posts and running images participate, so a 20,000-post
  backlog does not add a huge `IN (...)` query to every pass.

The rank list is only present on structural events. Every client keeps its last known ranks
when it receives a rank-less progress event while `remaining > 0`, and accepts the empty
rank list once `remaining == 0` (the queue is drained):

- desktop GUI: ignores rank-less events for list order and only reads `running`/`remaining`
  from them (`PostsTabController`, `PostInfoView`, `PostWorkspaceState`);
- web UI (`vripper-web-ui`): merges `running`/`remaining` into `queueState` and keeps the
  previous `rank` array (`application-endpoint.service.ts`);
- mobile client (`vripper-mobile-client`): merges the counters while keeping the previous
  rank map (`PostsController`) and keeps the post's rank until the queue drains
  (`PostDetailController`).

Without this rule the web/mobile clients would clear their rank list on every progress
event (which during downloads is the only event), losing queue positions and list order.

The queue's progress and reconciliation schedulers are per `QueueManager` instance and are
stopped by `DownloadService.shutdown()` (called from `AppManager.stop()`) and by
`QueueManager.shutdown()` in tests. Delayed tasks therefore cannot outlive the database they
read from; `QueueManager.start()` (called from `DownloadService.init()`) re-creates them for
an in-process restart. `DataAccessService.shutdown()` stops the event and persistence
flushers the same way; `AppManager.stop()` calls it after the final flush and
`AppManager.start()` re-creates them via `DataAccessService.start()` for session switches in
the GUI.

## Bulk operations

- `stop` / `stopAll` remove queued entries under the lock, detach running downloads, then use
  `stopImagesByPostEntityIdsAndIsNotCompleted()` (chunked `UPDATE`) and `finishPosts()`
  (one status read, one grouped error-count read, one batched write).
- `restartAll()` flushes pending progress first, filters posts that are already
  pending/running/deferred/materializing, and enqueues the rest as deferred entries.
- SQLite runs with `journal_mode=WAL` and `synchronous=NORMAL`: commits no longer fsync on
  every transaction, which is safe against process crashes (only a power loss can lose the
  last few transactions) and is what makes batched writes cheap.

## Measuring it: `BenchmarkDataset`

`BenchmarkDataset` seeds posts through the normal `DataAccessService` API and downloads
through the in-memory `FakeHost` (deterministic PNG payloads, no network). It never starts a
server and uses an isolated `-Dvripper.dir`.

```bash
# interactive: prompts for every option
java -cp vripper-gui/target/vripper-gui-*-jar-with-dependencies.jar \
  me.vripper.tools.BenchmarkDatasetKt

# non-interactive
java -Xmx512m -cp vripper-gui/target/vripper-gui-*-jar-with-dependencies.jar \
  me.vripper.tools.BenchmarkDatasetKt \
  --posts 20000 --images 120 --image-kb 1 \
  --data-dir /tmp/vr-bench --download-dir /tmp/vr-bench/downloads \
  --timeout-seconds 1800 --clear --download --yes
```

Options: `--posts`, `--images`, `--image-kb`, `--data-dir`, `--download-dir`,
`--timeout-seconds`, `--clear`/`--no-clear`, `--seed-only`/`--download`, `--yes`, `--help`.
Anything not passed is prompted for; there are no silent defaults for the main dimensions.

The tool prints seeding time, periodic progress, final result, throughput, and database
metrics (read/write call counts, latency percentiles, lock wait) collected by
`BenchmarkMetrics`.

> **Disk note:** every fake image becomes one real file in the download directory. A
> 20,000 × 120 run creates 2.4 million files, which exceeds the default inode budget of a
> small `tmpfs` (`nr_inodes=1048576` on many systems) and fails with `No space left on
> device` even when free space remains. Point `--download-dir` at a normal filesystem for
> runs that large, or use `--seed-only`/a smaller image count.

### Reference results

Measured on a Linux workstation (JDK 21, 1 KB fake images):

| Dataset | Command | Result |
| --- | --- | --- |
| 100 posts × 120 images (12,000) | `-Xmx512m`, full download | completed in 1.5 s, 11.7 MiB |
| 20,000 posts × 2 images (40,000) | `-Xmx256m`, full download | completed in 11.0 s, 40,208 write transactions, heap used 120 MiB, max RSS ≈ 470 MB |
| 20,000 posts × 120 images (2.4 M) | `-Xmx512m`, seed only | 2.4 M images seeded in 12.7 s (tmpfs) / 14.4 s (LUKS disk) |
| 20,000 posts × 120 images (2.4 M) | `-Xmx512m`, **full download** | **all 2,400,000 images in 375 s (6:15)**, 0 errors, 2.29 GiB, 43,184 write transactions, max RSS ≈ 620 MB |
| 20,000 posts × 120 images (2.4 M) | `-Xmx512m`, Start All + stop after 20 s | no OOM, ~3,900 images/s, heap used 171 MiB, max RSS ≈ 570 MB, stop completes cleanly |

The 2.4 M row is the answer to the original problem: Start All on a library with 2.4
million images does not load them, does not OOM with a 512 MB heap, downloads all of them
end to end with zero errors, and stops promptly.

## Tuning and limits

- `PENDING_HIGH_WATERMARK_IMAGES` / `PENDING_HIGH_WATERMARK_POSTS` trade memory for
  materialization round-trips. Lower them for very small heaps; raise them only if the
  database is the bottleneck.
- `MAX_CACHED_POSTS` is a cache size, not a correctness bound: a miss reloads from the
  dirty map or the database.
- `PERSISTENCE_FLUSH_INTERVAL_MS` (200 ms) bounds how much download progress can be lost on
  a hard crash. `synchronous=NORMAL` already limits loss to the last commits.
- `move()` reorders deferred posts exactly; a post that is already materialized may still
  start before a deferred post moved above it. That window is bounded by the watermark
  (a few hundred images), not by the dataset size.

## Code map

| Concern | File |
| --- | --- |
| Two-level queue, counters, events, reconciliation | `vripper-core/.../services/download/QueueManager.kt` |
| Scheduler, materializer, start/stop | `vripper-core/.../services/download/DownloadService.kt` |
| Write-behind persistence, cache loading, bulk finish | `vripper-core/.../services/DataAccessService.kt` |
| SQLite configuration | `vripper-core/.../utilities/DatabaseManager.kt` |
| Benchmark CLI | `vripper-core/.../tools/BenchmarkDataset.kt` |
| Fake in-memory image host | `vripper-core/.../host/FakeHost.kt` |
