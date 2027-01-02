# VRipper GUI — UX reference

Single-file, open-format mockups cover the main surfaces:

- **[`download-tab-mockup.html`](download-tab-mockup.html)** — Download tab proposal.
- **[`rename-post-settings-mockup.html`](rename-post-settings-mockup.html)** —
  Rename & post settings: **Current · v7.7** modal reconstruction vs. **Proposed** inline rename in the Details
  inspector, switchable with
  `#current` / `#proposed`, Light / Dark and Notes drawer with callouts.
- **[`post-window-mockup.html`](post-window-mockup.html)** — Post window:
  **Current · v7.6** reconstruction vs. **Proposed** workspace, switchable with
  the top-bar View tabs (`#current` / `#proposed` deep links), Light / Dark
  toggle and Notes drawer with numbered callouts.
- **[`viewer-mockup.html`](viewer-mockup.html)** — Viewer mode (single-image
  viewer) in the same Post window: **Current · v7.6** reconstruction vs. **Proposed** viewer, switchable with
  `#current` / `#proposed`, Light / Dark
  and Notes drawer with callouts.
- **[`thread-library-mockup.html`](thread-library-mockup.html)** — Thread
  Library tab: historical **Current · v7.6** reconstruction vs. **Proposed**
  metadata workspace (implemented), switchable with `#current` / `#proposed`,
  Light / Dark and Notes drawer with callouts and the full core entity field map.
- **[`subscriptions-mockup.html`](subscriptions-mockup.html)** — Subscriptions
  tab: historical **Current · v7.6** reconstruction vs. **Proposed** shared
  Thread Library workspace (implemented), switchable with `#current` /
  `#proposed`, Light / Dark and Notes drawer with callouts and the core 19-field
  map.
- **[`thread-post-picker-mockup.html`](thread-post-picker-mockup.html)** —
  post picker: historical **Current · v7.6** modal reconstruction vs. **Proposed** in-workspace drill-in picker
  (implemented), switchable with
  `#current` / `#proposed`, Light / Dark and Notes drawer with callouts and the
  core `PostSelection` field map.
- **[`settings-mockup.html`](settings-mockup.html)** — Settings dialog:
  **Current · v7.6** reconstruction vs. **Proposed** grouped settings
  workspace, switchable with `#current` / `#proposed`, Light / Dark and Notes
  drawer with callouts.
- **[`tasks-mockup.html`](tasks-mockup.html)** — Tasks tab: historical **Current · v7.6** reconstruction vs.
  **Proposed** task activity workspace (implemented), switchable with `#current` / `#proposed`, Light / Dark and
  Notes drawer with callouts and the task entity field map.
- **[`logs-mockup.html`](logs-mockup.html)** — Logs tab: historical **Current · v7.6** reconstruction vs. **Proposed**
  log workspace (implemented), switchable with `#current` / `#proposed`, Light / Dark and
  Notes drawer with callouts and source references.
- **[`diagnostics-mockup.html`](diagnostics-mockup.html)** — Diagnostics
  window: **Current · v7.6** reconstruction vs. **Proposed** health & report (implemented), switchable with `#current` /
  `#proposed`, Light / Dark and
  Notes drawer with callouts and source references.
- **[`add-links-mockup.html`](add-links-mockup.html)** — Add links dialog:
  **Current · v7.6** reconstruction vs. **Proposed** validate-before-scan
  dialog (implemented) with live parser preview, switchable with `#current` /
  `#proposed`, Light / Dark and Notes drawer with callouts and source references.
- **[`session-mockup.html`](session-mockup.html)** — Change session dialog:
  **Current · v7.6** reconstruction vs. **Proposed** single-surface local/remote
  switch (implemented), switchable with `#current` / `#proposed`, Light / Dark
  and Notes drawer with callouts and source references.
- **[`loading-mockup.html`](loading-mockup.html)** — Loading view (startup
  surface): **Current · v7.6** reconstruction vs. **Proposed** branded startup
  surface (implemented), switchable with `#current` / `#proposed`, Light /
  Dark and Notes drawer with callouts and source references; a shared preview
  bar switches Connecting / Connection failed / Version / protocol mismatch
  in both frames.
- **[`tls-certificates-mockup.html`](tls-certificates-mockup.html)** — Remote
  session TLS: historical **Current · v7.7** Change session reconstruction vs.
  **Proposed** Certificates & trust manager, transport selector and Loading
  certificate-failure state (implemented), switchable with `#current` /
  `#proposed`, Light / Dark and Notes drawer with callouts and source
  references.

## Download tab

Open **[`download-tab-mockup.html`](download-tab-mockup.html)** in any browser.

It is a single-file, open-format mockup: HTML + CSS + inline SVG, no external fonts, scripts, images or network access.

- **Proposed — prioritized queue** — redesigned Download workspace with four illustrative posts, harmonized with the
  Thread Library and post picker design language (70 px rows, 42 px thumbnails, 280 px search, shared command bar /
  chips / table menu / selection bar / inspector).
- Use the top bar for **Light / Dark** and **Notes** toggles (notes show numbered callouts on the proposal).

## Quick verdict

The current UI has a sound desktop foundation (toolbar, search, table/list/grid, themes, status bar), but the Download
tab does not put the task flow first:

1. **Primary action is an icon** — `Add links` is an unlabeled `+` among six icon-only toolbar buttons.
2. **Selection actions are hidden** — start/pause/rename/open folder/remove are only in the context menu or shortcuts.
3. **Too many columns for the core scan** — 11 columns; status is icon-only, progress has no percent, and
   Path/Hosts/Prefix compete with Title/Status/Progress.
4. **Always-on info panel duplicates the row** — the bottom split is visible by default at 30% height; the real Post
   window requires a double-click.
5. **Filters lack counts** — pills are at the far right and include "Automation" (a mode, not a queue state).
6. **Mixed units** — status bar reports posts and images without distinguishing them; no aggregate queue progress.

## Proposed Download direction

- Single labelled primary **Add links** action; queue-wide controls grouped deliberately; destructive actions separated.
- Selection toolbar: **Pause · Open folder · Rename · Remove**.
- Default table: **Title (with thumb + metadata subline) · Status · Progress · Added · Actions**. Path and secondary
  metadata live in a closeable **right inspector**.
- Filters with counts: **All / Active / Done / Paused / Error** beside search.
- Aggregate **queue strip** with explicit units (`237 of 492 images`).
- Keep Table / List / Grid and the existing Post window.

### Implementation status (shared harmonization)

