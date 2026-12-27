# Scaling VRipper to tens of thousands of posts

This document describes how VRipper's download pipeline and database layer are designed to
stay responsive with very large libraries (20,000+ posts, millions of images), and how to
reproduce the measurements with the bundled benchmark tool.

If you are looking for the short version:

- A single **download coordinator** owns all queue, running-task and post-progress state.
  Commands and worker facts are processed one at a time on one virtual thread, so there are
  no download locks, polling scheduler loops or lock-order inversions.
- An ordered **persistence writer** owns the dirty post/image snapshots and turns download
  progress into batched SQLite transactions while keeping terminal updates and reads
  coherent with the in-memory state.
- The queue is **two-level**: a compact per-post backlog plus a bounded working set of
  images that are actually ready to download. Generations invalidate late results from
  stopped or restarted work.
- Persistent writes on the download hot path are **coalesced and batched** (write-behind)
  instead of one transaction per image.
- Queue events and post-status reconciliation are **coalesced**, so the UI sees a steady
  stream of updates instead of one event per image.
- Stopping, restarting and finishing many posts uses **bulk** queries instead of a
  read/write transaction per post.

Architecture diagrams:

- [`docs/architecture.mmd`](architecture.mmd) — component and data-flow view of the new
  coordinator, persistence writer, repositories, and support services.
- [`docs/architecture-sequence.mmd`](architecture-sequence.mmd) — sequence view of a
  download, batched persistence, coherent finish, and stop/restart paths.
- [`docs/architecture-lifecycle-sequence.mmd`](architecture-lifecycle-sequence.mmd) —
  sequence view of ordered lifecycle/settings application, the task template runner, and
  post-completed automation with the shared per-post mutation lock.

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
| UI freezes during downloads | one queue update event per image completion |
| "Stop All" takes seconds | one `SELECT` + one `UPDATE` transaction per post |
| Stalled queue at the very end | post counters reloaded from a database that lags behind the write-behind buffer |

## Single-owner download coordinator

`me.vripper.services.download.DownloadCoordinator` is the single source of truth for the
download queue. `DownloadService` is a thin adapter that preserves the existing public API
(`init`, `halt`, `shutdown`, `restartAll`, `stop`, `stopAll`, `move`) and adds
`getQueueState()`.

### One ordered post collection with explicit phases

The coordinator keeps one ordered list of `PostEntry` values plus a lookup map. Each entry
has an explicit phase:

```text
QUEUED -> LOADING -> READY -> RUNNING -> DONE
   \          \         \        \
    +----------+---------+--------+---> STOPPED (removed from the queue)
```

- `QUEUED` is a compact backlog marker: post id, remaining image count and generation.
- `LOADING` means a materializer worker is reading the post's unfinished images.
- `READY` means the images are loaded and waiting for a scheduler slot.
- `RUNNING` means at least one image of the post is currently downloading.
- `DONE` is final; the entry is removed from the queue.

Keeping compact entries in the same ordered list as loaded entries is what makes `move()`
work for posts whose images have not been loaded yet. Incremental counters
(`pendingImages`, `deferredImages`, `pendingPostCount`, `runningTaskCount`, `runningByHost`)
mean snapshots and watermarks never flatten the backlog.

Only the coordinator thread mutates entries, counters, task states and timers. Other
threads submit a `CoordinatorCommand` to a FIFO `LinkedBlockingQueue` and (when they need a
result or ordering barrier) wait on a `CompletableFuture`. Worker threads (materializer and
HTTP downloads) operate on private immutable snapshots and post facts back to the same
mailbox. The FIFO order is the synchronization mechanism; there is no `SharedLock`,
`downloadManagerLock`, `downloadOperationLock` or per-post intern lock.

### Materialization

Materialization turns a compact `QUEUED` entry into a `READY` entry with loaded images:

1. When pending work falls below the low watermark and the post cap is not reached, the
   coordinator marks the first `QUEUED` entry `LOADING` and asks the single-thread
   materializer executor to load it.
