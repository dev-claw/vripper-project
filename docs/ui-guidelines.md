# VRipper JavaFX UI Guidelines

This is the implementation guide for the desktop UI in `vripper-gui`. It keeps
the app visually coherent and gives future contributors/agents one place to look
before changing layout, typography, icons, colours, or the Downloads workspace.

Companion references:

- [`docs/ux/download-tab-mockup.html`](ux/download-tab-mockup.html) — visual
  design reference and rationale.
- [`docs/ux/rename-post-settings-mockup.html`](ux/rename-post-settings-mockup.html) —
  current vs. proposed inline rename.
- [`docs/ux/post-window-mockup.html`](ux/post-window-mockup.html) — current vs.
  proposed Post window workspace.
- [`docs/ux/viewer-mockup.html`](ux/viewer-mockup.html) — current vs. proposed
  single-image Viewer mode in the Post window.
- [`docs/ux/thread-library-mockup.html`](ux/thread-library-mockup.html) —
  historical v7.6 reconstruction vs. proposed (implemented) Thread Library tab,
  including the full core `ThreadEntity` field map.
- [`docs/ux/subscriptions-mockup.html`](ux/subscriptions-mockup.html) —
  historical v7.6 reconstruction vs. proposed (implemented) Subscriptions tab
  reusing the shared Thread Library workspace.
- [`docs/ux/thread-post-picker-mockup.html`](ux/thread-post-picker-mockup.html) —
  historical v7.6 modal reconstruction vs. proposed (implemented) in-workspace
  post picker drill-in, including the core `PostSelection` field map.
- [`docs/ux/tasks-mockup.html`](ux/tasks-mockup.html) — historical v7.6
  reconstruction vs. implemented Tasks activity workspace, including the task
  entity field map.
- [`docs/ux/logs-mockup.html`](ux/logs-mockup.html) — historical v7.6
  reconstruction vs. implemented Logs workspace.
- [`docs/ux/about-mockup.html`](ux/about-mockup.html) — historical v7.6
  reconstruction vs. implemented About dialog (single-surface credits, support
  and license).
- [`docs/ux/diagnostics-mockup.html`](ux/diagnostics-mockup.html) — historical
  v7.6 reconstruction vs. implemented Diagnostics health & report window.
- [`docs/ux/add-links-mockup.html`](ux/add-links-mockup.html) — historical v7.6
  reconstruction vs. implemented Add links dialog with live link review.
- [`docs/ux/session-mockup.html`](ux/session-mockup.html) — historical v7.6
  reconstruction vs. implemented Change session local/remote dialog with staged
  draft and inline validation.
- [`docs/ux/loading-mockup.html`](ux/loading-mockup.html) — historical v7.6
  reconstruction vs. implemented branded Loading view startup surface with
  Connecting / Connection failed / Version mismatch state preview.
- [`docs/ux/tls-certificates-mockup.html`](ux/tls-certificates-mockup.html) —
  implemented design for signed-certificate TLS on the remote gRPC transport:
  Certificates & trust manager, Change session transport selector, and Loading
  certificate-failure state.
- [`vripper-gui/docs/fx-framework.md`](../vripper-gui/docs/fx-framework.md) —
  the small JavaFX DSL/lifecycle layer used by the GUI.
- `vripper-gui/src/test/kotlin/me/vripper/gui/utils/TypographyTest.kt` —
  automated guard for the typography rules below.

---

## 1. Typography

### One scale, one source of truth

All app text uses the semantic tokens in
`vripper-gui/src/main/kotlin/me/vripper/gui/utils/Typography.kt`, backed by
`vripper-gui/src/main/resources/me/vripper/gui/typography.css`.
`AppThemeManager` loads that stylesheet into every window and owns the root font
size from Appearance settings.

