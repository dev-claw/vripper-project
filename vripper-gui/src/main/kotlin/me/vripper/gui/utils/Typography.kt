package me.vripper.gui.utils

/**
 * Semantic typography roles for the desktop UI.
 *
 * Every token maps to a class in `resources/me/vripper/gui/typography.css`.
 * Sizes are expressed in `em` so they scale automatically with the root font
 * size configured from Appearance settings. Prefer these tokens over inline
 * `-fx-font-size`, `-fx-font-weight` or `-fx-font-family` declarations.
 */
object Typography {
    /** Page/app-level title. 1.5em, 700. */
    const val PAGE_TITLE = "vripper-type-page-title"

    /** Panel, fieldset, brand or empty-state heading. 1.15em, 700. */
    const val HEADING = "vripper-type-heading"

    /** Title of a row or tile in a list/table/grid. 1em, 700. */
    const val ITEM_TITLE = "vripper-type-item-title"

    /** Secondary copy such as inspector values and subtitles. 0.9em, 400. */
    const val SECONDARY = "vripper-type-secondary"

    /** Supporting data, descriptions and helper copy. 0.8em, 400. */
    const val META = "vripper-type-meta"

    /** Dense labels, badges and status-bar text. 0.75em, 400. */
    const val CAPTION = "vripper-type-caption"

    /** Uppercase section/group labels. 0.75em, 700. */
    const val OVERLINE = "vripper-type-overline"

    /** Semibold modifier for a normal-weight role. 600. */
    const val WEIGHT_SEMIBOLD = "vripper-weight-semibold"

    /** Bold modifier for a normal-weight role. 700. */
    const val WEIGHT_BOLD = "vripper-weight-bold"

    /** Monospace family modifier (paths, code). */
    const val MONO = "vripper-font-mono"
}