2. The worker reads the post row and its non-`FINISHED` images from the persistence
   writer in one coherent snapshot (`findPostAndImagesNotCompleted`) and posts the result
   back with the generation captured when loading started.
3. The coordinator validates the in-flight token, post id and generation, and that the
   entry is still `LOADING`, before touching state. A stop that removed the entry or a
   `halt()`/`init()` that reset it therefore discards the late result.
4. The loaded images are reset to `PENDING` with `downloaded = 0` and queued on the
   persistence writer's FIFO mailbox. That command is ordered before any download result
   the coordinator can enqueue afterwards for the same image.
5. The entry is replaced in place with its loaded image states, preserving backlog order,
   and the scheduler is kicked.

If loading a post fails, the entry is moved to the **back** of the backlog and retried
after a one-second delay instead of staying at the head. Otherwise a single post that keeps
failing to load (for example a corrupt row) would block every post behind it. A systemic
failure still backs off to one attempt per retry delay.

Why the watermarks exist (`DownloadCoordinator`):

```kotlin
PENDING_LOW_WATERMARK_IMAGES  = 500    // refill requested below this
PENDING_HIGH_WATERMARK_IMAGES = 1_000  // materializer stops at this
PENDING_HIGH_WATERMARK_POSTS  = 1_000  // cap for one-image-per-post libraries
```

Memory therefore scales with the **working set**, not with the library size. A dataset of
20,000 posts with 120 images each never has more than ~1,000 pending image rows plus
~1,000 queue entries in memory, regardless of whether it holds 40,000 or 2.4 million
images.

`restartAll()` has a synchronous fallback: when `init()` has not enabled background
scheduling (tests and direct callers) it materializes the initial backlog in place, with
the same watermark and replace-in-place rules. With `init()` active it only enqueues the
compact backlog, reports the queue snapshot and returns, so Start All on a huge library
never blocks on loading every post.

### Scheduling, workers and generations

Scheduling is driven by mailbox events, not by a polling loop. On an accepted change (an
image finished, a post materialized, a restart/stop completed) the coordinator selects
pending images in queue order while respecting the global and per-host concurrency caps.
Each accepted image gets:

- one `DownloadTask` record whose immutable fields (`image`, `post`, `settings`,
  `generation`) are the worker snapshot and whose lifecycle fields (`state`, attached
  runnable) are owned by the coordinator thread; and
- an `ImageDownloadReporter` that posts size, progress and final-result callbacks back to
  the coordinator. Both host implementations and the runnable report through this single
  interface.

The coordinator records `DOWNLOADING` on the post/image and enqueues it on the persistence
writer before launching the worker. Because both the coordinator and writer mailboxes are
FIFO, later worker facts for that image can never overtake the starting state.

`ImageDownloadRunnable` never reads or writes database entities. It owns its private
`Context` and reports only snapshots. The coordinator applies those facts to authoritative
post state:

- `onSize` updates the image's detected size and adds the delta to `post.size` only on the
  `-1 -> positive` transition, preserving the old accounting rule.
- `onProgress` updates the in-memory downloaded bytes and forwards a UI-only image event
  (not a dirty persistence snapshot).
- `onFinished` (invoked through `Context.reportFinished()`) turns the final snapshot into
  `FINISHED`, `ERROR` or `STOPPED`, updates post counters on success, and finalizes the
  post when no pending or running images remain.

Every entry has a monotonically increasing **generation** captured in its tasks and
materialization request. Late facts whose generation no longer matches, or whose post entry
was removed/replaced, are ignored or handled as late/stopped results. This replaces the old
stampede of stale callbacks that raced with stop and restart under shared locks.

### Progress reporting, reconciliation and error counts

Timers are checked by the same coordinator loop using the poll timeout of its mailbox.
There are no separate scheduler polls:

- `publishQueueStateInternal()` publishes immediately for structural changes (restart,
  stop, move, materialization failures, post completion/removal): one `QueueProgressEvent`
  followed by one `QueueRanksEvent`.
- `publishQueueProgressInternal()` coalesces hot-path events to at most one
  `QueueProgressEvent` per 100 ms.