| Token                        | CSS class                  | Size at 14 px root | Weight | Use for                                                               |
|------------------------------|----------------------------|--------------------|--------|-----------------------------------------------------------------------|
| `Typography.PAGE_TITLE`      | `.vripper-type-page-title` | 1.5em (21 px)      | 700    | Page headings (`Downloads`, Settings section, Diagnostics)            |
| `Typography.HEADING`         | `.vripper-type-heading`    | 1.15em (16.1 px)   | 700    | Detail/panel titles, brand, fieldset titles, empty-state headings     |
| `Typography.ITEM_TITLE`      | `.vripper-type-item-title` | 1em (14 px)        | 700    | Download row/tile titles in Table, List, Grid; task titles            |
| `Typography.SECONDARY`       | `.vripper-type-secondary`  | 0.9em (12.6 px)    | 400    | Inspector values/subtitles, secondary copy                            |
| `Typography.META`            | `.vripper-type-meta`       | 0.8em (11.2 px)    | 400    | Metadata lines, helper text, filter names, queue strip                |
| `Typography.CAPTION`         | `.vripper-type-caption`    | 0.75em (10.5 px)   | 400    | Status pills/badges, counters, status bar, dense captions             |
| `Typography.OVERLINE`        | `.vripper-type-overline`   | 0.75em (10.5 px)   | 700    | Uppercase section/sidebar labels (`WORK`, `DETAILS`, `DOWNLOAD INFO`) |
| `Typography.WEIGHT_SEMIBOLD` | `.vripper-weight-semibold` | —                  | 600    | Emphasis on a normal-weight role (active filter, status badge)        |
| `Typography.WEIGHT_BOLD`     | `.vripper-weight-bold`     | —                  | 700    | Emphasis on a normal-weight role (progress value, selected nav)       |
| `Typography.MONO`            | `.vripper-font-mono`       | inherited          | —      | Paths, code, log messages                                             |

Default inherited text is body (`1em`, 400). Compact controls that use
Atlantafx's `Styles.SMALL` (for example buttons) intentionally render at `0.8em`
to match `Typography.META`; do not add another font-size token on top of that.

### Rules

1. **Never declare inline font styling in Kotlin.** No `-fx-font-size`,
   `-fx-font-weight`, or `-fx-font-family` strings outside
   `AppThemeManager.kt`. `TypographyTest` fails the build if one appears.
2. **Use semantic tokens, not Atlantafx size classes.** Do not use
   `Styles.TEXT_SMALL`, `Styles.TEXT_CAPTION`, `Styles.TEXT_BOLD`,
   `Styles.TEXT_BOLDER`, `Styles.TEXT_NORMAL`, or `Styles.TITLE_1..4` for app
   text. Use `Styles.TEXT_MUTED`, `Styles.ACCENT`, `Styles.DANGER`, etc. for
   colour only.
3. **Sizes must be relative `em`.** No `px` sizes in app code or in
   `typography.css` (except the root `-fx-font-size: Npx` owned by
   `AppThemeManager`). This is what makes the Appearance font-size slider scale
   every screen consistently.
4. **Compose roles with existing modifiers.** Example:

   ```kotlin
   Label("200 images").apply {
       addClass(Typography.META, Styles.TEXT_MUTED)
   }

   Label("Downloading").apply {
       addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD)
       addClass(Styles.ACCENT)
   }
   ```

   To toggle emphasis dynamically, add/remove `Typography.WEIGHT_SEMIBOLD` or
   `Typography.WEIGHT_BOLD` from `styleClass`; keep colours in a minimal inline
   style only when they are state-driven.
5. **All three download views share roles.** Table, List, and Grid must use:
   `ITEM_TITLE` for post titles, `META` for metadata, and
   `CAPTION + WEIGHT_SEMIBOLD` for status/automation badges. Do not introduce a
   view-specific slightly different size (for example `0.93em` vs `0.857em`).
6. **Adding a new size is a design-system change.** First check whether an
   existing role fits. If a new role is truly needed, add it to `Typography.kt`,
   `typography.css`, this table, and `TypographyTest` together.

### Why this is enforced

`TypographyTest`:

- parses `typography.css` and asserts the documented em sizes and supported
  weights;
- scans `vripper-gui/src/main/kotlin` and rejects inline font directives or
  legacy Atlantafx text-size classes, with `AppThemeManager.kt` as the single
  permitted exception for root scaling and popup styling.

---

## 2. Icons and alignment

