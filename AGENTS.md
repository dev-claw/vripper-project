# VRipper — repository agent notes

These notes are loaded by OpenCode for every session.

## Required reading before any UI work

1. [`docs/ui-guidelines.md`](docs/ui-guidelines.md) — implementation rules,
   typography tokens, and the shared redesign system (§7).
2. [`docs/ux/README.md`](docs/ux/README.md) — UX reference for each surface,
   implemented design decisions, and the shared-component/mockup-sync rules.
3. The surface's mockup under `docs/ux/*-mockup.html` when one exists.

Do not create a new screen-specific copy of existing shared chrome or
components. Extend the shared classes/helpers documented in §7 instead.

## Non-negotiables

- UI changes belong in `vripper-gui/src/main/kotlin` or
  `vripper-gui/src/main/resources`. `docs/ux/` is the design reference, not a
  replacement for the running app.
- **Typography:** use semantic `Typography` tokens from
  `me.vripper.gui.utils.Typography` and `typography.css`. Never add inline
  `-fx-font-size`, `-fx-font-weight`, or `-fx-font-family` in Kotlin, and do not
  use legacy `Styles.TEXT_SMALL`, `Styles.TEXT_CAPTION`, `Styles.TEXT_BOLD`,
  `Styles.TEXT_BOLDER`, `Styles.TEXT_NORMAL`, or `Styles.TITLE_*` for app
  text. `AppThemeManager.kt` is the only exception because it owns root
  scaling and popup styling. `TypographyTest` enforces this.
- Use `em` relative sizes only; never hardcode `px` for text. The root font size
  is controlled by Appearance settings through `AppThemeManager`.
- Wrap `FontIcon` graphics in `iconGraphic(...)` when placing them in buttons or
  labelled controls so icons centre vertically on layout bounds, not font
  baselines.
- **Reuse the shared redesign system:** page chrome, command bars, search (`tableSearchBox`), filter chips
  (`countedFilterPills`), tables, row actions (`rowActionIcon`, `tableMenuIcon`), status pills (`StatusPill` /
  `StatusPillGroup` / `StatusPillSpec` and the `*StatusPillSpec` mappings),
  selection bars and inspector chrome. New status/badge UI must map through
  `StatusPillSpec` instead of inline colours or one-off chip classes.
- Keep the Table / List / Grid views at parity: same typography roles, selection
  model, context menu behaviour, hover preview, keyboard removal, and status
  styling. Update all three when changing shared post-row behaviour.
- Preserve local and remote session paths, theme/accent scaling, settings
  persistence, workspace behaviour, and the photo workspace.

## Build and verification

- Run the GUI test module after changes:

  ```bash
  mvn -q -pl vripper-gui -am test
  ```

- `TypographyTest` guards the token scale and rejects inline/legacy font styling.
- Leave changes uncommitted unless the user explicitly asks for a commit.
- **Commit messages:** always use release-please-compatible Conventional Commits
  (`feat(scope): ...`, `fix(scope): ...`, `chore(scope): ...`, etc.). Mark
  breaking changes with `!` (for example `feat(gui)!: ...`) or a
  `BREAKING CHANGE:` footer so release-please generates the correct release.
- For UI changes, update every affected proposed mockup under `docs/ux/` in the
  same change (historical “Current · v7.6” reconstruction frames stay faithful).