- Post-status reconciliation runs at most once per 250 ms. It sets `PENDING` for loaded
  posts with still-pending images and `DOWNLOADING` for posts with a running image, and
  leaves terminal states alone.
- The global error count is refreshed at most once per 250 ms after worker completions.

## Ordered persistence writer

`me.vripper.services.PersistenceWriter` is owned by `DataAccessService` and runs on one
virtual thread. It replaces the old Caffeine post cache, dirty maps guarded by multiple
locks, separate flushers and `postEntityIdCache` workarounds. `DataAccessService` remains
the repository/domain facade for callers, while all download hot-path persistence is
delegated to the writer.

### Dirty snapshots and timed batches

The writer exclusively owns two maps:

```kotlin
dirtyPosts[post.id]   = post.copy()
dirtyImages[image.id] = image.copy()
```

Hot-path methods (`queuePostAndImage`, `queueImage`, `queueImages`, …) only enqueue a
non-blocking command that replaces the latest snapshot by id, coalesces the matching UI
event and marks the 200 ms batch timer. No SQLite access happens on the download callback
path. The writer thread drains the maps and commits all dirty posts and images in **one**
transaction every 200 ms (`PERSISTENCE_FLUSH_INTERVAL_MS`). If a flush fails, the snapshots
are put back and retried on the next interval instead of losing progress.

Image progress events are coalesced separately and published at most every 100 ms
(`EVENT_FLUSH_INTERVAL_MS`), so 2.4 million completions do not produce 2.4 million
`ImageEvent` emissions. Each committed post batch publishes one revisioned
`PostChangeEvent` (immutable upsert snapshots or delete tombstones) rather than one event
per post mutation.

### FIFO ordering, barriers and atomic finish

A command that must observe earlier hot-path updates goes through the same FIFO mailbox:

```text
queuePostAndImage(post, image)  -> command 1 (dirty snapshot)
notifyImageProgress(progress)   -> command 2 (event only)
finishPost(postId)              -> command 3 (reads dirty snapshot + dirty images)
```

Command 3 executes only after 1 and 2 on the writer thread. `finishPost` computes the
terminal status from the newest post snapshot and the dirty-aware error count, then writes
the post row and all still-dirty image rows of that post in one transaction. `finishPosts`
(used by Stop / Stop All) first flushes pending progress, reads the non-terminal posts and
grouped error counts, and writes all terminal statuses in a bulk transaction.

Synchronous callers get a read/write barrier automatically because their command completes
only after it runs on the writer thread. `flushPersistenceNow()` and `flushEventsNow()`
expose explicit barriers for tests, restarts and shutdown.

### Coherent reads and the stalled-queue rule

Reads that feed decisions must see the newest snapshot even while its write is buffered:

- `findPostByEntityId` / async read the writer's dirty post snapshot first and only fall
  back to SQLite on a miss.
- `findPostAndImagesNotCompleted`, `findImagesByPostEntityId`,
  `findByPostEntityIdAndIsNotCompleted` overlay dirty images on SQLite rows in one writer
  turn.
- `countImagesInError` overlays dirty image statuses over `ImageRepository.findErrorIds()`.
- `updatePostQueueStatuses` reads only id/status first, skips unchanged posts, and keeps the
  dirty snapshot aligned when it changes a row.
- `stopImages...` methods run in the writer mailbox, so the bulk `STOPPED` update is ordered
  after any progress already queued and aligns the dirty snapshots so a later flush cannot
  resurrect `PENDING`/`DOWNLOADING` rows.
- `deletePosts` flushes/removes dirty snapshots and deletes rows in one writer command.

This is the fix for the stall that used to happen past the old cache size: progress for a
post could be buffered while a cache miss reloaded the stale row from SQLite, causing the
next completion to count from an old `done` and finalizing a fully-downloaded post as
`STOPPED`. With the writer's dirty overlay there is no cache miss and no reload race. The
regression tests are `post counters survive buffered progress reads` and
`async post load sees buffered counters`.