- Use `me.vripper.gui.components.iconGraphic(FontIcon)` for icons placed in
  buttons, toggles, and labelled controls. `FontIcon` is glyph-based, so its
  baseline can make icons sit visually lower than text; the wrapper centres it
  on layout bounds.
- Size app icons through the `vripper-icon-*` style classes where possible:
  `vripper-icon-thumb`, `vripper-icon-status`, `vripper-icon-meta`,
  `vripper-icon-empty`, `vripper-icon-nav`, `vripper-icon-statusbar`. Their
  pixel sizes are recalculated by `AppThemeManager.SCALED_ICON_CLASSES` when the
  user changes the font size.
- Context-menu icons use `AppThemeManager.scaledIconSize(baseSize)` directly.
- Keep existing icon colour classes (`Styles.TEXT_MUTED`, `Styles.ACCENT`, etc.)
  and preserve `FontIcon`'s inline glyph declarations when tinting it; see
  `MainView.applyNavSelectionStyle()` for the pattern.

---

## 3. Colour, themes, and popups

- Prefer Atlantafx theme variables (`-color-bg-default`, `-color-fg-muted`,
  `-color-accent-subtle`, `-color-border-default`, …) and `Styles.*` classes.
  Do not hardcode theme colours in Kotlin.
- Semi-transparent neutral overlays (`rgba(128,128,128,0.08)` etc.) are used for
  thumbnails, selected rows, and tiles so they work in light and dark themes.
  Keep them neutral and subtle.
- Accent overrides are generated by `AppThemeManager.accentDeclarations`;
  changing accent colour works only through `-color-accent-*` variables.
- Popup controls (`ContextMenu`, etc.) must be styled with
  `AppThemeManager.stylePopup(this)` so their font size tracks Appearance
  settings.

---

## 4. Layout, spacing, and scaling

- Use a 4 px rhythm for padding/gaps where practical; header actions are 32 px
  high, compact toolbar controls 28–32 px, and dense rows follow their fixed
  constants. Redesigned tables share 70 px rows (`Thread Library`,
  `Downloads` normal) and 42 px post thumbnails; the compact post picker uses
  64 px rows with the same 42 px thumbnail. Downloads condensed rows are 44 px;
  `PostsListView` is 112 px base; `PostsGridView` is tile preview + 70 px
  caption.
- Row/caption heights already adjust with `AppThemeManager.DEFAULT_FONT_SIZE`
  (`rowHeightFor`, `captionHeightFor`). If you add text lines to a row/tile,
  update those calculations too.
- Let primary content grow: use `VBox.setVgrow` / `HBox.setHgrow` with
  `Priority.ALWAYS` and `maxWidth/maxHeight = Double.MAX_VALUE` for panes that
  should fill the workspace. Avoid fixed heights on scroll/table/list hosts.
- Keep the Downloads inspector width constrained (`minWidth = 280`,
  `prefWidth = 306`) and verify wrapped titles/paths still look right at larger
  font sizes.
- The sidebar is fixed at 216 px; sidebar labels, counts, and selected states
  should not clip when the app font size increases.

---

## 5. Selection and action semantics

- There are two levels of post actions:
    - **Selection-wide** actions operate on every selected row: Start/Pause,
      Auto rename, Remove, Delete key.
    - **Single-post** actions operate on the active/clicked post: Open folder,
      Rename, Open link, Open post window, reorder actions.
- The adaptive selection bar shows single-post actions (`Open folder`,
  `Rename`) only when exactly one row is selected. With multiple rows selected
  it hides them and shows `Auto rename` instead, alongside Start/Pause and
  Remove.
- Keep the Downloads command bar (search, counted filters and Table/List/Grid
  switch) visible while rows are selected, and do not shift the list content.
  Selection actions appear in a compact floating bar anchored near the bottom
  of the post list, not as an inline row that replaces the command bar or
  pushes the content down.
- Context-menu labels must make scope explicit: `Start selected`,
  `Stop selected`, `Auto rename selected`, `Remove selected`, versus
  `Rename post…`, `Open folder for this post`, `Open link for this post`,
  `Open post window`, `Move this post …`.