The Download workspace now uses the shared redesign system documented in
[`docs/ui-guidelines.md` §7](../ui-guidelines.md#7-shared-redesign-system-thread-library-post-picker-downloads):

- **Shared page chrome** — `.vripper-page`, `.vripper-page-head`,
  `.vripper-command-bar`, `.vripper-head-btn` and the shared `tableSearchBox`
  helper (280 px, 31 px high); the command bar uses the common counted filter
  chips (`.vripper-chip`), and the view switch uses the shared segmented
  controls.
- **Aligned table language** — Downloads normal rows moved from 84 px to the
  shared 70 px height (condensed stays 44 px), and the title thumbnail from
  68 px to the shared 42 px square used by the post picker. The native table
  menu is replaced by the same overlaid `.vripper-table-menu` column chooser
  used by Thread Library and the picker (opaque surface with a 1 px border so
  resized columns cannot bleed through it), with uppercase headers, shared cell
  padding and the 3 px accent selection inset. The checkbox selection column was
  removed so row selection matches Thread Library and the picker; the Table /
  List / Grid modes and persisted column layouts remain intact.
- **Shared status pills and inspector chrome** — Downloads (table, list and
  grid), Thread Library, Thread details, the post picker, the Post window image
  table, the Tasks list and the post Automation column/tab badge now use the
  same `StatusPill` component backed by `.vripper-status-pill` + tone variants (22 px, optional icon/dot). Multiple
  statuses (for example Sticky + Open)
  wrap through the shared `StatusPillGroup` container instead of per-screen
  chip/VBox styling. The Downloads list view and Grid tiles use the same
  `postStatusPillSpec` mapping; Photos mode images and Tasks map through
  `imageStatusPillSpec` / `taskStatusPillSpec`, and automation state through
  `actionStatePillSpec` (`AutomationStateBadgeCell` for the table column).
  The inspector uses `.vripper-inspector*` classes shared with Thread details
  and the Post window details pane; the selection bar uses
  `.vripper-selection-bar` and `.vripper-selection-*` instead of one-off inline
  styling, and paints the accent wash over an opaque `-color-bg-subtle` layer
  so table rows scrolling underneath cannot bleed through its label/actions.
  Row-action and table-menu icons are built with `rowActionIcon(...)`
  / `tableMenuIcon()` so `vripper-icon-row-action` and
  `vripper-icon-table-menu` join `AppThemeManager`'s scaled icon classes.
- `download-tab-mockup.html` was updated to the same tokens: 280 px search,
  70 px rows, 42 px thumbnails, no checkbox column, overlaid table menu and
  shared selection/inspector/row-action language.

## Rename &amp; post settings

Open **[`rename-post-settings-mockup.html`](rename-post-settings-mockup.html)**
in any browser. It is a self-contained single-file mockup (HTML + CSS + inline
SVG) with **Current · v7.7** reconstruction of the `Rename download post`
modal over the Downloads workspace and a **Proposed** inline naming design.

### Quick verdict

The current rename modal is too thin for the job: it asks for one string in
isolation, hides alternate titles behind an editable `ComboBox`, closes before
the asynchronous rename result is known, and has no sanitized/conflict
preview. The existing `RenameTask`/download race also causes issue #463.

### Friction findings

1. **Modal interrupts the queue** — `RenameFragment` is a small modal with one
   editable combo and one `Rename` button; it calls `close()` immediately after
   launching the rename, so failures only surface in Tasks/Logs.
2. **Hidden alternates, no preview** — `altTitles` are only in the dropdown;
   illegal characters, Windows reserved names, 240-byte truncation and existing
   folder conflicts are applied silently in `PathUtils.sanitize`.
3. **Bulk auto rename is blind** — `renameToFirst` applies the first resolved
   title to every selected post with no before/after preview or skipped list.
4. **Issue #463 (rename during download)** — `RenameTask` holds
   `PostMutationLock`, moves recorded files and updates `folderName`, but
   `ImageDownloadRunnable` writes to the frozen `task.post` snapshot from
   dispatch without taking the same lock. In-flight images recreate the old
   folder, leaving two directories.

### Proposed direction

- Drop the single-post rename modal in favour of **inline editing in the
  Details panel** (Downloads inspector + Post window Metadata tab share one
  component). Enter saves, Esc cancels; the selection-bar and context-menu
  Rename action focus that editor.
- Show alternative titles as **clickable chips**; click fills the field, **Auto rename** applies the first resolved
  title with inline Undo. For
  multi-select, Auto rename opens a small **review sheet** (before → after +
  skipped posts) instead of applying silently.
- Add **live sanitized destination preview** and inline validation/errors
  before committing.
- **Keep global:** download root, concurrency/timeouts/proxy, auto-start (Start/Pause already covers), auto-queue
  threshold, clear-completed, host
  toggles, Organization defaults, automation config, viewer/Post-window
  settings, Viper auth.
- Fix **#463** by serializing download finalization with `PostMutationLock` and
  resolving the current post folder at finalize/move time instead of relying on
  the frozen `task.post` snapshot.

### Implementation status

**Stage A — shipped.** Inline rename and naming live in the shared
`PostNamingSection` used by both the Downloads inspector (`PostInfoView`) and
the Post window Metadata tab (`PostDetailsPane`): collapsed folder name with
pencil edit, focused field with Save/Cancel (Enter/Esc), resolved-title chips,
sanitized destination preview and inline errors, single-post **Auto rename**
with inline Undo, and a multi-select **Auto rename review** sheet (`BulkRenameReviewFragment`). `RenameFragment` is
removed. The rename RPC now
validates blank/missing posts, awaits the task result and maps failures to
domain errors; the selection-bar and context-menu rename actions focus the
shared inline editor. **Issue #463 is fixed**: `ImageDownloadRunnable`
finalization takes `PostMutationLock` and resolves the current post folder via
`DownloadPersistence.findPost`; `RenameTask` sweeps leftover files and
`PersistenceWriter` protects authoritative folder names from stale hot-path
snapshots.

### Code anchors

| Area                             | File                                                                                                                                                                                |
|----------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Collection/rename workspace copy | `docs/ux/rename-post-settings-mockup.html`                                                                                                                                          |
| Shared inline naming component   | `.../gui/components/PostNamingSection.kt`                                                                                                                                           |
| Rename RPC errors                | `vripper-core/.../services/AppEndpointService.kt` (`rename`), `vripper-web/.../grpc/GrpcServerExceptionInterceptor.kt`, `.../gui/controller/PostController.kt`                      |
| Rename preview/planning helpers  | `.../gui/utils/RenameSupport.kt`                                                                                                                                                    |
| Multi-select review sheet        | `.../gui/components/fragments/BulkRenameReviewFragment.kt`                                                                                                                          |
| Rename/auto-rename triggers      | `.../gui/controller/PostsTabController.kt` (`rename`, `bulkRenameSelected`, context menu), `.../components/views/PostsView.kt` selection bar                                        |
| Inline rename entry points       | `.../gui/components/views/PostInfoView.kt` (`focusRename`, `autoRenamePost`), `.../gui/components/fragments/PostDetailsPane.kt`                                                     |
| Rename task + filesystem move    | `vripper-core/.../tasks/RenameTask.kt`, `vripper-core/.../utilities/FolderNames.kt`, `PathUtils.kt` (`rename`, `sanitize`)                                                          |
| Download finalize race (#463)    | `vripper-core/.../services/download/ImageDownloadRunnable.kt`, `DownloadCoordinator.kt`, `DownloadPersistence.kt` (`findPost`), `PersistenceWriter.kt` (`authoritativeFolderNames`) |
| Shared post lock                 | `vripper-core/.../services/KeyedLock.kt` (`PostMutationLock`)                                                                                                                       |
| Global Organization defaults     | `.../gui/components/fragments/DownloadSettingsFragment.kt`, `vripper-core/.../model/Settings.kt` (`DownloadSettings`), `PostCreationService.kt`                                     |
| Regression tests                 | `.../gui/utils/RenameSupportTest.kt`, `vripper-core/.../tasks/VgTasksTest.kt`, `services/PersistenceWriterTest.kt`, `services/download/ImageDownloadRunnableTest.kt`                |

## View menu &amp; app chrome

The View menu was a widget-visibility tray: **Queue actions** (F6, Downloads
header commands), **Details Inspector** (F7, Downloads only) and **Status Bar**
(F8). The queue group is a command group, not a view, and the inspector entry
was Downloads-only in an app-wide menu, so the menu was reworked into real
window/view chrome.

### Verdict

- **Queue actions** is removed from View, and its `visibleToolbarPanel`
  setting / F6 shortcut are retired: `Start all` / `Stop all` / `Clear`
  stay always visible in the Downloads header and remain in the File menu.
- **Details panel** is no longer a View-menu entry: one page-aware toggle in an
  app-wide menu was confusing next to each workspace's own inspector button.
  The inspector toggle stays in each workspace header/close button, and the
  global **F7** shortcut stays wired through the main scene (`MainView`) to
  toggle the active workspace's 306 px inspector on all five pages. The
  internal design-system name (inspector, `.vripper-inspector*`) is unchanged.
- **Downloads view** is no longer a submenu; the command-bar **Table / List /
  Grid** segmented control is the single view-mode control (`postsViewMode`
  persistence and sync are unchanged).
- **Navigation sidebar** is toggleable and persisted (`visibleSidebar`), with **Ctrl+B** as its shortcut; it hides the
  216 px left sidebar.
- **Status bar** keeps F8 and sentence case.
- **Appearance › Theme** mirrors Settings › Appearance (`theme` /
  `darkMode`); text-size items step `fontSize` within 8–28 and reset to 14.
  Menu popup scenes copy the owner scene stylesheets before measuring and
  `.context-menu` matches the custom font/icon rules, so top-level menus and
  nested submenus scale synchronously at every font size (accelerators stay
  aligned instead of relaying out after the default 14 px measurement).
- **Help → Keyboard shortcuts** (F1) opens a read-only shortcut reference
  grouped by surface (menus/app, Downloads, Thread Library/Subscriptions,
  Tasks/Logs, Post window/Viewer, dialogs/rename), covering the real
  accelerators and in-view keys. Key chips use the shared `.vripper-kbd` class
  also used by Diagnostics.
- File and View labels are sentence case (`Start all`, `Stop all`,
  `Navigation sidebar`, `Status bar`).

### Final View menu

```text
View
  ✓ Navigation sidebar     Ctrl+B   hides the 216 px left sidebar
  ✓ Status bar             F8
  ──────────────────────
  Appearance ▸
    Theme ▸ (7 themes from Settings)
    ─────
    Larger text
    Smaller text
    Reset text size
```

F7 still toggles the active workspace's details panel (no menu entry; in-page
toggle tooltips read `Toggle details panel [F7]`).

### Code anchors

| Area                                                                     | File                                                                                                                                                                     |
|--------------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| View menu, Appearance submenu, Help → Keyboard shortcuts entry           | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/MenuBarView.kt`                                                                                             |
| Sidebar visibility, global F7 active-workspace details toggle            | `.../components/views/MainView.kt`                                                                                                                                       |
| Keyboard shortcuts dialog (`ShortcutsFragment`)                          | `.../components/fragments/ShortcutsFragment.kt`                                                                                                                          |
| Always-visible queue actions + details panel tooltip                     | `.../components/views/PostsView.kt`                                                                                                                                      |
| `visibleSidebar` persistence (replaces `visibleToolbarPanel`)            | `.../utils/WidgetSettings.kt`, `.../model/WidgetsViewModel.kt`, `.../controller/WidgetsController.kt`                                                                    |
| Menu popup scaling (scene stylesheets + `.context-menu`, tracked scenes) | `.../utils/AppThemeManager.kt`                                                                                                                                           |
| Submenu / radio menu DSL helpers                                         | `.../fx/Menu.kt`                                                                                                                                                         |
| Shared key chip CSS (`.vripper-kbd`)                                     | `.../resources/me/vripper/gui/controls.css`                                                                                                                              |
| Details-panel tooltips across workspaces                                 | `.../components/views/PostInfoView.kt`, `ThreadDetailsPane.kt`, `TaskDetailsPane.kt`, `LogDetailsPane.kt`, `ThreadLibraryPane.kt`, `TaskTableView.kt`, `LogTableView.kt` |

## Keyboard shortcuts dialog

**Help → Keyboard shortcuts** (F1) opens a read-only reference dialog,
`ShortcutsFragment`, implemented with the shared About / Check for updates /
Add links dialog chrome: hero with a `COMMAND` icon tile, scrolling card
content, and a footer with an `Esc closes` hint plus an accent **Close**
default button.

- Default window **840 × 700** (minimum **640 × 520**, resizable); content
  scrolls so larger text sizes stay usable.
- Shortcuts are grouped by surface: **Menus & app**, **Downloads**, **Thread
  Library & Subscriptions**, **Tasks & Logs**, **Post window & Viewer**, and **Dialogs & inline rename**.
- Each row pairs the action label (wrapping) with right-aligned key chips using
  the shared `.vripper-kbd` class (`Typography.CAPTION` +
  `Typography.MONO`); this is the same chip style used for Diagnostics values.
- The list covers real app accelerators (`Ctrl+L`, `Ctrl+S`, `Ctrl+Q`,
  `Ctrl+Delete`, `Ctrl+P`, `Shift+S`, `Ctrl+X`, `Ctrl+B`, `F8`, `F1`, menu-bar
  focus keys), global **F7** details-panel toggle, and in-view keys for
  Downloads (Delete), Thread Library / Subscriptions (Enter / Delete / Esc),
  Tasks & Logs (Enter / Delete / log-follow navigation), the Post window Viewer
  and Photos browse mode (arrows, Home/End, `+`/`−`, `0`, Enter, `/`, `I`,
  F11, Esc) and dialogs / inline rename (Ctrl+Enter, Enter, Esc).
- No dead-end states: the reference is static and intentionally has no
  configurable keybindings.

### Code anchors

| Area                                                        | File                                                                                                                                                                                                                                                                                                                 |
|-------------------------------------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Shortcut reference dialog, sizing, grouped cards, key chips | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/ShortcutsFragment.kt`                                                                                                                                                                                                                               |
| Help menu entry + F1 accelerator                            | `.../components/views/MenuBarView.kt`                                                                                                                                                                                                                                                                                |
| Global F7 active-workspace details toggle                   | `.../components/views/MainView.kt`                                                                                                                                                                                                                                                                                   |
| Shared dialog hero/footer/card styles + `.vripper-kbd`      | `.../resources/me/vripper/gui/controls.css`                                                                                                                                                                                                                                                                          |
| In-view keyboard handlers                                   | `.../components/fragments/PostWorkspaceFragment.kt`, `.../components/fragments/AddLinksFragment.kt`, `.../components/views/ThreadLibraryPane.kt`, `.../components/views/ThreadPostPicker.kt`, `.../components/views/TaskTableView.kt`, `.../components/views/LogTableView.kt`, `.../components/PostNamingSection.kt` |

## Navigation: are the five tabs good UX?

They work, but they are not equal peers:

- **Downloads** = active workflow (work queue)
- **Thread Library / Subscriptions** = two library sources (keep the data separate)
- **Tasks / Logs** = diagnostics

A grouped sidebar scales better and saves vertical space:

```text
Work      Downloads (active count)
Library   Thread Library · Subscriptions
Monitor   Tasks · Logs
System    Settings
```

If top tabs stay, reduce to three primary tabs — **Downloads**, **Library**, **Activity** — with secondary tabs: Library
(`Threads` / `Subscriptions`) and Activity (`Tasks` / `Logs`).

## Implementation guidelines for future changes

Before editing the JavaFX UI, read [`../ui-guidelines.md`](../ui-guidelines.md).
It documents the shared typography tokens (enforced by `TypographyTest`), icon
alignment helper, theme/spacing conventions, selection semantics, the
Table/List/Grid parity checklist, and the shared redesign system (canonical
classes/geometry and mockup-sync rules) in §7. Repository-level agent rules live
in the root [`AGENTS.md`](../../AGENTS.md).

### Shared redesign system (future `ux-redesign` rule)

Downloads, Thread Library, Subscriptions and the post picker deliberately share
one visual system. Future redesigns must reuse it rather than fork another
screen-specific copy. Thread Library and Subscriptions additionally share the
`ThreadLibraryPane` workspace implementation, parameterized per tab:

- **CSS lives in** `vripper-gui/src/main/resources/me/vripper/gui/controls.css`:
  `.vripper-page`, `.vripper-page-head`, `.vripper-head-btn`,
  `.vripper-command-bar`, `.vripper-search-box` / `.vripper-search-input`,
  `.vripper-chip`, `.vripper-table-pane`, `.vripper-table`,
  `.vripper-table-cell` / `.vripper-table-first-cell` /
  `.vripper-table-actions-cell`, `.vripper-row-actions` / `.vripper-row-action`
  / `.vripper-row-primary`, `.vripper-post-thumb`, `.vripper-glyph`,
  `.vripper-status-pill*`, `.vripper-table-menu`, `.vripper-selection-bar*`,
  and `.vripper-inspector*`.
- **Shared JavaFX helpers**: `tableSearchBox(...)` in
  `.../components/SearchField.kt`, `countedFilterPills(...)` in
  `.../components/QuickFilterPills.kt`, `StatusPill` / `StatusPillGroup` /
  `StatusPillSpec` in `.../components/StatusPills.kt` (with domain mappings
  `threadStatusPillSpecs` in `ThreadStatusPills.kt`, `postStatusPillSpec` in
  `PostStatusPills.kt`, `imageStatusPillSpec` in `ImageStatusPills.kt`,
  `actionStatePillSpec` in `ActionStatePills.kt` and `taskStatusPillSpec` in
  `TaskStatusPills.kt`), plus `rowActionIcon(...)` / `tableMenuIcon()` in
  `.../components/IconGraphic.kt`. The table automation column uses
  `AutomationStateBadgeCell` in `.../components/cells/PostsTableCells.kt`.
- **Canonical geometry**: 72 px page header, 34 px table header, 70 px post /
  thread rows, 64 px compact picker rows, 42 px post thumbnail, 34 px thread
  glyph, 280 px search box, 27 px chips/row actions, 306 px docked inspector,
  floating 40 px selection bar. Screen-specific classes are allowed only for
  genuine differences (for example `.vripper-picker-back`).
- **Keep every mockup in sync** with live tokens. When a shared dimension or
  class changes, update the live CSS/JavaFX and every proposed mockup under
  `docs/ux/` in the same change. Historical “Current · v7.6” reconstruction
  frames stay faithful to the old UI and are not restyled.

## Code anchors

| Area                                              | File                                                                      |
|---------------------------------------------------|---------------------------------------------------------------------------|
| Five top tabs                                     | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/MainView.kt` |
| Icon-only toolbar + shared search                 | `.../components/views/ActionBarView.kt`                                   |
| View switch, filter pills, bottom split           | `.../components/views/PostsView.kt`                                       |
| 11-column table, context-menu actions             | `.../components/views/PostsTableView.kt`                                  |
| Always-on details panel                           | `.../components/views/PostInfoView.kt`                                    |
| Status bar units and counters                     | `.../components/views/StatusBarView.kt`                                   |
| Defaults (`visibleInfoPanel = true`, split `0.7`) | `.../utils/WidgetSettings.kt`                                             |
| Semantic typography tokens                        | `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css`  |
| Typography guard test                             | `vripper-gui/src/test/kotlin/me/vripper/gui/utils/TypographyTest.kt`      |

## Post window

Open **[`post-window-mockup.html`](post-window-mockup.html)** in any browser. The
same illustrative post (*Aurora — Morning Light*, 24 images: 21 downloaded, 1
downloading at 62%, 1 pending, 1 error) appears in both views, each shown in the
default **900 × 650** separate OS window on the 1400 × 860 board.

The shipped UI calls this the **Post window**, with **Photos** and **Viewer**
modes; Settings groups its tuning under **Viewing**. The historical **Current ·
v7.6** frame and reconstruction below keep the old `Overview` / `View` labels
faithfully.

### Current — v7.6 reconstruction

Assembled from the JavaFX source rather than a pixel capture:

- Separate non-modal window titled `"<post title>  •  Overview"`, default
  900 × 650 with remembered geometry; Esc closes; opened from the post list /
  context menu in Overview mode and toggles to single-image View.
- Window toolbar: **Overview / View** toggles, prev/next, then image-viewer zoom
  controls. In Overview Grid mode Fit/100% hide and the remaining zoom-out /
  slider / zoom-in silently drive tile size (80–400, default 200); in Table mode
  they disappear.
- Pane header: **Grid / Table** toggles left, **Details** right (default on),
  above a 0.7 / 0.3 SplitPane.
- Grid: 8 px gaps, 200 px tiles (2 columns at 900 px), translucent cards,
  selected tile accent border, right-anchored gray download shade, caption
  filename + `Downloaded • 2.4 MB` / `Downloading 43% • …` / `Error` /
  `Pending`, double-click activates; no search/filter/sort.
- Table (not shown in the static frame): 76 px rows, Preview · Index · Link ·
  Progress · Filename · Status · Size · Downloaded, hover preview, column menu.
- Details panel: one scroll containing General (Start/Stop + 11 fields) and
  Automation (state, missing fields, error, 4-row custom fields, Save fields /
  Run action / Retry action / Skip action; four buttons overflow the narrow
  column).
- Status bar: centered `24 photos`; source chip and left image info hidden;
  3 px loading strip reserved at the bottom.
- Keyboard: Left/Right wrap selection, Home/End, `+`/`=`/`-` adjust tile size,
  `0` resets to 200, Esc closes. No Enter activation handler.

### Friction findings

1. **Two chrome rows for one browsing job** — Overview/View (v7.6 labels) and
   tile sizing in the window toolbar, Grid/Table and Details in a second pane
   header.
2. **Image-viewer zoom chrome leaks into browse mode** — an unlabeled slider
   changes meaning from zoom to tile px; in Table mode it leaves an empty row.
3. **Cramped default composition** — at 900 × 650 with 200 px tiles only two
   columns fit; the 30% details column clips four automation buttons.
4. **Read-only metadata and actions share one scroll** — Start/Stop and 11
   fields push Automation, custom fields and its four actions below the fold.
5. **Weak selection / activation** — double-click is the only route to the
   Viewer; no selected-file strip, no Enter handler.
6. **Ambiguous download state on tiles** — gray shade over art plus tiny
   caption text; no in-post search, filter or sort to find errors/pending files.
7. **Post progress disappears in browse mode** — status bar only says
   `24 photos`; queue/progress and tile size are hidden in details or Settings.

### Proposed Post window direction

- **One command bar**: Photos/Viewer and Grid/Table as explicit segmented
  switches beside prev/next, search, and Details toggle; no duplicate controls.
- **Scoped browse row**: status filter chips with counts, Sort, and a labelled **Tile** slider in px (80–400) only in
  Grid mode.
- **Calmer tiles**: 168 px default so three columns fit beside the inspector at
  900 × 650. One status cue per tile — a caption dot + status label — with no
  duplicate overlay pill; downloaded thumbnails stay full-color, while pending,
  paused and error tiles desaturate and dim so they read as not downloaded;
  downloading keeps the bottom progress bar. Selection card with check; primary **Open image** in a selection bar
  (double-click or Enter).
- **Pinned inspector summary**: title, author/hosts, aggregate 21/24 progress,
  queue position, labelled Start/Stop; Details toggle collapses the inspector.
- **Metadata / Automation tabs**: grouped read-only fields vs. automation state
  with missing-field badge, custom fields and Save/Run/Retry/Skip; reminder card
  opens the Automation tab.
- **Status + typography**: aggregate status bar with keyboard hints; semantic
  `Typography.kt` roles in relative `em` so Appearance scaling still applies.
- Every existing capability remains reachable (Grid/Table, 80–400 tile size,
  details toggle, all General fields, automation actions, mode switching,
  prev/next, keyboard shortcuts, Esc, geometry persistence).

### Implementation status (proposal shipped)

The Post window now follows the proposed workspace:

- One command bar with Photos/Viewer and Grid/Table segmented switches,
  prev/next, live filename/index search (`/`), and Details; single-image Viewer
  zoom controls appear only in Viewer mode.
- Browse filter row with counted status chips (All / Downloaded / Active /
  Pending / Paused / Error), Sort (Index / Filename / Status / Size) and a
  labelled Tile slider (80–400 px) shown only in Grid mode.
- 168 px default tiles with a single caption status line (dot + label + status
  color) instead of the duplicate overlay badge; downloading shows the bottom
  progress bar. Downloaded thumbnails stay full-color while downloading,
  pending, paused and error thumbnails are dimmed/desaturated so they read as
  not downloaded.
- Selection bar with **Open image** (double-click or Enter).
- Details panel with pinned post summary and Start/Stop, **Metadata** / **Automation** tabs, wrapped automation
  actions and a reminder card that
  opens Automation.
- The Table-mode Status column and the Automation tab count badge use the
  shared `StatusPill` component (`imageStatusPillSpec` and warning tone), so
  they match Downloads, Thread Library and the post picker across themes and
  font scaling.
- Status bar in browse mode shows aggregate post progress plus keyboard hints.

### Code anchors

| Area                                                              | File                                                                                                                                 |
|-------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------------------------------|
| Window, shared command bar, status bar, shortcuts                 | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/PostWorkspaceFragment.kt`                                           |
| Filter/sort row, selection bar, SplitPane, grid/table, tile cells | `.../components/fragments/PostWorkspacePane.kt`                                                                                      |
| Pinned summary, Metadata / Automation tabs, custom fields         | `.../components/fragments/PostDetailsPane.kt`                                                                                        |
| Virtualized grid geometry and clicks                              | `.../components/fragments/VirtualGridView.kt`                                                                                        |
| Window geometry persistence + Esc close                           | `.../components/fragments/WindowGeometryController.kt`, `.../fx/Component.kt`                                                        |
| Defaults (900 × 650, Grid, 168 px, details on, divider 0.7)       | `.../utils/WidgetSettings.kt`, `.../model/settings/WorkspaceSettingsModel.kt`, `.../components/fragments/ViewingSettingsFragment.kt` |
| Post window entry point                                           | `.../controller/PostsTabController.kt` (`openPostWindow`)                                                                            |
| Table cells used by Photos mode                                   | `.../components/cells/ProgressTableCell.kt`, `.../components/cells/StatusTableCell.kt`                                               |
| Semantic typography tokens                                        | `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css`                                                             |

## Viewer mode (single-image viewer)

Open **[`viewer-mockup.html`](viewer-mockup.html)** in any browser. Both frames
show the same post (*Aurora — Morning Light*, 24 images) and the same displayed
image (`aurora_001.jpg`, 3840 × 2560, JPEG, 2.4 MB, 42% zoom) in the default **900 × 650** Post window on the 1400 × 860
board. Two right-hand state insets
cover the unavailable-image states that cannot share the main frame.

### Current — v7.6 reconstruction

Assembled from the JavaFX source rather than a pixel capture:

- Window title: `aurora_001.jpg  •  3840 × 2560  •  42%` (filename, real
  resolution and zoom only while the image is displayed; falls back to the
  filename or `Image Viewer` when unavailable in v7.6).
- Window toolbar (v7.6 labels): **Overview / View** toggles, prev/next, then
  `Fit`, zoom-out, unlabeled 160 px zoom slider (fit → 400%), zoom-in, `100%`.
- Canvas: borderless ScrollPane with no scrollbars, image centred and pan by
  drag, 120 ms fade on navigation. No gesture hint; wheel up/down navigates
  previous/next instead of zooming.
- Minimap: 180 × 140 max, dark translucent silhouette with a white viewport
  box, bottom-right 12 px margin, shown only when zoomed past the viewport;
  draggable to pan.
- Status bar: left `aurora_001.jpg  •  3840 × 2560  •  JPEG  •  2.4 MB`, centred
  `1 of 24`, right source chip (`Downloaded · local` / `Downloaded · server` /
  `Not downloaded` / `Missing or moved`, with explanatory tooltip), plus a
  reserved 3 px indeterminate loading strip that appears only after 300 ms.
- Unavailable states: centred heading `Not downloaded yet` or
  `Downloaded file is missing or moved` on a blank canvas; no recovery actions.
- Keyboard: Left/Right wrap, Home/End, `+`/`=`/`-` zoom, `0` fit, Esc closes.
- Settings: fade animation, decoded cache MB (512), disk cache MB (512), byte
  preload radius (3), byte preload concurrency (2), decode preload concurrency (1).

### Friction findings

1. **Raw toolbar, no hierarchy** — mode switch, navigation, text preset
   buttons and an unlabeled slider sit in one flat row.
2. **Zoom state hidden in the OS title bar** — no slider readout, no Fit/100%
   active state, fit percentage (21% here) invisible.
3. **No navigation context** — only `1 of 24`; neighbours' download state is
   invisible until landing on a blank canvas.
4. **Dead-end empty states** — “not downloaded” and “missing or moved” show only
   a heading, with no retry, skip or Photos route.
5. **Wheel navigates instead of zooming** — surprises image-viewer users, has
   no hint, and persists while zoomed.
6. **Duplicated metadata** — title and status bar repeat filename, dimensions
   and zoom; position is split into the centre.
7. **No immersive mode** — toolbar and status bar always occupy space.
8. **Loading feedback only at the bottom edge** — a 3 px strip after 300 ms.

### Proposed Viewer mode direction

- **One command bar** with three named clusters: Photos/Viewer segmented switch
    + prev / `1 of 24` position chip / next; a bordered zoom group (`−`, slider,
      live `42%` readout, `+`) plus `Fit` / `100%` segmented presets with active
      state; Filmstrip toggle, Info and Fullscreen utilities.
- **Filmstrip** of neighbouring images using the same state semantics as the
  Photos mode tiles (full colour downloaded, dimmed/desaturated
  downloading/pending/error, progress bar, caption dots, accent ring active),
  click to jump; toggle persisted as `filmstripVisible` under Viewing →
  Single-image viewer (default on).
- **Discoverable canvas gestures**: wheel zooms around pointer, Shift+wheel /
  horizontal trackpad scroll browses, drag pans, double-click toggles
  Fit ↔ 100%; subtle on-canvas hint pill; existing keys remain.
- **Minimap retained** bottom-right above the filmstrip whenever zoomed.
- **De-duplicated info**: window title stays the post title, position lives in
  the navigation chip, status bar keeps file facts + keyboard hints + source
  chip, loading strip stays reserved at 3 px.
- **Info popover (ⓘ)** with file, post, position, dimensions, format, size,
  download status and source explanation; **F11 fullscreen** hides chrome until
  the pointer hits an edge (Esc exits fullscreen first).
- **Recovery cards** for unavailable images preserving the two distinct causes
  and local/server wording, with **Next downloaded image** / **Retry load** and **Open Photos** actions.
- Every capability remains reachable (deep zoom, cache/preload settings, fade
  toggle, 100% fit cap, 400% max, minimap drag, shortcuts, wrap navigation,
  Photos mode switch, geometry persistence, Esc).

### Implementation status (proposal shipped)

Viewer mode now follows the proposed viewer:

- One command bar with Photos/Viewer segmented switch, prev / `N of M` position
  chip / next, bordered zoom group (`−`, slider, live `%`, `+`), `Fit` / `100%`
  segmented presets with active state, and Filmstrip / Info / Fullscreen
  utilities; the slider shrinks first on narrow windows.
- Filmstrip of the post's images beneath the canvas using Photos mode tile state
  semantics (full-color downloaded, dimmed/desaturated downloading/pending/
  error, progress bar, caption status dots, accent-ring active item); click to
  jump, persisted as `filmstripVisible` under Viewing → Single-image viewer (default on).
- Pointer-anchored wheel zoom, Shift+wheel / horizontal-trackpad browsing, drag
  pan, double-click Fit ↔ 100%, and an on-canvas hint pill; existing keys work
  unchanged. A persisted **Mouse wheel** preference under Viewing → Single-image
  viewer switches between *Zoom at pointer* (default, as proposed) and *Browse
  previous / next* (the previous wheel navigation); the hint pill follows it.
- Window title is the post title, status bar with filename + file facts +
  keyboard hints + source chip, loading strip reserved at 3 px with the 300 ms
  debounce.
- Compact top-right info card (toolbar ⓘ or `I`) with a distinct panel surface,
  header/close row and file, post, position, dimensions, format, size, download
  status and local/server explanation; F11 fullscreen hides chrome until the
  pointer touches the top or bottom edge. Esc exits fullscreen first (without
  closing the window), then closes the info card, then the window.
- Recovery cards for unavailable images preserve the “Not downloaded yet” vs
  “Missing or moved” (local/server) distinction and offer **Next downloaded
  image** / **Retry load** and **Open Photos**. A missing image whose download
  finishes while on screen reloads automatically.

Deviations from the mockup: the info sheet is removed from view while fullscreen
chrome is hidden (restored when chrome returns); the `I` shortcut is an addition
to the toolbar ⓘ button; the zoom slider's 64 px minimum allows it to yield
space first on narrow windows; the mouse-wheel behaviour is configurable in
Viewing → Single-image viewer (`wheelBehavior`) while the proposed zoom-at-pointer
remains the default.

### Code anchors

| Area                                                                                                             | File                                                                                                                                                                                   |
|------------------------------------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Title, command bar, status bar, recovery cards, info/fullscreen, keys/gestures, fade, loading strip, mode switch | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/PostWorkspaceFragment.kt`                                                                                             |
| Image view, ScrollPane, minimap, pointer-anchored zoom and double-click targets                                  | `.../components/fragments/ImageCanvasPane.kt`                                                                                                                                          |
| Fit/zoom state, readout, Fit/100% presets, clamping                                                              | `.../components/fragments/ViewZoomController.kt`                                                                                                                                       |
| View-mode filmstrip and tile-state semantics                                                                     | `.../components/fragments/ViewFilmstrip.kt`                                                                                                                                            |
| In-window info sheet                                                                                             | `.../components/fragments/ViewInfoPanel.kt`                                                                                                                                            |
| High-resolution deep-zoom swap (unchanged)                                                                       | `.../components/fragments/DeepZoomController.kt`                                                                                                                                       |
| Encoded info, source sizes, loading/preload/cache for filmstrip state                                            | `.../components/fragments/ImageLoadPipeline.kt`                                                                                                                                        |
| `downloaded` flag and cached thumbnails                                                                          | `.../components/fragments/ImageSource.kt`, `.../utils/ImageCacheManager.kt`                                                                                                            |
| `filmstripVisible` and `wheelBehavior` settings + existing viewer preferences                                    | `.../model/settings/ImageViewerSettingsModel.kt`, `.../utils/WidgetSettings.kt`, `.../components/fragments/ViewingSettingsFragment.kt`, `.../components/fragments/SettingsFragment.kt` |
| Geometry persistence and Esc close precedence                                                                    | `.../components/fragments/WindowGeometryController.kt`, `.../fx/Component.kt`                                                                                                          |
| Semantic typography and icon colour helper                                                                       | `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css`, `.../components/IconGraphic.kt`                                                                              |
| Shared command-bar, status-bar and overlay control tokens                                                        | `.../resources/me/vripper/gui/controls.css`, `.../utils/AppThemeManager.kt`                                                                                                            |

## Thread Library

Open **[`thread-library-mockup.html`](thread-library-mockup.html)** in any browser.
Both frames show the same illustrative threads in the 1400 × 860 app window:
**Current · v7.6** reconstruction vs. **Proposed** metadata workspace, with the
View tabs (`#current` / `#proposed`), Light / Dark toggle, and Notes drawer with
numbered callouts and a core entity field map.

### Quick verdict

The core entity is rich (19 fields), but the GUI drops five of them and the tab
is a raw 10-column table with hidden state and actions:

1. **No page context** — no page heading or summary counts; the count lives only
   in the sidebar, and destructive **Clear library** sits beside search.
2. **Ten unscaled columns** — Title 350 px + URL 350 px push Starter, Last post,
   Last poster, Replies and Views past the viewport, requiring horizontal scroll.
3. **Core fields are dropped** — `ThreadEntity` has 19 fields; `ThreadModel` and
   `ThreadController.threadModelMapper` map only 14, omitting `id`, `forumId`,
   `starterId`, `created`, and `lastPostId`.
4. **State is invisible** — `open`, `sticky` and `newestPostId` reach the model
   but are never rendered or searchable.
5. **Actions are hidden** — Select posts, Open link and Delete live only in the
   context menu; double-click is the only visible route; there is no selection
   bar or details inspector.
6. **Removal wording is ambiguous** — “Delete” only removes the library record.

### Proposed Thread Library direction (shipped)

- **Page header** with live summary counts (`128 threads · 121 open · 7 locked ·
  6 sticky`), a details toggle, and confirmed **Clear library** moved into an
  overflow menu.
- **Search + counted filters** — All / Open / Locked / Sticky beside search;
  search covers title, URL, forum, starter, last poster and every ID.
- **Prioritised default table** — Title (forum · starter · thread ID subline),
  Status (Open / Locked / Sticky), Posts (total + replies/views), Last activity (date + poster), Actions. The persisted
  column menu keeps every field
  available inline.
- **Visible row actions + adaptive selection bar** — Select posts and Open link
  on hover/selection; one selected shows Select posts / Open link / Remove,
  multiple selected shows Remove selected. Double-click, Enter, context menu and
  Delete key remain.
- **Closeable details inspector** grouping all 19 core entity fields under
  Thread / Activity / State / Local record (record ID, forum ID, starter ID,
  created, last post ID, newest post ID included).
- Preserve persisted column layouts, live local/remote `StateStream` updates,
  loading / connection-failure / empty / no-match states, and the shared
  in-workspace post picker.

### Data model requirement (implemented)

`ThreadEntity` (core) is the source of truth. `ThreadModel` now carries JavaFX
properties for all 19 fields including `id`, `forumId`, `starterId`, `created`
and `lastPostId`; both `ThreadController` and `SubscriptionController` map every
field and `ThreadModel.updateFrom` copies them on upsert. `thread.proto`
already carried all 19 fields, so no schema or wire change was needed.

### Implementation status (proposal shipped)

The Thread Library tab now follows the proposed workspace:

- Page header with live summary counts (`threads · open · locked · sticky`),
  details inspector toggle and confirmed **Clear library** in the overflow menu.
- Command bar with search (`Search threads, IDs, people`) over title, URL,
  forum, prefix, starter, last poster, created date and every ID, plus counted **All / Open / Locked / Sticky** filter
  chips and the watcher note.
- Prioritised default columns: **Title** (glyph + title + `Forum · by Starter ·
  #threadId` subline), **Status** (shared Open / Locked / Sticky pills, wrapping
  when multiple values are present), **Posts**
  (`N posts` + replies/views), **Last activity** (date + poster) and row actions (Select posts / Open link). Optional
  persisted columns expose every remaining
  field inline from the column chooser.
- Hover/selected row actions; double-click, Enter, context menu and Delete key
  remain. Adaptive floating selection bar shows Select posts / Open link /
  Remove for one thread and Remove selected for multiple.
- Closeable right **Thread details** inspector (306 px) with all 19 fields
  grouped under Thread / Activity / State / Local record, live-updating with
  selection and `StateStream` changes. Visibility persists as
  `visibleThreadDetailsPanel` (default open) in the widgets settings JSON.
- Loading / connection-failure / empty / no-match placeholders retained; empty
  state adds auto-queue guidance under “No threads in the library yet”.
- Legacy persisted column ids for optional fields were renamed so upgraded
  layouts start on the default columns and actions; new widths/order/visibility
  persist under `TableId.THREADS`.

### Code anchors

| Area                                                                                                                              | File                                                                                                                                     |
|-----------------------------------------------------------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------------------------------|
| Shared library workspace: header, command bar, columns, row actions, selection bar, inspector wiring, refresh/clear, placeholders | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/ThreadLibraryPane.kt`                                                       |
| Thread Library tab config and view wrapper                                                                                        | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/ThreadTableView.kt`                                                         |
| Closeable details inspector (all 19 fields)                                                                                       | `.../components/views/ThreadDetailsPane.kt`                                                                                              |
| Table cells, row actions and shared status pills                                                                                  | `.../components/cells/ThreadTableCells.kt`, `.../components/StatusPills.kt`, `.../components/ThreadStatusPills.kt`                       |
| Search matching, quick filters, counts and formatters                                                                             | `.../components/views/ThreadLibrarySupport.kt`                                                                                           |
| All-19-field mapping, delete/clear/grab/download                                                                                  | `.../controller/ThreadController.kt`, `.../controller/SubscriptionController.kt`                                                         |
| GUI properties for all 19 fields and `updateFrom`                                                                                 | `.../model/ThreadModel.kt`                                                                                                               |
| Core 19-field entity and remote proto                                                                                             | `vripper-core/src/main/kotlin/me/vripper/entities/ThreadEntity.kt`, `vripper-core/src/main/proto/thread.proto`                           |
| Shared post picker drill-in                                                                                                       | `.../components/views/ThreadPostPicker.kt`, `.../components/views/ThreadPostPickerSupport.kt`, `.../components/cells/PostPickerCells.kt` |
| Persisted columns and table id                                                                                                    | `.../utils/TableLayouts.kt`, `.../fx/Tables.kt`                                                                                          |
| Search state, quick filter, library nav group and count                                                                           | `.../components/Shared.kt`, `.../components/Filters.kt`, `.../components/views/MainView.kt`                                              |
| Inspector visibility persistence                                                                                                  | `.../utils/WidgetSettings.kt`, `.../model/WidgetsViewModel.kt`, `.../controller/WidgetsController.kt`                                    |
| Thread styling tokens                                                                                                             | `.../resources/me/vripper/gui/controls.css`                                                                                              |
| Typography tokens, guard and library tests                                                                                        | `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css`, `TypographyTest.kt`, `ThreadLibrarySupportTest.kt`             |

## Subscriptions

Open **[`subscriptions-mockup.html`](subscriptions-mockup.html)** in any browser.
Both frames show the same illustrative subscriptions in the 1400 × 860 app
window: **Current · v7.6** reconstruction vs. **Proposed** shared Thread Library
workspace, with the View tabs (`#current` / `#proposed`), Light / Dark toggle,
and Notes drawer with numbered callouts and the 19-field map.

### Current — v7.6 reconstruction

- Toolbar row: bare `Search subscriptions` field, flat `Refresh subscriptions`
  and destructive `Clear subscriptions` buttons as peers.
- Nine-column table (`Title 360`, Count 70, Forum 160, Prefix 120, Starter 140,
  Last post 140, Last poster 140, Replies 80, Views 80 — 1,290 px total) with
  the default JavaFX table menu and no row actions.
- Double-click / context menu open the post picker (Select posts, Open link);
  Delete key removes rows after confirmation; no selection bar, details
  inspector, page header, summary counts or status filters.
- Loading, Connection Failure, empty (`No subscriptions yet`) and no-match (`No matching subscriptions`) placeholders
  exist, with no guidance.

### Friction findings

1. **No page context** — the tab opens straight onto search + table; the
   count lives only in the sidebar/window title.
2. **Refresh and Clear are peers** — a non-destructive action and a destructive
   one sit as identical flat buttons beside search.
3. **Nine raw columns force horizontal scroll** — 1,290 px against a 1,184 px
   workspace.
4. **State is invisible** — `open`, `sticky` and `newestPostId` reach
   `ThreadModel` but are never rendered or filterable.
5. **Actions are hidden** — Select posts / Open link live only in double-click
   and the context menu; no row actions, selection bar or details view.
6. **Duplicates Thread Library** — same `ThreadModel`, same 19-field record,
   separate raw implementation.
7. **Empty state has no route forward** — nothing explains that watched threads
   arrive from Refresh.

### Proposed Subscriptions direction (shipped)

- **Reuse one shared workspace** — `ThreadLibraryPane` hosts both tabs with
  per-tab config (`ThreadLibraryConfig` + `ThreadLibrarySource`);
  `SubscriptionTableView` and `ThreadTableView` are thin `View` wrappers.
- **Page header with live context** — `Subscriptions` + summary counts (`subscriptions · open · locked · sticky`),
  labelled **Refresh** action,
  confirmed **Clear subscriptions** in the overflow menu, and the details
  toggle.
- **Shared search + counted filters** — 280 px search (`Search subscriptions, IDs, people`) over title, URL, forum,
  prefix, starter,
  last poster, created date and every ID; **All / Open / Locked / Sticky** chips
  with live counts and `Watcher refreshes subscriptions` note.
- **Prioritised persisted table** — Title (glyph + forum · starter · thread ID),
  Status, Posts, Last activity, Actions under `TableId.SUBSCRIPTIONS`; optional
  `field-*` columns keep every field available from the column chooser.
- **Visible actions + adaptive selection bar** — hover/selected row actions,
  Select posts / Open link / Remove vs Remove selected, plus double-click,
  Enter, context menu and Delete key; post picker keeps `← Subscriptions`.
- **Closeable 19-field details inspector** — `Subscription details` with
  empty `No subscription selected` / `Select a subscription to see all 19
  metadata fields.` and `SubscriptionEntity` footnote.
- **Subscription wording and states** — empty guidance
  `Watched threads appear here after refreshing subscriptions.`, remove title
  `Remove subscriptions`, clear title `Clear subscriptions`, all placeholders
  and confirmation prompts preserved.

### Implementation status (proposal shipped)

- Subscriptions now renders through `ThreadLibraryPane` with
  `ThreadLibraryConfig` (title, nouns, search/filter state, table id, picker
  origin, wording, icons, details visibility, clear/remove prompts, Refresh)
  and `ThreadLibrarySource` (`subscriptionChanges`, delete, clearAll, refresh).
- `Shared.subscriptionQuickFilter` stores the tab's quick filter; search continues
  to use `Shared.subscriptionsSearchInput`. Both tabs share
  `ThreadLibrarySupport` matching/counting/formatters, `ThreadDetailsPane`,
  `ThreadTitleCell`, `ThreadRowActionsCell` and all shared CSS classes.
- `visibleSubscriptionDetailsPanel` persists in the widgets settings JSON beside
  `visibleThreadDetailsPanel` (both default open), with separate tab state.
- Legacy subscription column ids are superseded by the shared default/optional
  columns under `TableId.SUBSCRIPTIONS` (legacy overlap on `title` applies);
  every field remains available in the column chooser.
- Existing behavior preserved: live local/remote `StateStream`, delete/clear
  confirmations, refresh, column layout persistence, loading / connection
  failure / empty / no-match placeholders, notification picker drill-in and
  the post picker origin `Subscriptions`.

### Code anchors

| Area                                                                                                                        | File                                                                                                                  |
|-----------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------|
| Shared Thread Library / Subscriptions workspace                                                                             | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/ThreadLibraryPane.kt`                                    |
| Subscriptions tab config and view wrapper                                                                                   | `.../components/views/SubscriptionTableView.kt`                                                                       |
| Thread Library tab config and view wrapper                                                                                  | `.../components/views/ThreadTableView.kt`                                                                             |
| Configurable 19-field inspector                                                                                             | `.../components/views/ThreadDetailsPane.kt`                                                                           |
| Configurable title/row-action cells                                                                                         | `.../components/cells/ThreadTableCells.kt`                                                                            |
| Search matching, quick filters, counts, formatters                                                                          | `.../components/views/ThreadLibrarySupport.kt`                                                                        |
| Subscription mapper, delete/clear/refresh                                                                                   | `.../controller/SubscriptionController.kt`                                                                            |
| Shared search/filter state and view model                                                                                   | `.../components/Shared.kt`, `.../components/Filters.kt`, `.../model/ThreadModel.kt`                                   |
| Inspector visibility persistence                                                                                            | `.../utils/WidgetSettings.kt`, `.../model/WidgetsViewModel.kt`, `.../controller/WidgetsController.kt`                 |
| Persisted columns and `TableId.SUBSCRIPTIONS`                                                                               | `.../utils/TableLayouts.kt`, `.../fx/Tables.kt`                                                                       |
| Shared styling and type roles (including `.vripper-command-select`, `.vripper-inspector-result`, `.vripper-inspector-post`) | `.../resources/me/vripper/gui/controls.css`, `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css` |

## Tasks

Open **[`tasks-mockup.html`](tasks-mockup.html)** in any browser. The same nine
illustrative tasks (1 running, 1 waiting, 4 succeeded, 2 warnings, 1 failure)
appear in both views on the 1400 × 860 app board.

### Quick verdict

Tasks already stream the full `TaskEntity` record through the shared
`StatusPill` + `taskStatusPillSpec` mapping, but it is presented as a wall of
tall cards under a raw toolbar instead of the shared activity workspace used by
Downloads, Thread Library and the post picker. **Useful data · buried in card
chrome.**

### Current — v7.6 reconstruction

- `TaskTableView` is a root `VBox` with no `.vripper-page` shell or page header.
  Its only title is the sidebar badge (`totalCountProperty`) and the section
  header label is never shown.
- Toolbar mixes weights: bare 240 px `Search tasks` field, `Clear tasks` as a
  peer button with a trash icon, muted `Category` label + native combo box, then
  far-right uncounted `Status` segmented pills (`All / Active / Success /
  Issues`).
- Cards are display-only, variable-height `ListCell`s with a 4 px coloured left
  border (`statusColor()`), status pill, title, inline-styled category chip,
  `yyyy-MM-dd HH:mm:ss` timestamp and unlabeled dismiss `X`. Indented body shows
  optional description, up to 3 related-post links (`+N more`), and a result
  preview cropped at 260 chars / 3 lines.
- No selection model, row keyboard navigation, context menu, copy, full result
  or related-post view except the two `Alert` dialogs (`Show full result` with a
  monospaced `TextArea`, and the related-posts list dialog).
- Empty message switches between `No tasks yet` and `No matching tasks` with no
  guidance; there are no loading or connection-failure placeholders.

### Friction findings

1. **No page context or shared chrome** — no page heading, live summary counts
   or inspector; none of the `.vripper-page` / `.vripper-command-bar` language
   used by the other workspace tabs.
2. **Flat toolbar of mixed weight** — search, destructive clear, category
   combobox and status pills compete; category has a redundant text label; the
   filters have no counts.
3. **Tall, repetitive cards** — status appears as border + pill, plus category
   badge, timestamp and dismiss X above every card; only about six tasks fit at
   once, making scanning and triage slow.
4. **Hidden or modal actions** — dismiss is a tiny unlabeled X; full result and
   extra related posts open alert dialogs; no selection, keyboard flow, context
   menu or copy result.
5. **Under-reported state** — no running/waiting/issues summary, no filter
   counts, no loading/error placeholder and no guidance on empty/no-match.
6. **Metadata competes with content** — raw full timestamps sit in each card
   header; `createdAt`, task ID and post entity ID are never surfaced; the result
   preview is cut arbitrarily.

### Proposed Tasks direction (implemented)

- Shared **page header** — `Tasks` plus live summary (`N tasks · N running · N waiting · N issues`). Confirmed **Clear
  tasks**
  moves into the overflow menu; a details panel toggle sits beside it.
- Shared **command bar** — 280 × 31 px `tableSearchBox` over the existing search
  coverage (name, description, category, status, result, related posts/URLs);
  counted **All / Active / Success / Issues** chips via `countedFilterPills`;
  compact category select; `Newest activity first` note.
- Prioritised **70 px table** — **Status** (`taskStatusPillSpec`) · **Task**
  (34 px category glyph, title, `category · description` subline) · one-line **Result** preview · **Updated** (date /
  time) · row actions. Default sort
  updated-newest first; sortable headers.
- **Visible actions + adaptive selection bar** — hover/selected **Copy result**
  and **Dismiss** row actions; context menu with explicit scope (`Copy result`,
  `Dismiss task`, `Dismiss selected`); floating bar adapts between one task and
  several; Delete dismisses selected; clear X.
- Closeable 306 px **Task details inspector** — category + task ID kicker, title,
  status pill, description, full result with copy, every related post (link +
  title), and all metadata (task ID, category, status, post entity, created,
  updated). Replaces the result and related-posts dialog; visibility persists as
  `visibleTaskDetailsPanel` (default open). Footnote clarifies dismissal removes
  the record only and does not cancel running work.
- **Honest states + shared tokens** — loading, connection-failure, empty and
  no-match placeholders with guidance; semantic `Typography` roles and shared
  pill/chip/table/inspector classes in relative `em`; status mapping stays in
  `taskStatusPillSpec`. Table / List / Grid parity is not applicable (Tasks is a
  single table view).
- **Implemented parity** — `TaskTableView` is a `View("Tasks")`; `TaskLibrarySupport`
  owns counts/search/filter/format helpers, `TaskTableCells` owns the five table
  cells, and `TaskDetailsPane` owns the 306 px inspector. `TaskController`
  exposes `tasksLoaded` for placeholders and resets it on session change.
  Columns persist under `TableId.TASKS` with a constrained resize policy that
  keeps `Result` flexible; selection survives refreshes by task ID; keyboard
  Delete/Enter and double-click open/dismiss; selection bar and inspector share
  the thread-library language. The task category select is a compact
  `.vripper-command-select` button menu; the inspector result uses the new
  `.vripper-inspector-result` block and `.vripper-inspector-post` rows.

### Code anchors

| Area                                                                                                                        | File                                                                                                                  |
|-----------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------|
| Tasks workspace, table, selection bar, placeholders                                                                         | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/TaskTableView.kt`                                        |
| Task counts, search/filter predicates, glyphs, formatters, table cells                                                      | `.../components/views/TaskLibrarySupport.kt`, `.../components/cells/TaskTableCells.kt`                                |
| Closeable 306 px task details inspector                                                                                     | `.../components/views/TaskDetailsPane.kt`                                                                             |
| Status mapping (`taskStatusPillSpec`)                                                                                       | `.../components/TaskStatusPills.kt`                                                                                   |
| Persisted task column layouts                                                                                               | `.../utils/TableLayouts.kt`, `.../fx/Tables.kt`, `.../utils/WidgetSettings.kt`                                        |
| Task view model + timestamps + entity fields                                                                                | `.../model/TaskModel.kt`, `vripper-core/src/main/kotlin/me/vripper/entities/TaskEntity.kt`                            |
| Live task flow, sorting, dismiss/clear                                                                                      | `.../controller/TaskController.kt`, `vripper-core/src/main/kotlin/me/vripper/services/TaskService.kt`                 |
| Task categories, statuses, post refs, results                                                                               | `vripper-core/src/main/kotlin/me/vripper/tasks/TaskCategory.kt`, `TaskStatus.kt`, `TaskPostRef.kt`, `TaskResult.kt`   |
| Shared search/filter state                                                                                                  | `.../components/Shared.kt`, `.../components/Filters.kt`                                                               |
| Shared search box, counted chips, status pills, row actions, empty state                                                    | `.../components/SearchField.kt`, `QuickFilterPills.kt`, `StatusPills.kt`, `IconGraphic.kt`, `EmptyState.kt`           |
| Shared styling and type roles (including `.vripper-command-select`, `.vripper-inspector-result`, `.vripper-inspector-post`) | `.../resources/me/vripper/gui/controls.css`, `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css` |
| Inspector visibility persistence                                                                                            | `.../utils/WidgetSettings.kt`, `.../model/WidgetsViewModel.kt`, `.../controller/WidgetsController.kt`                 |
| Sidebar Tasks count and running-task status                                                                                 | `.../components/views/MainView.kt`, `.../components/views/StatusBarView.kt`                                           |

## Settings dialog

Open **[`settings-mockup.html`](settings-mockup.html)** in any browser. Both
frames show the 940 × 620 modal with the same illustrative Appearance state (Cupertino Dark, Blue accent, System
default, 14) in a 1400 × 860 board.

### Current — v7.6 reconstruction

- Modal dialog titled `Settings`, 940 × 620 (min 780 × 480), opened from the
  app menu / `Ctrl+P`.
- Left sidebar (205 px, subtle background) with nine equal flat toggle
  buttons: Appearance, Downloads, Connection, System, Automation, Viper,
  Hosts, Posts, Viewers.
- Content: page title + scroll containing plain bordered fieldsets and a
  two-column `FormGrid` (max-content label column, 8 px rows). Appearance
  shows Theme (theme combo, accent swatch buttons + ColorPicker + reset) and
  Typography (font family combo, font size spinner).
- Footer: right-aligned accent **Save** button only; validation errors open an
  alert. No Cancel, dirty indicator, search or reset-section control.
- Mixed scope and apply timing: Appearance and Posts/Viewers store client-side
  widget settings (Appearance immediate, Posts/Viewers staged); the other six
  sections are server settings saved through `SettingsController`.

### Friction findings

1. **Two scopes mixed into one flat list** — device preferences vs server
   configuration look identical and nothing explains where values live.
2. **No search or grouping** — long sections (Automation, Hosts) are hard to
   rediscover; nine peer items carry no hierarchy.
3. **No Cancel or dirty state** — closing silently discards; Appearance updates
   immediately while other sections stage until Save.
4. **Thin, inconsistent form chrome** — mixed casing, no helper descriptions,
   labels jump in width, large empty canvas on short sections.
5. **Weak reset/preview affordances** — unlabeled accent dots, no font
   preview, no way to reset a section.

### Proposed Settings direction

- **Scope-aware sidebar** — grouped **This device** (Appearance, Viewing) and **Server** (Downloads, Connection, System,
  Automation, Viper, Hosts;
  labelled **Application** in local sessions where there is no remote server)
  with a footer note about persistence.
- **One place per setting** — view controls live on their surfaces (Downloads view options, Post window command bar,
  Viewer toolbar); Settings
  keeps only non-contextual tuning and the Post window geometry reset. The
  Posts section is removed.
- **Search across settings** — shared 280 × 31 search box filters sections and
  rows, jumping to matches.
- **Section header context** — title + one-line description of the section.
- **Consistent cards** — every fieldset becomes a card with heading and
  subtitle; rows use label + helper on the left, control on the right.
- **Unified staged Save** — dirty dots per section, dirty summary in the
  footer, **Reset section**, **Cancel** and **Save changes** (disabled while
  clean); Appearance previews live and reverts on Cancel; Esc cancels, Enter
  saves.
- **Readable feedback** — labeled accent presets with selected ring, live
  font-size specimen, explicit preview note.

### Implementation status (proposal shipped)

The Settings dialog now follows the proposed workspace:

- **Grouped sidebar** (`This device`: Appearance, Viewing / `Server` in remote
  sessions, `Application` in local sessions: Downloads, Connection, System,
  Automation, Viper, Hosts) with a session-aware persistence footnote and
  per-section dirty dots.
- **Header + search** — section title and one-line description plus the shared
  280 × 31 `tableSearchBox` filtering sections by title, description and
  keywords; selecting a match switches section, and an empty query state shows
  “No settings match”.
- **Card rows** — `Forms.Fieldset` renders `.vripper-settings-card` with a
  heading and subtitle; `Field` accepts an optional helper hint (used across
  Appearance and key download fields).
- **Staged save** — Cancel (button, Esc, window close) restores live Appearance
  preview changes; **Save changes** is disabled while clean and reports the
  dirty section count; **Reset section** restores model snapshots (or recaptures
  a fresh section fragment) and re-syncs the controls.
- **Appearance feedback** — accent presets show a selected ring, the custom
  `ColorPicker` and theme-default reset remain, and the font-size row includes a
  live `Heading / Item title / Meta` specimen using semantic `Typography` roles.
- **Surface-owned view controls (no duplicate editors)** — the Posts section
  was removed. Downloads now owns a mode-aware **View options** menu beside the
  Table/List/Grid switch (`PostsView.kt`) with Condensed rows (Table), Preview
  popups on hover (all modes, now wired to the table title/thumbnail previews
  too) and grid Tile size (Grid). Post window layout/tile size/details and
  Viewer filmstrip remain inline on their surfaces. Settings → Viewing keeps
  only the Post window geometry Reset, fade animation, mouse wheel behaviour and
  cache/preload tuning; saving no longer overwrites live layout, tile-size,
  details, filmstrip or geometry values that were not edited in the dialog.
- Existing server settings save/validation, client-side Viewing commit flow,
  Hosts dynamic fields, and Appearance persistence are unchanged.

### Code anchors

| Area                                                       | File                                                                                                                                                               |
|------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Dialog shell, sidebar, footer, save/commit                 | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/SettingsFragment.kt`                                                                              |
| Appearance controls                                        | `.../components/fragments/AppearanceSettingsFragment.kt`                                                                                                           |
| Post window / single-image viewer settings                 | `.../components/fragments/ViewingSettingsFragment.kt`                                                                                                              |
| Downloads view options menu, preview/density/tile controls | `.../components/views/PostsView.kt`, `.../components/views/PostsTableView.kt`, `.../components/cells/PostsTableCells.kt`, `.../components/GridTileSizeSelector.kt` |
| Server sections & host settings                            | `.../components/fragments/*SettingsFragment.kt`                                                                                                                    |
| Form grid / fieldset DSL                                   | `.../fx/Forms.kt`                                                                                                                                                  |
| Theme, accent and font scaling                             | `.../utils/AppThemeManager.kt`, `.../utils/WidgetSettings.kt`                                                                                                      |
| Settings save transport                                    | `.../controller/SettingsController.kt`                                                                                                                             |
| Search box & page styles                                   | `.../components/SearchField.kt`, `.../resources/me/vripper/gui/controls.css`                                                                                       |
| Semantic typography tokens                                 | `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css`                                                                                           |

## Thread post picker

Open **[`thread-post-picker-mockup.html`](thread-post-picker-mockup.html)** in any
browser. Both frames show the same illustrative thread (`FemJoy Malena G —
Natural`, `#44120`, 13 sample posts) in the 1400 × 860 app window: **Current ·
v7.6 modal** reconstruction vs. **Proposed** in-workspace drill-in picker, with
View tabs (`#current` / `#proposed`), Light / Dark toggle, and a Notes drawer
with numbered callouts and a `PostSelection` field map.

Status: **implemented** — the application-modal `ThreadSelectionTableFragment`
has been replaced by the in-workspace picker described below.

### Quick verdict

Should the post picker stay a separate window or move into the main Thread
Library? **Make it part of the main workspace, not a separate OS window.** The
existing modal blocks every tab, drops the thread context and forces a raw
six-column table; an in-tab drill-in keeps the library’s sidebar, status bar and
live queue visible, and lets Thread Library, Subscriptions and notification
“Open” share one picker.

### Current friction in v7.6

1. **Blocking separate window** — `ThreadSelectionTableFragment` opens an
   application-modal stage titled “Thread”, centred over the owner; no in-content
   back/close affordance and every other tab is blocked while picking.
2. **Thread context disappears** — title, forum, prefix, starter, status and
   counts from the library row are not shown; `PostSelection` even carries
   `threadTitle` and `forum`, which the picker drops.
3. **Raw six-column table** — Preview · Post Index · Title · Prefix · URL · Hosts
   default to 820 px; Preview is the same generic image glyph on every row (even
   text-only posts), URL/Hosts truncate, and author/date/image count are absent.
4. **Weak search and no states** — predicate is `it.title.contains(search, true)`
   only; no counts/chips, no no-match message, and a failed/empty `grab` leaves
   the placeholder saying “Loading”.
5. **Selection feedback is one button** — bottom-right Download is the only
   summary; no “N selected”, image total or clear control; Open link lives only
   in the context menu.
6. **Previews are hidden** — no thumbnails or image counts; the 4-image popup
   only triggers by hovering the Preview column icon, and rows with no previews
   still show the icon.
7. **Six core fields are dropped** — `ThreadSelectionModel` keeps 8 of the 14
   `PostSelection` fields; `threadTitle`, `imageCount`, `forum`, `author`,
   `postDate` and `edited` are discarded in `ThreadController.grab`.

### Proposed direction

- **In-workspace drill-in, not a window** — the tab swaps its workspace to the
  picker with a **← Thread Library** back link (Esc returns); sidebar, status bar
  and notifications stay live; notification “Open” navigates to the thread’s tab
  first. One shared picker serves Select posts, double-click/Enter, Subscriptions
  and notifications.
- **Thread context header + search** — forum · prefix · thread ID, status chip,
  title, counts and **Open thread link**; search covers title, author, hosts,
  URL, post ID, index, date and edited; counted chips **All / With images / No
  images**.
- **Prioritised post rows** — Post (real thumbnail from the first preview, title,
  `#index · by author · date`) · Images (count + host breakdown) · actions.
  Optional persisted columns expose Post index, Prefix, URL, Hosts, Author, Post
  date, Edited and Post ID from the column menu.
- **Hover preview stays** — hover/focus on the thumbnail opens the existing
  up-to-4-image popup; text-only posts show **No images** and a dashed
  placeholder instead of a fake image icon.
- **Visible actions + adaptive download bar** — row hover/selection shows
  Download post and Open link; one selected shows title · Download post / Open
  link / clear, multiple show `N selected · X images` · Download selected /
  clear. Context menu keeps Open link and adds Download post; double-click
  queues one post; Enter triggers the primary action. Downloading queues the
  posts, keeps the picker open, clears the selection and confirms in the status
  bar instead of closing.
- **Honest states + full model** — Loading and “Could not load posts” with Retry
  replace the endless “Loading”; search shows a no-match state;
  `ThreadSelectionModel` gains the six missing `PostSelection` fields; legacy
  replaced column IDs are renamed so upgraded layouts start on the new defaults.

### Data model requirement (implemented)

`PostSelection` (core) already provides all 14 fields through
`AppEndpointService.grab`; no wire/schema change was needed.
`ThreadSelectionModel` now carries JavaFX properties for `threadTitle`,
`imageCount`, `forum`, `author`, `postDate` and `edited`, and
`ThreadController.grab` maps all 14 fields.

### Implementation status (proposal shipped)

The post picker now follows the proposed frame:

- **In-workspace drill-in** — `ThreadPostPickerHost` overlays the picker on the
  Thread Library and Subscriptions page roots so the underlying list state is
  kept while the picker is open. A back link labelled for the originating tab (`← Thread Library` / `← Subscriptions`)
  and Esc return to the list.
- **Thread context header** — back link, `forum · prefix · thread id` kicker,
  Open / Locked / Sticky status chip, title, compact counts, and **Open thread
  link** when a link is available; context comes from the selected `ThreadModel`
  and falls back to the loaded payload or notification hints.
- **Command bar** — 280 px shared search box over title, author, hosts, URL, post ID,
  index, post date and edited; counted **All / With images / No images** chips;
  the “Hover a preview for up to 4 images” note.
- **Prioritised table** — Post (42 px thumbnail from the first preview, title,
  `#index · by author · date`), Images (count or **No images** + host
  breakdown), and 76 px row actions (Download post / Open link); 64 px rows.
  Hover/focus on the thumbnail opens the existing up-to-4-image popup; text-only
  posts show a dashed placeholder. The column menu exposes the eight optional
  persisted columns (Post index, Prefix, URL, Hosts, Author, Post date, Edited,
  Post ID) under new `TableId.THREAD_SELECTION` ids.
- **Actions and states** — row hover/selection reveals the two row actions;
  context menu keeps **Open link** and adds **Download post**; double-click
  queues one post; Enter queues the selected posts; the floating selection bar
  adapts between one post (`1 selected · title` · Download post / Open link /
  clear) and multiple (`N selected · X images` · Download selected / clear).
  Downloads keep the picker open, clear the queued selection and publish a
  transient status-bar confirmation (`Queued N posts · X images`). Loading,
  `Could not load posts` with Retry, empty and no-match states are explicit.
- **Entry points** — Thread Library Select posts, double-click, Enter, row
  action and selection bar; Subscriptions double-click, context menu and
  notification **Open** all route through the shared picker (notification Open
  navigates to the thread’s tab first).
- The legacy application-modal `ThreadSelectionTableFragment` was removed;
  `PreviewTableCell` remains for the Downloads views.

### Code anchors

| Area                                                             | File                                                                                                   |
|------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------|
| Picker pane, header, table, column resize policy and host        | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/ThreadPostPicker.kt`                      |
| Picker context, filters, sorting, column ids and message helpers | `.../components/views/ThreadPostPickerSupport.kt`                                                      |
| Post, images, optional-column and row-action cells               | `.../components/cells/PostPickerCells.kt`                                                              |
| Post selection model (all 14 fields)                             | `.../model/ThreadSelectionModel.kt`                                                                    |
| `grab(threadId)` / `download(selectedItems)`                     | `.../controller/ThreadController.kt`                                                                   |
| Core 14-field payload                                            | `vripper-core/src/main/kotlin/me/vripper/model/PostSelection.kt`, `.../services/AppEndpointService.kt` |
| Preview hover popup and shared preview cell                      | `.../utils/Preview.kt`, `.../components/cells/PreviewTableCell.kt`                                     |
| Entry points and notification routing                            | `.../components/views/ThreadTableView.kt`, `SubscriptionTableView.kt`, `NotificationHost.kt`           |
| Transient status-bar confirmation                                | `.../event/GuiEventBus.kt`, `.../components/views/StatusBarView.kt`                                    |
| Persisted column layout (`TableId.THREAD_SELECTION`)             | `.../utils/TableLayouts.kt`, `.../fx/Tables.kt`                                                        |
| Shared typography/theme tokens and picker CSS                    | `.../utils/Typography.kt`, `.../resources/me/vripper/gui/controls.css`                                 |
| Parent Thread Library design                                     | `docs/ux/thread-library-mockup.html`                                                                   |

## Logs

Open **[`logs-mockup.html`](logs-mockup.html)** in any browser. The same
illustrative log entries appear in both views on the 1400 × 860 app board.

### Quick verdict

Logs already stream structured entries with timestamp, level, logger, thread,
IDs, message and stack trace, but the tab is a raw terminal wall under a flat
toolbar. **Good signal · buried in raw terminal chrome.**

### Current — v7.6 reconstruction

- No page shell: an 8 px toolbar (200 px search, `Clear logs`, `Follow`,
  Thread ID / Post ID inputs, far-right uncounted `Level` pills) over an
  edge-to-edge dense monospace `ListView` (`TerminalLogCell`).
- Every line renders timestamp, padded level, logger, `[thread]`, optional
  `[thread=…]` / `[post=…]` and message in one `TextFlow`, with stack traces
  inlined; level meaning is colour-only.
- Details are modal (`LogMessageFragment`), reachable by double-click or the
  context menu only; no selection model, Enter handler or row actions.
- No summary counts, filter counts, loading/empty guidance or details
  inspector; confirmed clear stays a peer button beside search.

### Proposed Logs direction (implemented)

- **Shared page header** — `Logs` with live summary (`events · errors ·
  warnings · info`), confirmed `Clear logs` in the overflow menu and a
  details-inspector toggle.
- **Shared command bar** — 280 × 31 search over message, logger, thread,
  level, throwable and IDs; counted **All / Errors / Warnings / Info / Debug**
  chips; compact Thread ID / Post ID inputs (`.vripper-command-input`);
  active **Follow tail** toggle.
- **Prioritised 70 px table** — Level (`logStatusPillSpec` via shared
  `StatusPill`) · Message (mono preview + logger/thread/IDs/stack subline) ·
  Time (date + time) · row actions. Arrival order is the default (sortable
  columns available); layout persists under `TableId.LOGS`.
- **Visible actions + adaptive selection bar** — Show details / Copy row
  actions; context menu with `Show details`, `Copy log entry`,
  `Copy selected`; floating bar shows Show details + Copy for one entry and
  Copy selected for several; Enter and double-click open details.
- **Closeable 306 px Log details inspector** — sequence kicker, level pill +
  timestamp, full message with copy, stack trace, and metadata (timestamp,
  level, logger, thread, thread ID, post ID, sequence). Replaces the modal
  `LogMessageFragment`; visibility persists as `visibleLogDetailsPanel`.
- **Preserved behaviour** — live local/remote stream, `maxEventLog` cap,
  follow-tail auto-scroll and scroll-up pause, all search/ID/level filters,
  copy, confirmed clear, keyboard scrolling and sidebar Logs count.

### Code anchors

| Area                                                                    | File                                                                                                                               |
|-------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------------------------|
| Logs workspace, table, follow-tail, selection bar, placeholders         | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/LogTableView.kt`                                                      |
| Counts, matching, level sort keys, timestamp/message/plain-text helpers | `.../components/views/LogLibrarySupport.kt`                                                                                        |
| Level, message, time and row-action cells                               | `.../components/cells/LogTableCells.kt`                                                                                            |
| 306 px log details inspector                                            | `.../components/views/LogDetailsPane.kt`                                                                                           |
| Level mapping (`logStatusPillSpec`)                                     | `.../components/LogStatusPills.kt`                                                                                                 |
| Shared search/filter/ID state                                           | `.../components/Shared.kt`, `.../components/Filters.kt`                                                                            |
| Persisted columns and inspector visibility                              | `.../utils/TableLayouts.kt`, `.../utils/WidgetSettings.kt`, `.../model/WidgetsViewModel.kt`, `.../controller/WidgetsController.kt` |
| Shared styling and tokens (including `.vripper-command-input`)          | `.../resources/me/vripper/gui/controls.css`, `.../utils/Typography.kt`                                                             |
| Log record and live flow                                                | `.../model/LogModel.kt`, `.../controller/LogController.kt`                                                                         |

## About dialog

Open **[`about-mockup.html`](about-mockup.html)** in any browser. Both frames
show the modal About dialog opened from the app menu, with the same illustrative
build data (VRipper 7.7.0, dev-claw and the VRipper working group, GitHub,
Buy Me a Coffee, ETH/BTC addresses and the GPL v3 text).

### Current — v7.6 reconstruction

- Content-sized modal `About` window with a two-tab `TabPane` (**About** and **License**).
- About tab: 64 px logo beside a VBox with a single `VRipper <version>` heading,
  one authors line, an unlabeled GitHub raster-image hyperlink, and a
  `Donation` fieldset (`minWidth = 400`) containing an unlabeled Buy Me a Coffee
  image link plus read-only `ETH:` and `BTC:` text fields.
- License tab: the full GNU GPL v3 text in a non-editable `TextArea`.

### Friction findings

1. **Two tabs for unbalanced content** — the About tab is a few lines while
   License is a 500-line textarea; tab chrome hides the license behind an extra
   click.
2. **Unlabeled raster links** — GitHub and Buy Me a Coffee are bare images (GitHub swaps theme-specific PNGs) without
   labels, tooltips or external-link
   cues.
3. **Identity mixed into a body line** — brand and version share one heading;
   `IS_NIGHTLY` is never surfaced and the license is not shown outside its tab.
4. **Addresses look editable, copy is manual** — 42-character crypto values sit
   in text fields with no label hierarchy, no copy action or feedback, and a
   fixed 400 px fieldset minimum.
5. **License is a wall of text** — no heading or summary, and the window size
   follows content.
6. **Unpredictable window & no in-dialog close** — only OS chrome/Esc close
   the modal; no footer anchors the primary action.

### Proposed About direction

- **Single surface** — 820 × 640 modal (min 680 × 520, resizable), no tabs.
- **Hero header** — 56 px logo, `VRipper` page title, version pill, authors
  tagline, labeled **GitHub** and **Buy me a coffee** buttons with Feather icons
  and tooltips.
- **About this build card** — Version (+ **Stable / Nightly** pill from
  `IS_NIGHTLY`), License and Authors rows using shared card chrome and a
  `FormGrid`.
- **Support card** — Buy Me a Coffee button plus ETH/BTC rows: overline coin
  label, read-only monospace address field (selectable) and per-row **Copy**
  button that confirms **Copied** for 1.5 s.
- **License card** — GPL v3 heading + plain-language summary with a **Show full
  license** toggle that expands the full scrollable text in place.
- **Footer** — Esc/Enter close hint and a primary **Close** button; content
  scrolls so small windows and larger font sizes stay usable.

### Implementation status (proposal shipped)

- `AboutFragment.kt` now builds the single-surface dialog with hero, build /
  support / license cards and footer, window sizing in `onBeforeShow`, and copy
  confirmation via `PauseTransition`; `MenuBarView` no longer overrides the
  stage minimum size.
- Repo/support links use labeled buttons with `iconGraphic(FontIcon.of(...))`
  and tooltips; crypto addresses use read-only monospace text fields with copy
  buttons; the license text remains embedded intact.
- New `.vripper-about-*` classes in `controls.css` cover hero/footer, address
  field, copied state, license textarea and content padding; cards reuse
  `.vripper-settings-card`, pills reuse `StatusPill`, typography uses semantic
  tokens only.

### Code anchors

| Area                                             | File                                                                               |
|--------------------------------------------------|------------------------------------------------------------------------------------|
| Dialog shell, hero, cards, copy/license behavior | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/AboutFragment.kt` |
| App menu entry                                   | `.../components/views/MenuBarView.kt`                                              |
| Version / nightly flag                           | `.../utilities/ApplicationProperties.kt`                                           |
| Status pills                                     | `.../components/StatusPills.kt`                                                    |
| Icon alignment helper                            | `.../components/IconGraphic.kt`                                                    |
| Typography tokens / CSS                          | `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css`           |
| About-specific styles                            | `.../resources/me/vripper/gui/controls.css`                                        |
| Browser launch                                   | `.../utils/CommonUtils.kt`                                                         |

## Check for updates dialog

Open **[`check-for-updates-mockup.html`](check-for-updates-mockup.html)** in any
browser. Both frames show the modal updates dialog opened from **Help → Check
for updates** with the same illustrative build data (installed v7.6.0, latest
v7.7.0, stable channel). The proposed frame includes a mockup-only state preview (Available / Up to date / Nightly / No
release / Error).

### Current — v7.6 reconstruction

- Standard content-sized JavaFX `Alert(INFORMATION)` titled `VRipper updates`
  with an empty header and raw `\n` content lines; **Yes / No** buttons for the
  update-available case and **OK** for the other outcomes.
- Four sibling `information(...)` alerts, chosen after a synchronous
  `ApplicationProperties.latestVersion(RELEASE_URL)` call on the UI thread:
    1. Available: “A newer version of VRipper is available \n Latest version is
       v7.7.0 \n Do you want to go to the release page?” → Yes opens
       `releases/tag/<version>` via `openLink()`.
    2. Up to date: “You are running the latest version of VRipper.”
    3. Nightly: “Update checks are disabled for nightly builds. Check the releases
       page for the latest stable version.”
    4. No release: “No stable release of VRipper is available.”

### Friction findings

1. **Blocking network call on the UI thread** — `HttpClient.send` runs inside
   the menu action with no timeout and no progress state; the window freezes
   while GitHub is contacted.
2. **Unhandled network errors** — non-2xx responses throw `DownloadException`;
   offline/timeout failures have no friendly state or retry.
3. **Four look-alike text alerts** — same title, same information chrome, only
   the raw text changes; no version identity or hierarchy.
4. **Ambiguous actions** — **Yes / No** stand in for “open release page”, and
   nightly/no-release messages reference the releases page without a link
   button.
5. **No context or comparison** — installed version and channel are not shown;
   the result never indicates what was compared.

### Proposed Check for updates direction

- **One dedicated dialog** — `Fragment`-based `VRipper updates` window (560 × 430, min 480 × 380) using shared
  hero/card/footer chrome, app logo and
  a state `StatusPill` (Update available / Up to date / Nightly build / No
  stable release / Check failed).
- **Version comparison card** — Installed `v7.6.0` + **Stable** pill → Latest
  `v7.7.0` + **Newer / Current / —** pill, with a “Checked just now” timestamp.
- **State card** — icon + heading + plain-language message per outcome,
  including a network/timeout **error** state; the check runs off the FX thread
  with a bounded request timeout while the dialog shows a checking state.
- **Explicit footer actions** — state-specific primary action (**Open release
  page** / **Open releases page** / **Check again** / **Retry**), secondary **Check again** and **Close**; Esc closes,
  Enter triggers the primary action;
  release links still open via `openLink()`.

### Implementation status (proposal shipped)

- `UpdateCheckFragment.kt` implements the single-surface dialog (560 × 430,
  min 480 × 380) with hero + state pill, Installed → Latest version card,
  state card and state-specific footer actions; `MenuBarView` now opens it
  from **Check for updates** instead of firing `information(...)` alerts.
- The GitHub lookup runs on `Dispatchers.IO` with `CancellationException`
  rethrow, cancelled when the dialog closes; `ApplicationProperties.latestVersion`
  now applies a 5 s connect timeout and a 10 s request timeout. Failures map to
  the **Check failed** state with **Retry**, nightly builds short-circuit to the **Nightly build** state, and
  release/release-list links open with `openLink()`.
- CSS adds `.vripper-update-hero` / `.vripper-update-footer` (shared selectors
  with the About dialog) and `.vripper-update-state-icon*` tone tiles; status
  pills, cards, typography tokens and `iconGraphic(...)` are reused.

### Code anchors

| Area                                                          | File                                                                         |
|---------------------------------------------------------------|------------------------------------------------------------------------------|
| Menu entry                                                    | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/MenuBarView.kt` |
| Update check dialog, states, async check                      | `.../components/fragments/UpdateCheckFragment.kt`                            |
| Version, channel, release URL, lookup/compare + HTTP timeouts | `vripper-core/src/main/kotlin/me/vripper/utilities/ApplicationProperties.kt` |
| Reference single-surface dialog chrome                        | `.../components/fragments/AboutFragment.kt`                                  |
| Status pills                                                  | `.../components/StatusPills.kt`                                              |
| Icon alignment helper                                         | `.../components/IconGraphic.kt`                                              |
| Typography tokens / CSS                                       | `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css`     |
| Shared / dialog styles                                        | `.../resources/me/vripper/gui/controls.css`                                  |
| Browser launch                                                | `.../utils/CommonUtils.kt`                                                   |

## Diagnostics window

Open **[`diagnostics-mockup.html`](diagnostics-mockup.html)** in any browser.
Both views show the same local-session window at the default **900 × 680**,
opened modal from the app menu.

### Quick verdict

The reconstruction is comprehensive but reads as a flat, auto-refreshing
key/value dump: two headings, four equal-weight buttons, buried health state,
file paths/sizes/missing markers concatenated in proportional text, and no
search or per-field copy. The proposal keeps every field, the 2 s refresh, Copy
report, Open data folder, Run GC and the 900 × 680 default, but adds a single
header with **Healthy / Degraded** + session pills, a four-tile summary strip (Health / Queue / Heap / Caches), a shared
search + counted filter chips bar,
section cards with Present/Missing pill cues and monospace paths, hover
row-copy actions, and a pausable auto-refresh footer. Remote mode keeps **Server** vs **This client** as separate scoped
cards.

Status: **implemented** in `DiagnosticsFragment.kt` and `controls.css`.

The shipped window uses shared `vripper-page-head`/`vripper-command-bar` chrome,
`tableSearchBox(240 px)` + `countedFilterPills`, `StatusPill` for Healthy /
Degraded / Present / Missing / scope pills, `rowActionButton` copy actions and
`.vripper-diag-*` CSS for the summary tiles, meters, cards, hover rows, auto-
refresh toggle and footer. Same fields, 2 s refresh cadence, Copy report (with
button confirmation), Open data folder, Run GC and 900 × 680 default / 680 × 480
minimum. Filtering matches field names and copied values; Remote mode rebuilds
the filter chips and scoped cards for **Server** / **This client** / **Client
caches**.

### Code anchors

| Area                                                             | File                                                                                                       |
|------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------|
| Window shell, sections/fields, 2 s refresh, copy, Run GC, sizing | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/DiagnosticsFragment.kt`                   |
| App menu entry                                                   | `.../components/views/MenuBarView.kt`                                                                      |
| Shared search / chips                                            | `.../components/SearchField.kt`, `.../components/QuickFilterPills.kt`                                      |
| Status pills / row actions                                       | `.../components/StatusPills.kt`, `.../components/IconGraphic.kt`                                           |
| Typography / shared CSS                                          | `.../utils/Typography.kt`, `typography.css`, `.../resources/me/vripper/gui/controls.css`                   |
| Data sources                                                     | `.../controller/PostController.kt`, `.../controller/StatusBarController.kt`, `.../utils/WidgetSettings.kt` |

## Add links dialog

Open **[`add-links-mockup.html`](add-links-mockup.html)** in any browser. Both
frames show the modal **Add thread links** / **Add links** dialog opened from
the Downloads header, **File → Add links** (Ctrl+L) or the post table context
menu, with the same six illustrative pasted lines (three post links, one thread
link, one duplicate and one unknown host). The proposed frame preview is live in
the mockup: edit or clear the textarea to see counts, rows and the Scan button
update.

### Current — v7.6 reconstruction

- `AddLinksFragment` is an `APPLICATION_MODAL` decorated `Fragment` titled
  `Add thread links`, opened with a 100 × 100 stage minimum and left
  content-sized/resizable.
- The whole body is a 5 px padded, 5 px spaced `VBox` aligned right: one
  unlabeled default-sized `TextArea` bound to `textAreaProperty`, then an accent
  `Scan` default button disabled only while the string property `isEmpty`.
- `Scan` launches `PostController.scan(text)` (`ScanOrigin.PASTED`) on IO and
  immediately closes the dialog; the async `ScanLinksTask` result and any
  invalid-line warnings only appear later in Tasks/Logs.
- Every entry point calls `input.clear()` before `openModal()`, so the dialog
  always starts empty. There is no paste/clear action, line count, preview,
  inline error or retained text on failure.

### Friction findings

1. **No contract** — window title says “Add thread links” while every entry
   point says “Add links”; nothing explains that `/threads/{id}` loads a whole
   thread (subject to `autoQueueThreshold`) while `?p=` queues one post.
2. **Silent invalid lines** — only configured proxy hosts + `/threads/{id}` are
   accepted; unknown hosts or malformed lines are dropped into a task summary
   after the dialog closes.
3. **No paste/clear/count** — no clipboard or clear affordance and no duplicate
   feedback; duplicates are simply scanned again.
4. **Closes before failures surface** — `close()` runs unconditionally after
   `scan`; a rejected call leaves no error, retry path or preserved input.
5. **Unstyled default modal** — bare TextArea + right-aligned button instead of
   the shared About / Check for updates hero-card-footer dialog chrome.

### Proposed Add links direction (shipped)

- **Named dialog + contract hero** — title/hero become **Add links** with one
  line explaining thread vs `?p=` post links.
- **Editor card** — monospace URL editor (auto-focused on open) with **Paste**
  and **Clear** actions, line count and the configured-host rule hint;
  Ctrl+Enter scans, Enter still inserts newlines.
- **Live review card** — each non-blank line gets a semantic `StatusPill` row:
  **Post** / **Thread** (ready), **Duplicate** (same post/thread already listed)
  or **Ignored** with the reason (unknown host / missing thread id); summary
  pills show ready / duplicate / ignored counts.
- **Only ready, de-duplicated links are submitted** to the existing Scan task;
  ignored and duplicate lines stay visible in the editor for correction.
- **Explicit footer** — primary label reflects the payload (`Scan 4 links`),
  disabled when nothing valid is ready; Cancel/Esc discard; on RPC failure the
  dialog stays open with an inline error and preserved text.
- **Sizing** — 680 × 700 default, 560 × 560 minimum; the review list scrolls
  and the editor keeps its fixed height.

### Implementation status (proposal shipped)

- `AddLinksFragment` is now titled **Add links**, defaults to 680 × 700 with a
  560 × 560 minimum, and uses the shared hero / card / footer dialog chrome.
- The editor is a fixed-height monospace `TextArea` (auto-focused, Enter inserts
  newlines) with **Paste** (`Clipboard.getSystemClipboard()`), **Clear**, line
  count and the host rule hint; Ctrl+Enter scans.
- `ViperLinkParser` in `vripper-core` is shared by the dialog preview and
  `ScanLinksTask`, so both agree on configured proxies, `/threads/{id}` parsing,
  deduplication and invalid reasons. The parser test covers post/thread/duplicate/
  invalid classification and lenient oversized ids.
- The review card renders per-line `StatusPill` rows (Post / Thread / Duplicate /
  Ignored) with line numbers and invalid reasons plus ready / duplicate / ignored
  summary pills; only ready, de-duplicated links are sent to `PostController.scan`.
- The Scan button label reflects the payload (`Scan 4 links`) and is disabled
  when nothing valid is ready; `PostController.scan` returns `Result<Unit>` so an
  RPC failure keeps the dialog open with an inline error banner and preserved
  input. Entry points keep clearing the editor before `openModal()` and no longer
  override the stage minimum.

### Code anchors

| Area                              | File                                                                                                      |
|-----------------------------------|-----------------------------------------------------------------------------------------------------------|
| Add links dialog                  | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/AddLinksFragment.kt`                     |
| Entry points / Ctrl+L / clear     | `.../components/views/PostsView.kt`, `MenuBarView.kt`, `PostsTableView.kt`                                |
| Scan RPC                          | `.../controller/PostController.kt` (`scan`, `ScanOrigin.PASTED` returns `Result<Unit>`)                   |
| Shared link parser / preview rule | `vripper-core/src/main/kotlin/me/vripper/utilities/ViperLinkParser.kt` (test in `ViperLinkParserTest.kt`) |
| Scan task / thread vs post        | `vripper-core/src/main/kotlin/me/vripper/tasks/ScanLinksTask.kt`                                          |
| Configured hosts                  | `vripper-core/src/main/kotlin/me/vripper/services/SettingsService.kt` (`getProxies`), `/proxies.json`     |
| Thread link behaviour             | `vripper-core/src/main/kotlin/me/vripper/tasks/ThreadLookupTask.kt`                                       |
| Dialog chrome reference           | `.../components/fragments/AboutFragment.kt`, `UpdateCheckFragment.kt`                                     |
| Status pills / icons / typography | `.../components/StatusPills.kt`, `IconGraphic.kt`, `.../utils/Typography.kt`                              |
| CSS                               | `.../resources/me/vripper/gui/controls.css`                                                               |

## Change session dialog

Open **[`session-mockup.html`](session-mockup.html)** in any browser. Both
frames show the modal session dialog reached from **File → Change session**
(Shift+S) and from the loading / retry screen, with the same illustrative
local/remote start state. The proposed frame is interactive in the mockup:
select Local / Remote, edit Host or Port, and see the target panel, validation
banner and primary action update.

### Current — v7.6 reconstruction

- `SessionFragment` is an `APPLICATION_MODAL` decorated `Fragment` titled
  `Change Session`, content-sized, with both entry points overriding the stage
  minimum to `100 × 100`.
- The body is a 5 px padded, 5 px spaced `VBox`: a default `Form` fieldset
  named **Source** with two radios (“Start Local Session”, “Connect to Remote
  Session”), then always-visible **Host**, **Port** and **Passcode** fields
  disabled while Local is selected.
- Host, port and passcode bind directly to `remoteSessionModel` with
  persistence listeners, so every keystroke persists immediately even when the
  dialog is closed or Local stays selected. Port is an editable Spinner over
  `0..65535`.
- A right-aligned accent **Ok** default button is enabled once a radio is
  selected (one is always selected) and switches the session; there is no
  Cancel button, validation, inline error or draft discard.

### Friction findings

1. **Bare, unlabeled chrome** — the 5 px padded VBox, default Form fieldset
   and Ok button ignore the shared About / Check for updates / Add links /
   Keyboard shortcuts hero-card-footer dialog language.
2. **Product jargon, no context** — the radio labels never say which session
   is active now, what local means (downloads stay on this computer) or that
   switching stops the current session and reloads the workspace.
3. **Disabled fields are always visible** — Host / Port / Passcode add noise
   under Local without explaining when they become relevant.
4. **Edits persist before confirmation** — remote fields are live-bound to
   persisted settings; half-typed hosts or ports are saved even when the user
   closes the dialog or keeps Local selected.
5. **No validation or escape path** — blank hosts and invalid/out-of-range
   ports (the Spinner allows 0) are accepted; there is no Cancel, inline error,
   staged draft or refreshed current-session context on reopen.

### Proposed Change session direction (shipped)

- **Shared single-surface dialog** — 640 × 620 default, 540 × 540 minimum,
  resizable; hero with a `LINK_2` icon tile, **Change session** title, one-line
  consequence copy and a **Current · Local / Remote** `StatusPill` refreshed
  whenever the dialog opens.
- **Source cards** — two equal cards with icons and plain descriptions instead
  of raw radios: **Local session** runs VRipper and downloads on this computer; **Remote server** connects to a VRipper
  server with host, port and passcode.
- **Target panels** — selecting Local explains what stays on this computer;
  selecting Remote shows only **Host** / **Port** (side by side, 124 px port
  column) and **Passcode** fields with labels, prompt text and a passcode hint.
  The draft is reset from saved settings on each open and staged until confirm,
  so Cancel/Esc never persists partial connection edits.
- **Inline validation** — blank host and ports outside `1..65535` show a danger
  banner and disable the primary action; saved edits are trimmed before
  saving. A persisted port outside range opens as the default `30000`.
- **Contextual footer** — `Esc cancels · Enter confirms` hint, **Cancel** to
  close without changes, and an accent default action reflecting the choice (**Start local session** with a play icon,
  or **Connect to server** with a
  log-in icon). Switching, endpoint reset, LoadingView replacement, settings
  persistence and the `ApplicationInitialized` event flow are unchanged.

### Implementation status (proposal shipped)

- `SessionFragment` now builds the shared hero / scrolling card body / footer
  dialog with `StatusPill`, source cards, staged remote properties,
  contextual primary action and `Cancel`; `onBeforeShow` refreshes the draft
  and current-session pill because fragments are scoped instances.
- `sessionConnectionProblem` centralizes the blank-host / `1..65535` port
  validation used by the inline banner and the confirm guard.
- Both entry points (`MenuBarView` and `LoadingView`) open `SessionFragment`
  directly, so the dialog's own `540 × 540` stage minimum applies.
- The switching flow (`AppEndpointManager.set(ChangingSession)`, publish
  `ChangingSession`, replace `AppView` with `LoadingView`, set
  `localSession`, persist remote values only on confirm, publish
  `ApplicationInitialized(emptyList())`, close) is preserved.

### Code anchors

| Area                              | File                                                                                                                                     |
|-----------------------------------|------------------------------------------------------------------------------------------------------------------------------------------|
| Change session dialog             | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/SessionFragment.kt`                                                     |
| Entry points / Shift+S            | `.../components/views/MenuBarView.kt`, `.../components/views/LoadingView.kt`                                                             |
| Validation tests                  | `vripper-gui/src/test/kotlin/me/vripper/gui/components/fragments/SessionFragmentValidationTest.kt`                                       |
| Session switching / startup       | `.../components/views/LoadingView.kt`                                                                                                    |
| Persisted settings                | `.../utils/WidgetSettings.kt`, `.../model/WidgetsViewModel.kt`, `.../model/RemoteSessionModel.kt`, `.../controller/WidgetsController.kt` |
| Dialog chrome reference           | `.../components/fragments/AboutFragment.kt`, `UpdateCheckFragment.kt`, `AddLinksFragment.kt`                                             |
| Status pills / icons / typography | `.../components/StatusPills.kt`, `IconGraphic.kt`, `.../utils/Typography.kt`                                                             |
| CSS                               | `.../resources/me/vripper/gui/controls.css`                                                                                              |

## Loading view

Open **[`loading-mockup.html`](loading-mockup.html)** in any browser. Both
frames show the full-window startup surface for the same remote session (`192.168.1.40:7654`); the preview bar above the
frame switches Connecting,
Connection failed and Version / protocol mismatch in both Current and Proposed
so the states can be compared side by side. Current is the v7.6 reconstruction; the
proposed frame is the implemented Loading view (shipped).

### Current — v7.6 reconstruction

- `LoadingView` is a bare `BorderPane` with `Insets(5, 5, 5, 5)` padding and a
  `DropShadow` effect, hosted in the main window with the title `VRipper` and
  the persisted window size (default 1366 × 768, minimum 100 × 100).
- The top `MenuBar` has a `File` menu with **Change session** (Shift+S,
  `Feather.LINK_2`), a separator, and **Exit** (Ctrl+X, `Feather.X_SQUARE`);
  the whole menu bar is `visibleWhen { message.isNotEmpty }`, so it is hidden
  while loading.
- The center is a `StackPane` with an indeterminate `ProgressIndicator` while
  `message` is empty and a single `Text(message)` node once an error is set.
- Startup runs off the FX thread from `ApplicationInitialized`: connect the
  database, initialize the clipboard, stop the previous session, disconnect
  gRPC, then start the local server or connect the remote host/port/passcode
  and run `versionCheck()` (`MIN_SUPPORTED_VERSION = 6.6.0`). Failures set one
  raw message string (`Unable to stop the previous session…`, `Unable to start
  the local session…`, `Unable to connect to host:port…`, `Version Mismatch,
  client must be >= 6.6.0`) and stop; success replaces the view with `AppView`,
  publishes the session event and notifies `Watcher` with any launch argument.
- The loader scene never calls `AppThemeManager.attach`, so typography tokens,
  `controls.css` and the user's font-size/accent settings are not applied on it.

### Friction findings

1. **No identity or status while loading** — an indeterminate spinner alone in
   a mostly empty 1366 × 768 window; no logo, app name/version, session target
   or startup step, so a slow remote connect looks hung.
2. **No way out of a slow connect** — Shift+S Change session and Ctrl+X Exit
   live in the menu bar that is hidden until an error message arrives; they are
   unreachable precisely when needed.
3. **Failure is one raw line** — `Text(message)` has no icon, tone, headline,
   context or action; there is no Retry, so transient failures force an app
   restart.
4. **Missing context and misleading copy** — the failure does not say whether
   the target is local or remote or show the client version; the version error
   says “client must be >= 6.6.0” even though `versionCheck()` compares the
   server version against 6.6.0.
5. **Loader bypasses the theme system** — no `AppThemeManager.attach` means no
   `Typography` tokens, `controls.css`, or font/accent scaling; root padding is
   a raw 5 px and a pointless `DropShadow` is set on the border pane.
6. **Unbounded failure text** — a single centered `Text` node does not wrap,
   while the window can shrink to 100 × 100 and the font scale can grow.

### Proposed Loading view direction (shipped)

- **Always-on top bar** — brand mark, version pill (`ApplicationProperties.VERSION`)
  and visible **Change session** (Shift+S) / **Exit** (Ctrl+X) actions replace
  the hidden File menu so the user can switch session or quit during loading or
  failure.
- **Branded lockup on shared chrome** — logo, **VRipper** title and version
  pill centered on `.vripper-page`, with the scene attached through
  `AppThemeManager.attach` (remove the root `DropShadow` and 5 px padding).
- **Stateful status card** — shared `StatusPill` + plain-language headline +
  supporting line for Connecting / Connection failed / Protocol mismatch plus
  the local Starting / Startup failed equivalents, replacing the bare spinner
  and raw text.
- **Three-step progress** — step checklist mirroring the real sequence (stop
  previous session → connect or start → check server version / open workspace)
  with done/active/failed markers and a reserved 3 px indeterminate strip that
  fades in after 300 ms.
- **Honest error detail** — preserve the `GuiErrorReporter` message verbatim in
  a monospace detail box, show session type, host:port and client version, and
  explain the incompatible protocol revisions for protocol mismatch, including
  both app versions.
- **Recovery actions** — **Retry** (primary) re-runs the startup sequence in
  place without restarting VRipper; **Change session** opens the existing
  `SessionFragment`; **Exit** closes through `VripperGuiApplication.APP_INSTANCE.stop()`.
- **Preserved behavior** — local/remote selection from `WidgetSettings`,
  previous-session stop, gRPC disconnect, version guard, DB/clipboard init,
  `SessionFragment` reload flow, `ApplicationInitialized` publish and `Watcher`
  argument notification, shared typography/icons/buttons/pills, focus and
  keyboard access.

### Implementation status (proposal shipped)

- `LoadingView` is rebuilt as a `.vripper-page` surface with an always-visible
  top bar (22 px logo, **VRipper**, neutral version pill, **Change session**
  and **Exit** buttons with `vripper-kbd` shortcut chips), a centered 68 px
  logo lockup, and a `540 px`-wide `.vripper-settings-card` status card using
  shared `StatusPill` / `StatusPillSpec` pills.
- The card renders a step checklist and a reserved `3 px` indeterminate strip
  that fades in after `300 ms`; failure states hide the strip and show a
  danger/warning detail box, session/client context and the **Exit** / **Change session** / **Retry** action row.
- States cover the initial starting state, stopping the previous session,
  local start + opening workspace, remote connect + version check, stop
  failure, local start failure, remote connection failure, remote
  authentication failure, version-check failure and protocol mismatch. Remote
  connect waits for the gRPC channel and an authenticated probe before moving
  to step 3, so unreachable servers and wrong passcodes fail on step 2
  (`Connection failed` / `Authentication failed`). Protocol mismatch copy
  requires the server's `protocolVersion` to match `ProtocolVersion.CURRENT`
  and shows both app versions and protocol revisions;
  `LoadingViewUtils.versionCheck` performs the comparison, and version-check
  exceptions are classified under step 3 rather than mislabeled as connect
  failures.
- **Retry** re-runs the startup sequence in place without restarting VRipper,
  cancels/guards overlapping runs, remembers the initial
  `ApplicationInitialized.args` for `Watcher.notify`, and focuses the primary
  action when the window is focused. Raw `GuiErrorReporter` detail is preserved
  verbatim and wraps inside the detail box.
- Startup behavior is preserved: `DatabaseManager.connect()` and clipboard
  init, `AppEndpointManager.set(ChangingSession)`, previous-session stop,
  gRPC disconnect, local start or remote connect + `versionCheck()`, `AppView`
  replacement, session event publish and `Watcher.notify(args[0])`.
  `Shift+S` / `Ctrl+X` are handled by a root key-event filter so they work
  without the hidden menu bar; **Change session** still opens the existing
  `SessionFragment`.
- `onDock()` calls `AppThemeManager.attach(scene, widgetsController.currentSettings)`
  once Koin and the scene are available, so typography, `controls.css`, theme,
  accent and font scaling apply to the loader. The old root padding and
  `DropShadow` are removed.
- Loading CSS lives in the `Loading view` section of `controls.css` using
  existing Atlantafx/theme variables and shared classes.

### Code anchors

| Area                           | File                                                                                                                             |
|--------------------------------|----------------------------------------------------------------------------------------------------------------------------------|
| Loading view                   | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/LoadingView.kt`                                                     |
| Stage / startup hosting        | `.../VripperGuiApplication.kt` (`AppThemeManager.prepare`, window size/title, initial view)                                      |
| Theme attach pattern           | `.../components/views/AppView.kt` (`AppThemeManager.attach(scene, settings)`)                                                    |
| Change session dialog / reload | `.../components/fragments/SessionFragment.kt`                                                                                    |
| Protocol check / compatibility | `.../components/views/LoadingView.kt` (`LoadingViewUtils.versionCheck()`)                                                        |
| Status pills / icons           | `.../components/StatusPills.kt`, `.../components/IconGraphic.kt`                                                                 |
| Typography / theme scaling     | `.../utils/Typography.kt`, `.../resources/me/vripper/gui/typography.css`, `.../utils/AppThemeManager.kt`                         |
| Shared CSS                     | `.../resources/me/vripper/gui/controls.css` (`.vripper-page`, `.vripper-settings-card`, `.vripper-status-pill*`, `.vripper-kbd`) |
| Session settings / defaults    | `.../utils/WidgetSettings.kt`, `.../model/WidgetsViewModel.kt`, `.../model/RemoteSessionModel.kt`                                |
| App logo asset                 | `vripper-gui/src/main/resources/icons/64x64.png`                                                                                 |

## Certificates &amp; trust (TLS) — implemented

Mockup: [`docs/ux/tls-certificates-mockup.html`](tls-certificates-mockup.html)
(current Change session reconstruction vs. proposed Certificate manager,
Change session transport selector, and Loading certificate-failure state).
Status: **implemented in 7.7.1** (CA-based TLS, no leaf pinning). The
historical “Current · v7.7” reconstruction shows the pre-TLS plaintext
transport. Proposed mockup frames are kept as the implemented visual/behavioral
reference.

### Quick verdict

Remote gRPC transport is plaintext today (`.usePlaintext()`): the AES-GCM
message encryption protects payloads, and the per-RPC HMAC proof guards the
passcode, but gRPC method paths, metadata, statuses, timing and message sizes
stay visible on the network. There is also no certificate path on either side
and no way to manage trust. The proposal adds CA-based TLS that works with
renewed certificates (no leaf pinning), a local trust manager, and typed error
states in the Loading view. TLS can terminate at a reverse proxy such as
Traefik (recommended; the VRipper server needs no TLS setup) or directly on
the server from PEM files with hot reload. Generated/managed server
certificates are deferred to a later step.

### Friction findings

1. **Transport is plaintext** — `GrpcServer` binds plaintext and
   `GrpcEndpointService` builds the channel with `usePlaintext()`. The new
   `vripper-auth` metadata and message framing are readable on the wire even
   though payloads are AES-GCM encrypted.
2. **No certificate setup or trust UI** — no server properties, no client
   trust store handling beyond the JVM default, no place to inspect the
   presented certificate, import a CA, or remove trust.
3. **No TLS failure taxonomy** — Loading step 2 only distinguishes unreachable
   vs. bad passcode; expired, untrusted, hostname-mismatch and non-TLS servers
   would all surface as a generic connect failure.
4. **Pinning would break renewal** — pinning a self-signed leaf fails on every
   renewal/expiry, requires manual re-trust, and has no clean unpin/replace
   path.
5. **Server setup is manual in v1** — there is no TLS configuration at all
   today; the first version loads operator-provided PEM certificate/key files
   and reloads them on change when TLS terminates directly at VRipper. A
   reverse proxy (Traefik, nginx) can terminate TLS instead with no server
   changes; generated/managed certificates are deferred.

### Proposed direction

- **Certificates & trust dialog** (`880 × 780`, min `720 × 600`, resizable,
  shared hero/cards/footer chrome) opened from **File → Certificates &
  trust…**, from **Change session**, and from TLS failure states.
  - *Current remote connection* card: host/port, TLS version, subject, issuer,
    SANs, validity with days left, trust source, SHA-256 fingerprint, and the
    connection's verified state (`StatusPillSpec`).
  - *Trusted authorities* card: imported CA certificates (name, import date,
    expiry, host using it) with **Remove** per row, an always-on system trust
    store note, and **Import CA certificate…** (PEM/CRT file picker under
    `${VRIPPER_DIR}/trust/ca/`).
  - *TLS endpoint* card covering both topologies: **Behind proxy** (TLS
    terminates at Traefik/nginx, server listener stays plaintext, proxy handles
    renewals) and **Direct · PEM files** (leaf validity, issuing CA, chain
    trust, replaced files reloaded automatically). No in-app renew/export
    actions yet.
- **Change session · Transport security** — **Encrypted (TLS)** / **Plain**
  selector in `SessionFragment`, persisted per connection in
  `WidgetSettings.RemoteSession`; TLS shows the current trust pill and a
  **Manage certificates…** link; Plain shows an inline warning that traffic is
  not encrypted in transit.
- **Loading · certificate failure** — step 2 gets a typed TLS failure state
  (expired, not yet valid, untrusted issuer, hostname mismatch, not a TLS
  server) with the concrete error detail and **View certificate** alongside
  Exit / Change session / Retry.

### Technical design (proposal)

- **Direct server TLS (optional)** — `application.properties`:
  `grpc.tls.enabled`, `grpc.tls.certificate` (PEM, chain allowed),
  `grpc.tls.private-key` (PEM). Files only for now; the server validates the
  pair at startup and fails clearly when TLS is enabled but the files are
  missing or invalid. A file watcher rebuilds the `SslContext` on replacement
  without a restart. Accepts CA-signed certificates (Let’s Encrypt, corporate
  CA) or a self-signed certificate.
- **Reverse proxy (first-class, recommended)** — Traefik/nginx terminates TLS
  on its own entry point (e.g. `:443`) and forwards HTTP/2 (h2c) to the VRipper
  gRPC port on the internal network. The VRipper server stays plaintext and
  needs **no TLS configuration**; keep its gRPC port unpublished externally.
  Clients connect to the proxy (`vripper.example.com:443`) with **Encrypted
  (TLS)**; trust, hostname verification, typed failures and automatic
  certificate rotation at the proxy all work unchanged. The server reports its
  own listener as plaintext, so a TLS client connection to a plaintext server
  listener marks termination as upstream (the **Behind proxy** state in the TLS
  endpoint card). VRipper does not fingerprint or identify the proxy brand;
  “Behind proxy” only means the client used TLS while the server itself
  reported a plaintext listener. A Traefik HTTP router needs an h2c backend
  transport:

  ```yaml
  http:
    routers:
      vripper:
        rule: Host(`vripper.example.com`)
        entryPoints: [websecure]
        service: vripper
        tls:
          certResolver: letsencrypt
    services:
      vripper:
        loadBalancer:
          serversTransport: vripper-h2c
          servers:
            - url: "http://vripper:30000"
    serversTransports:
      vripper-h2c:
        scheme: h2c
  ```

  For TCP passthrough (TLS ends at VRipper), use the direct PEM files setup
  instead.
- **Files mode (direct)** — the operator renews externally and replaces the PEM
  files; clients need no changes when the new leaf chains to the same trusted
  CA; a self-signed replacement needs a new import.
- **SANs come from the endpoint certificate** — whatever terminates TLS
  (Traefik ACME certificate or the server PEM file) must include SANs for every
  hostname/IP clients use: DNS names match DNS SANs, IP addresses match IP SANs
  (Subject CN is ignored). SANs are not generated by VRipper in this increment.
- **Deferred — managed mode** — generated local CA and auto-renewing leaf,
  in-app **Renew leaf now** / **Export CA certificate…**. Not part of this
  increment.
- **Client trust** — JVM default trust store (covers Let’s Encrypt / public
  CAs served by the proxy) + imported CAs stored under
  `${VRIPPER_DIR}/trust/ca/*.pem` (internal/private CAs); hostname verification
  always on; no leaf pinning and no TOFU bypass.
- **Import / Remove CA certificate…** — file picker for PEM/CRT files, parses
  the X.509 certificate(s), rejects private keys or unreadable data, and shows
  a confirmation with subject, issuer, validity, SHA-256 fingerprint and
  whether the certificate is a CA or a single self-signed cert (warning that
  single-cert trust requires re-import after renewal). On confirm, only the
  public certificate is copied to `${VRIPPER_DIR}/trust/ca/<cn>-<fp8>.pem`;
  Remove deletes that file. At connect time, a composite trust manager accepts
  a chain if either the JVM default trust store or an imported anchor validates
  it; hostname/IP verification stays on. Changes take effect on the next
  connection; nothing is written to the OS trust store.
- **Renewal vs. pinning** — trust anchors at the CA; a renewed leaf signed by
  the same CA validates automatically (Traefik ACME renewal, Let’s Encrypt,
  corporate CA). **Self-signed / pinning:** import the self-signed cert as a
  trust anchor; “unpin” is simply removing it in Trusted authorities. When it
  expires (or its key rotates) verification fails until a new anchor is
  imported — CA-signed certificates (or proxy ACME) avoid this by keeping the
  CA stable while the leaf is replaced. CA expiry/rotation always requires an
  explicit re-import, never silently.
- **Failure mapping** — classify TLS handshake errors in `connect` into typed
  `EndpointFailure.Tls` values (`TlsFailureReason`: expired, not yet valid,
  untrusted issuer, hostname mismatch, not a TLS server, handshake failed),
  round-trip them as gRPC `UNAVAILABLE` + `vripper-error-code` trailers, and
  route them to the Loading step-2 state with **View certificate**; passcode
  failures stay `PermissionDenied` at step 2.
- **Implemented details / deviations from the proposal**
  - Import rejects expired and not-yet-valid certificates before confirmation;
    duplicate certificates are a no-op by SHA-256 fingerprint. Files are written
    atomically to `${VRIPPER_DIR}/trust/ca/<sanitized-cn>-<fp8>.pem`; import
    date is derived from the file timestamp and metadata is re-derived by
    parsing the folder.
  - Remove asks for confirmation (calling out when the current connection uses
    that authority) and deletes only the stored public PEM file; trust changes
    apply on the next connection and the OS trust store is never modified.
  - The Certificates dialog derives the endpoint topology from the server's
    reported listener (`ServerInfo.tlsEnabled`) plus the live TLS session
    record; direct server PEM files are watched every 2 seconds and swapped via
    `ReloadingServerSslContext` without restarting the process (previous context
    stays active if replacement files are invalid). `grpc-netty-shaded` in
    `vripper-web` is compile scope so the server can build the `SslContext`.
  - Loading `View certificate` opens the same Certificates & trust dialog
    (resizable); SessionFragment sizes to 640 × 780 (min 560 × 680) to fit the
    transport card.
  - Diagnostics adds **Transport security** and **Server TLS listener** rows in
    the Server scope (live TLS version/trust/leaf or plaintext warning).
- **Dependencies** — both sides already ship `grpc-netty-shaded`; use
  `NettyServerBuilder.sslContext` / `NettyChannelBuilder.sslContext` with
  `GrpcSslContexts`, so no new artifacts are required.

### Code anchors

| Area | File |
|------|------|
| Change session dialog | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/SessionFragment.kt` |
| Remote session settings | `vripper-gui/src/main/kotlin/me/vripper/gui/model/RemoteSessionModel.kt`, `.../utils/WidgetSettings.kt` |
| Client channel / connect | `vripper-gui/src/main/kotlin/me/vripper/gui/services/GrpcEndpointService.kt` |
| Loading states | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/LoadingView.kt` |
| Menu entry point | `vripper-gui/src/main/kotlin/me/vripper/gui/components/views/MenuBarView.kt` |
| gRPC server / config | `vripper-web/src/main/kotlin/me/vripper/web/grpc/GrpcServer.kt`, `vripper-web/src/main/resources/application.properties` (cert/key PEM + reload) |
| Failure mapping | `vripper-core/src/main/kotlin/me/vripper/endpoint/EndpointGrpc.kt`, `EndpointFailure.kt` |
| Certificates & trust dialog | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/CertificatesFragment.kt` |
| TLS client support / trust store | `vripper-gui/src/main/kotlin/me/vripper/gui/tls/TlsClientSupport.kt`, `TrustedAuthoritiesStore.kt` |
| TLS model / server metadata | `vripper-core/src/main/kotlin/me/vripper/tls/` (`CertificateInspector`, `TlsNameMatcher`, `ServerTlsRuntime`), `me/vripper/endpoint/EndpointFailure.kt`, `EndpointGrpc.kt` |
| Direct server TLS reload | `vripper-web/src/main/kotlin/me/vripper/web/grpc/ReloadingServerSslContext.kt` |
| Diagnostics server scope | `vripper-gui/src/main/kotlin/me/vripper/gui/components/fragments/DiagnosticsFragment.kt` |
| Shared chrome / pills | `vripper-gui/src/main/resources/me/vripper/gui/controls.css`, `.../components/StatusPills.kt` |