### Avoid deadlocks and losing commands on shutdown

The writer never calls back into `DataAccessService`; its `finishPost` callback
(`resolveTerminalStatus`) is pure. If a read/write is invoked re-entrantly on the writer
thread (for example from an undispatched event collector), `call`/`enqueue` executes it
inline instead of enqueueing behind itself and deadlocking.

On shutdown the writer treats `stopping` only as a request to finish: it still drains queued
commands, performs a final persistence and event flush, and only then unregisters its
thread. A command that arrives during that final drain keeps the loop
alive; once the thread is unregistered, callers execute synchronously under the state
lock. `AppManager.stop()` and the benchmark call `DownloadService.shutdown()` followed by
`DataAccessService.shutdown()` so delayed flushes never outlive the database.

## Events and status coalescing

Queue state is split into two independent contracts:

- `QueueProgress(running, remaining)` is emitted by the coalescing progress timer.
- `QueueRanks(postEntityIds)` is emitted on every structural change (restart, stop, move,
  materialization failure, post completion/removal). Rank is not stored on the wire: it is
  the 1-based index in `postEntityIds`, so a rank update can never disagree with the order.
- `QueueState(progress, ranks)` is only the full snapshot returned by `getQueueState()`.

Clients subscribe to the progress and rank streams separately (gRPC `onQueueProgress` /
`onQueueRanks`, web STOMP `/topic/queue-progress` / `/topic/queue-ranks`) and keep the
latest ranks keyed by post id. Every rank event is a complete ordered list, including the
empty list when the queue drains, so no client needs to merge or preserve ranks across
progress events:

- desktop GUI (`PostController`): keeps the single rank stream in shared state;
  `PostsTabController`, `PostInfoView` and `PostWorkspaceState` read that state and derive
  their displayed rank from the post id with `rankOf(id)`.
- web UI (`vripper-web-ui`): stores `queueProgress` and the ordered `queueRanks` list;
  table and details rows derive their rank from the post id (`queueRank(postId)`).
- mobile client (`vripper-mobile-client`): stores `queueProgress` and `queueRanks` in
  `PostsController`; list and detail screens derive the rank from `QueueRanks.rankOf(id)`.

`restartAll()` adds eligible posts in `addedOn` order, persists `PENDING`, skips posts
already queued/loaded/running, and publishes exactly one queue snapshot (including a
1,000-post restart). When background scheduling is disabled it materializes the bounded
initial backlog synchronously before that snapshot.

## Revisioned post state and client reducers

Post lifecycle changes are owned by `PersistenceWriter`: every write transaction allocates
the next durable revision from the `POST_REVISION` singleton row, stamps all changed posts
with that revision, and publishes one `PostChangeEvent` after commit. Deletes publish
tombstones with the same revision instead of a separate delete event. A transaction that
changes nothing does not allocate a revision or emit an event.

`getPostState()` returns a snapshot with its watermark (the current durable revision) and
the posts, including any buffered dirty snapshots. Clients consume one change stream per
endpoint:

- subscribe to the change stream first, then fetch the snapshot;
- apply upserts/tombstones only when their revision is newer than the snapshot watermark and
  the per-post revision/tombstone;
- treat a revision gap as a signal to refetch the snapshot, then replay buffered changes;
- never let a snapshot regress a row whose per-post revision is newer than the snapshot
  watermark.

Desktop GUI and mobile implement this in `PostStateReducer`/`postStateFlow`; the web UI
uses the same reducer logic and `/api/post/state` for gap resync. Only the post-state RPC
and stream exist on the wire (`getPostState`/`onPostChanges`), backed by `PostState` and
`PostChange`; metadata and actions remain separate overlays. Because ranks are derived from
`QueueRanks` and not stored on posts, post-state reductions never disturb queue order.

## Lifecycle and stop/restart ordering

- `init()` enables scheduling and materialization, creates the materializer executor,
  clears any materialization retry backoff, and kicks the scheduler.
- `halt()` disables scheduling and materialization, cancels the materializer executor and
  returns interrupted entries to `QUEUED`. Already-running workers keep reporting facts to
  the still-alive coordinator.