- Right-clicking an unselected row replaces the selection with that row before
  opening the menu. Keep this behaviour consistent across Table, List, and Grid.

---

## 6. Downloads workspace information hierarchy

- Queue-wide counts and aggregate progress belong in the Downloads queue strip
  (`1 downloading · 2 queued · 1 completed`, images done/total). Do not repeat
  them in the global status bar.
- Global status bar shows app-wide context only: local/remote session, logged-in
  user, active task (or `No active task`), and transfer speed. Transfer speed
  lives only in the status bar; the header contains actions, not status.
- Action buttons live in the Downloads page header: `Add links` primary action,
  `Start all` / `Stop all`, overflow with confirmed `Clear finished`, and the
  details panel toggle. Queue actions are always visible (no View toggle);
  destructive actions stay in the overflow menu.
- Global chrome lives in the View menu: **Navigation sidebar** (Ctrl+B), **Status bar** (F8) and Appearance (Theme
  submenu + text size). The active
  workspace's details panel stays on its in-page toggle with a global **F7**
  shortcut (no View-menu entry); Downloads view mode stays on the command-bar
  Table/List/Grid segmented control. **Help → Keyboard shortcuts** (F1) opens
  the read-only shortcut reference dialog.
- View-only preferences live on the surface, not in Settings: the Downloads
  command bar has a mode-aware **View options** menu beside the Table/List/Grid
  switch (condensed rows, hover preview popups, grid tile size), while the Post
  window (Photos/Viewer) keeps layout/tile/details/filmstrip inline. Settings
  owns only non-contextual viewer tuning (fade, mouse wheel, caches/preload)
  plus the Post window geometry reset. The section is named **Viewing** with **Post window** and **Single-image viewer**
  cards.

---

## 7. Shared redesign system (Thread Library, Subscriptions, post picker, Downloads)

The redesigned surfaces use one shared visual/component language. **Future
`ux-redesign` work must extend this system instead of creating another
screen-specific copy.** CSS lives in
`vripper-gui/src/main/resources/me/vripper/gui/controls.css`; reusable
JavaFX helpers live in `.../components/SearchField.kt` (`tableSearchBox`),
`.../components/QuickFilterPills.kt` (`countedFilterPills`),
`.../components/StatusPills.kt` (`StatusPill` + `*StatusPillSpec`) and
`.../components/IconGraphic.kt` (`iconGraphic`, `rowActionIcon`,
`tableMenuIcon`).

### Canonical structure and classes

