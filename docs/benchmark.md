# Benchmarking VRipper

VRipper ships with a self-contained stress-test tool and optional runtime diagnostics.
Nothing here touches the network: images come from the in-memory `FakeHost` and posts are
created through the normal `DataAccessService` API.

## Enabling runtime diagnostics

Set one of:

```bash
VRIPPER_BENCHMARK=1
# or
-Dvripper.benchmark=true
```

When enabled, the application logs diagnostics under the `BENCHMARK` logger:

- **Database transactions** - `DatabaseManager` records every `read`, `write` and
  `read-async` transaction (call count, average, p50/p95/p99, max, and write-lock wait).
  A summary is logged every 5 seconds. The benchmark tool prints the same snapshot at the
  end of a run.
- **JavaFX thread** (GUI only) - `FxThreadMonitor` samples the FX Application Thread's CPU
  usage, `Platform.runLater` probe latency (event-queue lag), and the latency and rate of
  application `runLater` hops. It runs only in benchmark mode; the GUI remains on the FX
  thread and starts the monitor from `VripperGuiApplication.start()`.

The diagnostics are no-ops when disabled. When enabled they add small per-transaction
measurement overhead, which is why they are opt-in for normal use. The benchmark CLI turns
them on automatically via `-Dvripper.benchmark=true`.

## Running the synthetic benchmark

Build the project first, then run the `BenchmarkDataset` main class from the shaded GUI
JAR (or from an IDE run configuration):

```bash
mvn -DskipTests package

java -Xmx256m \
  -cp vripper-gui/target/vripper-gui-7.3.2-SNAPSHOT-jar-with-dependencies.jar \
  me.vripper.tools.BenchmarkDatasetKt \
  --posts 20000 --images 2 --image-kb 1 \
  --data-dir /tmp/vripper-benchmark \
  --download-dir /tmp/vripper-benchmark/downloads \
  --timeout-seconds 1800 \
  --clear --download --yes
```

If any of the original options (`--posts`, `--images`, `--image-kb`, `--data-dir`,
`--download-dir`, `--timeout-seconds`, `--clear`/`--no-clear`, `--seed-only`/`--download`)
are omitted, the tool prompts for them interactively. Pass `--yes` to skip only the final
confirmation. Additional options default to sensible values and are never prompted for:

| Option | Description |
| --- | --- |
| `--scenario full\|stop\|restart\|live-add` | Download scenario (default `full`). |
| `--stop-after-seconds N` | Stop window for `stop`/`restart` scenarios (default 5). |
| `--live-add-posts N` | Posts added during `live-add` (default `posts / 10`). |
| `--live-add-after-seconds N` | Delay before live seeding (default 2). |
| `--max-concurrent N` | Override `maxGlobalConcurrent` (0..24); persisted in the benchmark data dir's `config.json`. |
| `--max-per-host N` | Override `maxConcurrentPerHost` (1..4); persisted in the benchmark data dir's `config.json`. |
| `--seed-batch-size N` | Posts per seed transaction (default 1000). |
| `--report PATH` | Write a machine-readable JSON report. |

### Scenarios

- **`full`** - seed all posts and download everything. The run succeeds only if every post
  reaches `FINISHED`, every post has `done == total`, and no image is left unfinished.
- **`stop`** - download for `--stop-after-seconds`, then call `stopAll()` while work is
  active. Verifies that no post remains `PENDING`/`DOWNLOADING`, no image remains
  `PENDING`/`DOWNLOADING`, and the queue is empty after stop. Partial posts are expected.
- **`restart`** - run the `stop` scenario, verify the stopped state, then call
  `restartAll()` with the stopped posts and finish the whole dataset. Reports both the
  stop duration and restart-to-completion time, and runs the full verification.
- **`live-add`** - start the initial batch, seed another batch through `newPosts` after
  `--live-add-after-seconds`, enqueue it with `restartAll()`, and finish everything. The
  live-add seed time and added post count are reported separately.

All scenarios stop background work and close the database in `finally`, including on
timeout or failure. The timeout applies to each wait phase (`full`/`live-add` download,
`stop` window, or `restart` completion), not to the whole multi-phase run.

### What is measured

After seeding, the benchmark reports seed metrics and resets the database counters so the
download-phase metrics are not polluted by dataset creation. The final output includes:

- **Timing/throughput** - download duration, finished/error/incomplete posts, finished
  images, downloaded bytes, images/s and bytes/s.
- **Memory** - current heap used, sampled peak heap used, JVM max heap, and peak RSS (on
  Linux, read from `/proc/self/status`).
- **GC** - collection count and time during the download phase.
- **Events** - count of every `EventBus` event type emitted during the download phase.
  Useful for spotting event storms (for example `QueueStateEvent` per image completion).
- **Database metrics** - per-operation count, average, p50/p95/p99/max latency, and write
  lock wait time for the download phase.
- **Verification** - post/image consistency and stopped-state checks described above.

Progress lines are printed every 5 seconds while waiting, and the JSON report contains the
same fields for automated regression comparisons.

### Example output

A short `--posts 50 --images 3 --image-kb 1` run on a fresh data directory:

```text
Seeded 50 posts / 150 images into .../vripper.db in 0.04s
Seed database metrics: read: calls=2, avg=12.06ms, p50=0.49ms, p95=0.49ms, p99=0.49ms, max=23.64ms | write: calls=1, ...
Download result: 50 finished, 0 error, 0 incomplete in 0.54s
Images: 150/150 finished (279.9 images/s)
Downloaded 150.00 KiB (279.96 KiB/s)
Memory: used=34.91 MiB, peak_used=44.41 MiB, max=256.00 MiB, rss_peak=242.20 MiB
GC: 2 collections, 9 ms
Events: DownloadSpeedEvent=1, ErrorCountEvent=1, ImageEvent=4, PostUpdateEvent=4, QueueStateEvent=300, StoppedAllEvent=1
Database metrics: read: calls=405, avg=0.26ms, p50=0.16ms, p95=0.52ms, p99=1.88ms, max=7.35ms | write: calls=538, ...
Verification: OK
```

The actual numbers depend on the machine and dataset size. Progress lines are printed every
5 seconds while waiting (or not at all for very short runs), and `--report` contains the same
fields for automated regression comparisons.

### Limitations

- `FakeHost` serves in-memory PNG payloads from URLs of the form
  `fake://...?...&kb=<size>`; it has no network latency, retries, HTTP errors, or throttling.
  It exercises the queue, scheduler, filesystem write path, event bus, and SQLite hot path,
  not real host behavior.
- Each image still produces a real temporary/downloaded file under the configured download
  directory, so disk space and inode limits matter for very large image counts.
- `--clear` removes posts whose forum is `Benchmark` and their image files; other posts in
  the same database are left untouched. Use a dedicated `--data-dir` when measuring
  startup/UI behavior with a realistic library.
- Database metrics are process-wide for the download phase and include the benchmark's own
  polling reads.