- `stop` / `stopAll` are serialized control commands on the coordinator mailbox. They
  remove queued entries, mark matching running tasks `STOPPING`, ask their runnables to
  stop asynchronously, and let the coordinator keep processing other mailbox commands. A
  stop future completes when all tracked workers have reported (or a 30 s timeout fires).
  The coordinator then applies bulk `STOPPED` image updates and `finishPosts`, publishes
  one queue snapshot and the `StoppedEvent`/`StoppedAllEvent`, and only then starts queued
  control commands. A worker that finishes just as stop wins preserves a `FINISHED` image
  and its post counters; partial results are aligned to `STOPPED`.
- `shutdown()` enqueues a shutdown command behind pending stop/cleanup commands, cancels
  timers/materialization and stops the coordinator thread. `stopAll()` must be called
  before `shutdown()` if running downloads should be stopped first (as `AppManager.stop()`
  does).
- `move()` works on all visible queue entries, including compact `QUEUED`/`LOADING` ones.

## Design patterns and concurrency boundaries

The support subsystems use explicit ownership and narrow abstractions so locks and lookups do
not leak across the codebase:

| Pattern | Implementation | Boundary |
| --- | --- | --- |
| Shared keyed post-mutation serialization | `PostMutationLock` / `KeyedReentrantLock` in `services/KeyedLock.kt` | Replaces `String.intern()` locks used by `PostActionService` and `RenameTask`; reference-counted entries disappear when idle so huge libraries do not retain one lock per post. Rename cannot interleave with automation moving or zipping the same post. |
| Scoped endpoint operations | `ScopedGate` in `services/KeyedLock.kt` | `AppEndpointService` serializes the same post/thread key concurrently with other keys, while bulk operations (`stopAll()`, `clearCompleted()`, `threadClear()`, delete-all) remain exclusive. No single global `Mutex` blocks unrelated UI/API requests. |
| Task template method and immutable results | `TaskService`, `ITask.run(): TaskResult`, `TaskFactory` | `TaskService` owns task registration, `RUNNING`, completion and exception-to-failure conversion. Tasks are stateless, return immutable `TaskResult`s, receive collaborators through constructors, and reuse the shared `DatabaseExecutor`. |
| Immutable HTTP configuration + atomic swap | `HttpClientConfig` / `HttpClientFactory` / `HttpClientBundle` | `HTTPService` builds a complete client bundle and swaps it through an `AtomicReference`; in-flight code sees either the old or new snapshot, never a half-rebuilt client. Legacy staged builder methods remain for compatibility and tests. |
| Retry policy snapshot | `RetryConfig` in `RetryPolicyService` | Retry attempts are read from an immutable snapshot in an `AtomicReference`; settings updates swap the snapshot atomically instead of mutating live policy fields. |
| Automation facade + state machine + strategy pipeline + adapters | `PostActionService` facade, `PostActionStateMachine`, `PostProcessingPipeline`, `TriggerPipeline`, `PostActionPlaceholderResolver`, `PostActionArchiveAdapter`, `PostActionFileSystemAdapter`, `PostActionWebhookAdapter`, `PostActionScriptAdapter` | The facade delegates every operation through the shared per-post lock. Processing transitions are a small state machine; trigger execution is a move/webhook/script strategy pipeline; filesystem, archive, placeholder, webhook and process operations live in adapters. |
| Lifecycle mediator + ordered components + settings appliers | `AppLifecycle`, `Startable`, `Stoppable`, `AppEventCollectors`, `SettingsApplier` | `AppManager` is a thin static compatibility facade. Module wiring declares the exact startup/shutdown order and ordered settings reactions (HTTP update, ViperGirls auth, feed invalidation, retry configure, cache invalidation, action recovery). |
| Typed event hierarchy | Sealed `VripperEvent` + `EventBus.subscribe<T>()` | Every event is a typed member of one sealed hierarchy; subscribers use reified typed flows while the `EventBus.events` shared flow and drop-oldest buffer remain compatible. |
| Single host lookup | `HostRegistry` | Host strategies are looked up in one place. `Host` no longer contains the `hostId == 8` special case; `ImxHost` overrides the download strategy directly. Production hosts receive `HTTPService` and `DownloadSpeedService` via constructors, and `ThreadLookupAPIResponseHandler`/`ImageDownloadRunnable` resolve `HostRegistry` from injected dependencies first. A Koin/global fallback remains only for legacy direct construction and existing tests. |