| Piece                                     | Live CSS classes                                                                                                                                                                             | Geometry / notes                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
|-------------------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Page shell                                | `.vripper-page`                                                                                                                                                                              | Default background, full-height workspace.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| Page header                               | `.vripper-page-head`                                                                                                                                                                         | 72 px min height, 12/20/10/20 padding, title + summary + actions.                                                                                                                                                                                                                                                                                                                                                                                                                                                                               |
| Header action                             | `.vripper-head-btn` (icon 32×32), `.vripper-head-btn-text` (text geometry, `USE_PREF_SIZE`), `.vripper-head-btn-outline` (secondary outlined text button)                                    | Combine `.vripper-head-btn-text` with `Styles.ACCENT` for a primary text button.                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| Command bar                               | `.vripper-command-bar`                                                                                                                                                                       | Default background, 1 px subtle top/bottom border, 8/20 padding, 9 px gap.                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| Search box                                | `.vripper-search-box` + `.vripper-search-input`                                                                                                                                              | 280 px width, 31 px height, leading 14 px muted search icon; use `tableSearchBox(...)`.                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| Filter chips                              | `.vripper-chip` (`:selected`), `.vripper-chip-count`                                                                                                                                         | 27 px height, shared by Downloads, Thread Library, Subscriptions, Tasks, Logs, post picker and Post window Photos filters. Do not inline-style these.                                                                                                                                                                                                                                                                                                                                                                                           |
| Command input                             | `.vripper-command-input`                                                                                                                                                                     | 27 px compact inline filter input in a command bar (for example Logs Thread ID / Post ID).                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| Table host / table / menu                 | `.vripper-table-pane`, `.vripper-table`, `.vripper-table-menu`                                                                                                                               | 34 px header; custom 24 px column-menu button overlaid top-right on an opaque surface with a 1 px border so overlapping column headers never bleed through.                                                                                                                                                                                                                                                                                                                                                                                     |
| Table cells                               | `.vripper-table-cell`, `.vripper-table-first-cell` (title), `.vripper-table-actions-cell`                                                                                                    | Title cell has the 3 px accent selection inset; actions cell is right-aligned.                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| Row actions                               | `.vripper-row-actions`, `.vripper-row-action`, `.vripper-row-primary`, `.vripper-icon-row-action`, `.vripper-icon-table-menu`                                                                | 27 px icon buttons; revealed on row hover/selection. Build icons with `rowActionIcon(...)` / `tableMenuIcon()` so they stay on the 14 px scaled icon role.                                                                                                                                                                                                                                                                                                                                                                                      |
| Post thumbnail                            | `.vripper-post-thumb`, `.vripper-post-thumb-empty`                                                                                                                                           | 42 px square, 8 px radius, shared by Downloads and post picker; empty state is dashed.                                                                                                                                                                                                                                                                                                                                                                                                                                                          |
| Thread glyph                              | `.vripper-glyph`                                                                                                                                                                             | 34 px rounded accent tile.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| Selection bar                             | `.vripper-selection-bar`, `.vripper-selection-label`, `.vripper-selection-action`, `.vripper-selection-remove`, `.vripper-selection-clear`                                                   | Floating 40 px bar bottom-centered 16 px above the table; opaque accent-tinted surface (`-color-bg-subtle` layered under `-color-accent-subtle`) so rows cannot bleed through; adaptive actions.                                                                                                                                                                                                                                                                                                                                                |
| Status pill                               | `.vripper-status-pill` + `-accent` / `-success` / `-danger` / `-warning` / `-neutral`, `.vripper-status-pill-dot`, `.vripper-status-pills`                                                   | One shared `StatusPill` / `StatusPillGroup` component for Downloads (table/list/grid), Thread Library, Subscriptions, post picker, details, Post window Photos image table, Tasks list, the post Automation column and the Automation tab badge; 22 px, optional leading icon or dot, CSS tone mapping. Multiple statuses wrap inside `StatusPillGroup`; do not create screen-specific chip classes. Map domain state with `postStatusPillSpec`, `imageStatusPillSpec`, `taskStatusPillSpec`, `actionStatePillSpec` or `threadStatusPillSpecs`. |
| Inspector (user-facing **Details panel**) | `.vripper-inspector`, `.vripper-inspector-head`, `.vripper-inspector-divider`, `.vripper-inspector-kicker`, `.vripper-inspector-link`, `.vripper-inspector-rule`, `.vripper-inspector-close` | Shared by Downloads details, Thread/Subscription details and Post window details; 306 px docked column.                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| Keyboard key chip                         | `.vripper-kbd`                                                                                                                                                                               | Shared compact key/shortcut chip (Diagnostics values, Keyboard shortcuts dialog). Use `Typography.CAPTION` + `Typography.MONO`.                                                                                                                                                                                                                                                                                                                                                                                                                 |
| Single-surface dialog                     | shared `.vripper-*-hero` / `.vripper-*-footer` chrome + `.vripper-settings-card`; session-specific `.vripper-session-source*`, `.vripper-session-validation`                                 | Used by About, Check for updates, Add links, Keyboard shortcuts and Change session: hero icon tile + title/copy (+ optional `StatusPill`), scrolling body cards and footer hint + Cancel/default action. Change session source cards are `.vripper-session-source` ToggleButtons with icon tiles and selected/focused states; validation uses a danger banner.                                                                                                                                                                                  |

### Rules for future redesigns

1. **Reuse before adding.** Check the table above first; add a new CSS class
   only for a genuine screen-specific difference (for example the picker's
   64 px compact rows or the timeline-specific controls).