The download hot path still has no shared locks: `DownloadCoordinator` alone mutates queue
and task state, and `PersistenceWriter` alone mutates dirty persistence state. The keyed locks
above cover post editing/automation and endpoint read-modify-write scopes, never per-image
download callbacks.

## Bulk operations and SQLite

- `stop` / `stopAll` remove queued entries, detach running downloads asynchronously, then
  use `stopImagesByPostEntityIdsAndIsNotCompleted()` (chunked `UPDATE`) and `finishPosts()`
  (one status read, one grouped error-count read, one batched write).
- `restartAll()` flushes pending progress first, filters posts that are already
  queued/loaded/running, and enqueues the rest as compact entries.
- SQLite runs with `journal_mode=WAL` and `synchronous=NORMAL`: commits no longer fsync on
  every transaction, which is safe against process crashes (only a power loss can lose the
  last few transactions) and is what makes batched writes cheap.

## Measuring it: `BenchmarkDataset`

`BenchmarkDataset` seeds posts through the normal `DataAccessService.newPosts` API and
downloads through the in-memory `FakeHost` (deterministic PNG payloads, no network). It
never starts a server, uses an isolated `-Dvripper.dir`, and only enables the passive
`FxThreadMonitor` when the real GUI starts in benchmark mode. See `docs/benchmark.md` for
the full option and scenario reference.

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

Scenarios are `full`, `stop`, `restart` and `live-add`; all scenarios run verification of
post/image consistency and, for stop, that nothing remains `PENDING`/`DOWNLOADING` and the
queue is empty. The tool prints seeding time, periodic progress, final result, throughput,
memory, event counts and database metrics (read/write call counts, latency percentiles,
lock wait) collected by `BenchmarkMetrics`, and closes the writer, coordinator and database
in `finally`.

> **Disk note:** every fake image becomes one real file in the download directory. A
> 20,000 × 120 run creates 2.4 million files, which exceeds the default inode budget of a
> small `tmpfs` (`nr_inodes=1048576` on many systems) and fails with `No space left on
> device` even when free space remains. Point `--download-dir` at a normal filesystem for
> runs that large, or use `--seed-only`/a smaller image count.

### Reference results

Measured on a Linux workstation (JDK 21, 1 KB fake images). The 20,000 × 2 row was
re-measured on the coordinator + persistence writer architecture; the multi-million-image
row is the recorded reference for the same batching/watermark design (the full scenario
matrix, including `stop`, `restart` and `live-add`, verifies with zero failures).

| Dataset | Command | Result |
| --- | --- | --- |
| 100 posts × 120 images (12,000) | `-Xmx512m`, full download | completed in 1.5 s, 11.7 MiB |
| 20,000 posts × 2 images (40,000) | `-Xmx256m`, full download | completed in 9.8 s (4,083 images/s), 20,068 write transactions, heap used 155 MiB, max RSS ≈ 512 MB |
| 20,000 posts × 120 images (2.4 M) | `-Xmx512m`, seed only | 2.4 M images seeded in 12.7 s (tmpfs) / 14.4 s (LUKS disk) |
| 20,000 posts × 120 images (2.4 M) | `-Xmx512m`, **full download** | all 2,400,000 images in ~375 s, 0 errors, 2.29 GiB, max RSS ≈ 620 MB |
| 20,000 posts × 120 images (2.4 M) | `-Xmx512m`, Start All + stop | no OOM, stop completes cleanly |

The 2.4 M row is the answer to the original problem: Start All on a library with 2.4
million images does not load them, does not OOM with a 512 MB heap, downloads all of them
end to end with zero errors, and stops promptly.

## Tuning and limits

- `PENDING_HIGH_WATERMARK_IMAGES` / `PENDING_HIGH_WATERMARK_POSTS` trade memory for
  materialization round-trips. Lower them for very small heaps; raise them only if the
  database is the bottleneck.
- `PERSISTENCE_FLUSH_INTERVAL_MS` (200 ms) bounds how much download progress can be lost on
  a hard crash and how much read-your-writes staleness a non-writer caller sees through
  non-coherent direct queries. `synchronous=NORMAL` already limits loss to the last commits.
- `EVENT_FLUSH_INTERVAL_MS` (100 ms) and the coordinator's progress/reconciliation/error
  timers bound UI event and write frequency. Tune them together if a different balance
  between latency and allocation rate is needed.
- `move()` reorders visible queue entries (including not-yet-loaded posts) exactly; a post
  that is already materialized may still start before a deferred post moved above it. That
  window is bounded by the watermark (a few hundred images), not by the dataset size.

## Code map

| Concern | File |
| --- | --- |
| Public download API adapter and candidate-selection rule | `vripper-core/.../services/download/DownloadService.kt` |
| Single-owner queue, materializer, scheduling, workers, events, timers | `vripper-core/.../services/download/DownloadCoordinator.kt` |
| Worker snapshot/reporter and download execution | `vripper-core/.../services/download/ImageDownloadRunnable.kt` |
| Ordered persistence writer, revisions, dirty snapshots, barriers, bulk finish | `vripper-core/.../services/PersistenceWriter.kt` |
| Revisioned post-state snapshot/change contract and reducers | `vripper-core/.../model/PostState.kt`, `vripper-gui/.../controller/PostStateReducer.kt`, `vripper-mobile-client/.../ui/PostStateReducer.kt`, `vripper-web-ui/src/app/services/post-state-reducer.ts` |
| Narrow download-pipeline persistence contract | `vripper-core/.../services/DownloadPersistence.kt` |
| Compatibility facade and dependency wiring | `vripper-core/.../services/DataAccessService.kt` |
| Post creation, deletion/automation, artifact cleanup | `vripper-core/.../services/PostCreationService.kt`, `PostDeletionService.kt`, `PostArtifactCleaner.kt` |
| Metadata, post actions, threads, subscriptions | `vripper-core/.../services/MetadataStore.kt`, `PostActionStore.kt`, `ThreadStore.kt`, `SubscriptionStore.kt` |
| Transaction/IO and benchmark-metric plumbing | `vripper-core/.../services/DatabaseExecutor.kt` |
| Keyed post lock and scoped endpoint gate | `vripper-core/.../services/KeyedLock.kt` |
| Task template runner, immutable result, explicit factory | `vripper-core/.../services/TaskService.kt`, `tasks/TaskResult.kt`, `tasks/TaskFactory.kt` |
| HTTP configuration snapshot and factory | `vripper-core/.../services/HttpClientFactory.kt`, `services/HTTPService.kt`, `services/RetryPolicyService.kt` |
| Automation facade, state machine, processing/trigger pipelines, adapters | `vripper-core/.../services/PostActionService.kt`, `PostActionStateMachine.kt`, `PostProcessingPipeline.kt`, `TriggerPipeline.kt`, `PostActionAdapters.kt` |
| Lifecycle mediator, ordered hooks and settings appliers | `vripper-core/.../listeners/AppLifecycle.kt`, `listeners/AppManager.kt`, `Module.kt` |
| Sealed events and typed subscriptions | `vripper-core/.../event/Event.kt`, `event/EventBus.kt` |
| Host strategy registry and injected host dependencies | `vripper-core/.../host/HostRegistry.kt`, `host/Host.kt` |
| SQLite configuration | `vripper-core/.../utilities/DatabaseManager.kt` |
| Benchmark CLI and scenarios | `vripper-core/.../tools/BenchmarkDataset.kt` |
| Fake in-memory image host | `vripper-core/.../host/FakeHost.kt` |