2. **No duplicate inline surface styling.** Page headers, command bars, search
   boxes, chips, table/row/selection styling, status pills and inspector chrome
   must use the shared classes/components. State-driven colours belong in CSS
   variant classes; statuses and count badges use `StatusPill` /
   `StatusPillSpec` / `StatusPillTone` (not inline `-fx-background-color`
   labels) and multiple values go in a wrapping `StatusPillGroup`. Icon-only
   row actions/table menus use `rowActionIcon(...)` / `tableMenuIcon()` so
   `AppThemeManager` can scale them with font size.
3. **Keep table dimensions aligned.** Post tables use the shared 42 px
   thumbnail; Thread Library and Downloads use 70 px rows, the post picker is
   intentionally compact at 64 px and must still use the same cells, row
   actions, selection bar and menu language.
4. **Keep mockups in sync.** The single-file mockups under `docs/ux/`
   (`download-tab-mockup.html`, `thread-library-mockup.html`,
   `subscriptions-mockup.html`, `thread-post-picker-mockup.html`,
   `rename-post-settings-mockup.html`, `post-window-mockup.html`,
   `viewer-mockup.html`, `settings-mockup.html`, `tasks-mockup.html`,
   `logs-mockup.html`, `about-mockup.html`, `diagnostics-mockup.html`,
   `check-for-updates-mockup.html`, `add-links-mockup.html`,
   `session-mockup.html`, `loading-mockup.html`) mirror these tokens. When shared dimensions/classes change, update both
   the live
   CSS/JavaFX and the proposed frames in all affected mockups in the same
   change. Historical “Current · v7.6” reconstruction frames stay faithful to
   the old UI and are not restyled.
5. **Guardrails still apply.** Semantic `Typography` tokens only, relative `em`
   sizes, `iconGraphic(...)` for icon buttons, `AppThemeManager.stylePopup(...)`
   for context menus, and theme/accent scaling through Atlantafx variables.

## 8. Table / List / Grid parity checklist

When changing post rendering or interactions, check all three views:

- [ ] Same typography roles (`ITEM_TITLE`, `META`, `CAPTION` badges).
- [ ] Same shared `StatusPill` component and tone mapping (`postStatusPillSpec`; automation state uses
  `AutomationStateBadge` / `actionStatePillSpec`, not ad-hoc text colouring).
- [ ] Same selection sync through `PostsTabController.setSelection`.
- [ ] Same context menu built by `PostsTabController.buildContextMenu`.
- [ ] Double-click opens the Post window.
- [ ] Hover preview honours the settings toggle.
- [ ] Delete key removes selected posts.
- [ ] Viewer mode persists through `WidgetSettings`.
- [ ] Density/condensed setting and font-size changes refresh row/tile sizes.

---

## 9. Other guidance worth keeping for future sessions

- **JavaFX thread:** UI mutations run on the FX thread; background work uses
  coroutines with `runLater { … }` before touching JavaFX properties/nodes.
- **Unidirectional updates:** use existing bindings/properties (`Simple*Property`,
  `Bindings.createStringBinding`) and unbind listeners in cells when recycled.
- **Local/remote parity:** features must work in both sessions; hide local-only
  actions (for example `Open folder`) when `localSessionProperty` is false and
  route network operations through the endpoint service abstractions.
- **Persistence:** update `WidgetSettings`/settings models when adding a user
  preference; do not store UI-only state in ad-hoc singletons.
- **Lazy loading:** keep expensive work (thumbnails/previews, image decoding)
  off the FX thread and reuse `ImageCacheManager`.
- **Accessibility/affordance:** give icon-only controls tooltips and keep
  keyboard shortcuts (`Ctrl+L`, `Ctrl+B` navigation sidebar, `F7` details
  panel, `F8` status bar, `F1` keyboard shortcuts, Delete) working. When adding
  a real shortcut, add it to `ShortcutsFragment` as well.
- **No duplicate app chrome:** don't reintroduce the old global download toolbar
  or duplicate status readouts; see sections 5 and 6.
- **Verification:** run `mvn -q -pl vripper-gui -am test`. When touching UI,
  manually check light/dark themes, minimum/maximum font size, local and remote
  sessions, and the Post window.
