package me.vripper.gui.components

import atlantafx.base.theme.Styles
import javafx.beans.InvalidationListener
import javafx.collections.ListChangeListener
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.vripper.endpoint.onFailure
import me.vripper.endpoint.onSuccess
import me.vripper.gui.controller.PostController
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.runLater
import me.vripper.gui.fx.tooltip
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.previewRename
import me.vripper.gui.utils.renameDestinationPath
import me.vripper.utilities.FolderNames
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/**
 * Shared inline rename/naming section used by both the Downloads inspector
 * ([me.vripper.gui.components.views.PostInfoView]) and the Post window
 * Metadata tab ([me.vripper.gui.components.fragments.PostDetailsPane]).
 *
 * Collapsed: shows the folder name, an edit pencil and an Auto rename link.
 * Editing: focused TextField with Save/Cancel, sanitized destination preview,
 * clickable resolved-title chips and inline validation/task errors.
 */
class PostNamingSection(
    private val scope: CoroutineScope,
    private val postController: PostController,
) : VBox(6.0) {

    private var model: PostModel? = null
    private var editing = false
    private var busy = false
    private var errorMessage: String? = null
    private var statusMessage: String? = null
    private var undoName: String? = null
    private var operationToken = 0L
    private val chips = mutableListOf<Pair<String, ToggleButton>>()

    private val folderLabel = Label("—").apply {
        addClass(Typography.SECONDARY)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
        minWidth = 0.0
    }
    private val editButton = Button("", iconGraphic(rowActionIcon(Feather.EDIT))).apply {
        addClass(Styles.FLAT, "vripper-icon-btn")
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        tooltip("Rename folder")
        setOnAction { beginEdit() }
    }
    private val autoRenameButton = Button(
        "Auto rename",
        iconGraphic(rowActionIcon(Feather.ROTATE_CW)),
    ).apply {
        addClass(Styles.FLAT, "vripper-inline-link")
        contentDisplay = ContentDisplay.LEFT
        graphicTextGap = 4.0
        tooltip("Apply the first resolved title")
        setOnAction { autoRename() }
    }
    private val headerRow = HBox(6.0).apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-rename-header")
        children.addAll(
            Label("Folder name").apply { addClass(Typography.META, Styles.TEXT_MUTED) },
            Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
            autoRenameButton,
        )
    }
    private val collapsedRow = HBox(6.0).apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-rename-row")
        children.addAll(
            folderLabel,
            Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
            editButton,
        )
    }
    private val field = TextField().apply {
        addClass(Typography.SECONDARY, "vripper-rename-input")
        promptText = "Folder name"
        maxWidth = Double.MAX_VALUE
        minWidth = 0.0
        setOnAction { submitManual() }
        addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (event.code == KeyCode.ESCAPE) {
                cancelEdit()
                event.consume()
            }
        }
        textProperty().addListener { _, _, _ ->
            if (errorMessage != null) {
                errorMessage = null
            }
            updatePreview()
            updateSelectedChips()
        }
    }
    private val saveButton = iconButton(Feather.CHECK, "Save name", "vripper-rename-save") { submitManual() }
    private val cancelButton = iconButton(Feather.X, "Cancel rename", "vripper-rename-cancel") { cancelEdit() }
    private val editRow = HBox(6.0, field, saveButton, cancelButton).apply {
        alignment = Pos.CENTER_LEFT
        HBox.setHgrow(field, Priority.ALWAYS)
        styleClass.add("vripper-rename-row")
    }
    private val previewIcon = FontIcon.of(Feather.CHECK).apply { iconSize = 12 }
    private val previewTitle = Label().apply {
        addClass(Typography.META)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }
    private val previewPathLabel = Label().apply {
        addClass(Typography.META, Typography.MONO, "vripper-rename-preview-path")
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }
    private val previewBox = HBox(6.0).apply {
        alignment = Pos.TOP_LEFT
        styleClass.add("vripper-rename-preview")
        children.addAll(
            previewIcon,
            VBox(1.0, previewTitle, previewPathLabel).apply {
                minWidth = 0.0
                HBox.setHgrow(this, Priority.ALWAYS)
            },
        )
    }
    private val chipsFlow = FlowPane(6.0, 4.0).apply {
        alignment = Pos.CENTER_LEFT
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
        prefWrapLength = 230.0
        styleClass.add("vripper-rename-chips")
    }
    private val chipsRow = HBox(8.0).apply {
        alignment = Pos.TOP_LEFT
        styleClass.add("vripper-rename-row")
        children.addAll(
            Label("Titles").apply { addClass(Typography.META, Styles.TEXT_MUTED) },
            chipsFlow.apply { HBox.setHgrow(this, Priority.ALWAYS) },
        )
    }
    private val errorLabel = Label().apply {
        addClass(Typography.META, "vripper-rename-error")
        isWrapText = true
        maxWidth = Double.MAX_VALUE
        isVisible = false
        isManaged = false
    }
    private val statusLabel = Label().apply {
        addClass(Typography.META, "vripper-rename-status")
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }
    private val undoButton = Button("Undo").apply {
        addClass(Styles.FLAT, "vripper-inline-link")
        tooltip("Restore the previous folder name")
        setOnAction { undoRename() }
    }
    private val statusRow = HBox(6.0, statusLabel, undoButton).apply {
        alignment = Pos.CENTER_LEFT
        isVisible = false
        isManaged = false
    }

    private val folderListener = InvalidationListener { refreshCollapsed(); refreshAutoRenameState() }
    private val pathListener = InvalidationListener { if (editing) updatePreview() }
    private val altTitlesListener = ListChangeListener<String> { refreshChips() }

    init {
        styleClass.add("vripper-rename-section")
        children.addAll(
            headerRow,
            collapsedRow,
            editRow,
            previewBox,
            chipsRow,
            errorLabel,
            statusRow,
        )
        refreshMode()
    }

    private fun iconButton(
        feather: Feather,
        tooltipText: String,
        styleClass: String,
        action: () -> Unit,
    ): Button = Button("", iconGraphic(rowActionIcon(feather))).apply {
        addClass(Styles.FLAT, "vripper-icon-btn", styleClass)
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        tooltip(tooltipText)
        setOnAction { action() }
    }

    /** Binds this section to the post model whose folderName/altTitles are edited. */
    fun bindModel(model: PostModel?) {
        if (this.model === model) {
            resetForPost()
            return
        }
        detachListeners()
        this.model = model
        attachListeners()
        resetForPost()
    }

    /** Clears transient edit/error/undo UI, e.g. when the inspector changes posts. */
    fun resetForPost() {
        operationToken++
        editing = false
        busy = false
        errorMessage = null
        statusMessage = null
        undoName = null
        field.text = model?.folderName.orEmpty()
        refreshChips()
        refreshCollapsed()
        refreshMode()
        refreshAutoRenameState()
    }

    /** Opens the inline editor and focuses the folder-name field. */
    fun focusEditor() {
        beginEdit()
    }

    /** Applies the first resolved title with inline Undo (single-post path). */
    fun autoRename() {
        val post = model ?: return
        if (post.id <= 0 || busy) return
        val title = post.altTitles.firstOrNull { it.isNotBlank() } ?: run {
            errorMessage = "No alternate title is available for this post."
            refreshError()
            return
        }
        val previous = post.folderName
        if (FolderNames.sanitize(title) == previous) {
            errorMessage = null
            statusMessage = "Already named \"$previous\""
            undoName = null
            refreshStatus()
            return
        }
        runRename(post.id, title, auto = true, previous = previous)
    }

    private fun beginEdit() {
        val post = model ?: return
        if (post.id <= 0) return
        editing = true
        errorMessage = null
        statusMessage = null
        undoName = null
        field.text = post.folderName
        refreshMode()
        runLater {
            field.requestFocus()
            field.selectAll()
        }
    }

    private fun cancelEdit() {
        editing = false
        errorMessage = null
        field.text = model?.folderName.orEmpty()
        refreshMode()
    }

    private fun submitManual() {
        val post = model ?: return
        if (post.id <= 0 || busy) return
        val preview = previewRename(post.path, field.text)
        if (!preview.valid) {
            errorMessage = preview.error
            refreshError()
            return
        }
        runRename(post.id, preview.rawName.trim(), auto = false, previous = post.folderName)
    }

    private fun runRename(postId: Long, rawName: String, auto: Boolean, previous: String) {
        if (busy) return
        val token = ++operationToken
        busy = true
        errorMessage = null
        refreshMode()
        refreshAutoRenameState()
        scope.launch {
            val result = postController.rename(postId, rawName)
            runLater {
                if (token == operationToken) {
                    busy = false
                    result.onSuccess {
                        val current = model?.takeIf { it.id == postId }
                        if (current != null) {
                            val sanitized = FolderNames.sanitize(rawName)
                            val destination = renameDestinationPath(current.path, sanitized)
                            current.folderName = sanitized
                            if (destination.isNotBlank()) current.path = destination
                        }
                        editing = false
                        errorMessage = null
                        statusMessage = if (auto) {
                            "Auto renamed from \"$previous\""
                        } else {
                            "Renamed folder"
                        }
                        undoName = if (auto) previous else null
                        refreshCollapsed()
                        refreshStatus()
                        refreshMode()
                        refreshAutoRenameState()
                    }.onFailure { throwable ->
                        errorMessage = GuiErrorReporter.message(throwable)
                        refreshError()
                        if (!editing) beginEditAfterFailure()
                    }
                }
            }
        }
    }

    private fun beginEditAfterFailure() {
        editing = true
        field.text = model?.folderName.orEmpty()
        refreshMode()
    }

    private fun undoRename() {
        val post = model ?: return
        val previous = undoName ?: return
        if (post.id <= 0 || busy) return
        val token = ++operationToken
        busy = true
        errorMessage = null
        refreshMode()
        scope.launch {
            val result = postController.rename(post.id, previous)
            runLater {
                if (token == operationToken) {
                    busy = false
                    result.onSuccess {
                        val current = model?.takeIf { it.id == post.id }
                        if (current != null) {
                            current.folderName = previous
                            val destination = renameDestinationPath(current.path, previous)
                            if (destination.isNotBlank()) current.path = destination
                        }
                        editing = false
                        errorMessage = null
                        statusMessage = "Restored \"$previous\""
                        undoName = null
                        refreshCollapsed()
                        refreshStatus()
                        refreshMode()
                        refreshAutoRenameState()
                    }.onFailure { throwable ->
                        errorMessage = GuiErrorReporter.message(throwable)
                        refreshError()
                        refreshMode()
                    }
                }
            }
        }
    }

    private fun detachListeners() {
        model?.folderNameProperty?.removeListener(folderListener)
        model?.pathProperty?.removeListener(pathListener)
        model?.altTitles?.removeListener(altTitlesListener)
    }

    private fun attachListeners() {
        model?.folderNameProperty?.addListener(folderListener)
        model?.pathProperty?.addListener(pathListener)
        model?.altTitles?.addListener(altTitlesListener)
    }

    private fun refreshCollapsed() {
        folderLabel.text = model?.folderName?.takeIf { it.isNotBlank() } ?: "—"
    }

    private fun refreshAutoRenameState() {
        val post = model
        val hasPost = post != null && post.id > 0
        val hasTitle = post?.altTitles?.any { it.isNotBlank() } == true
        editButton.isDisable = !hasPost || busy
        autoRenameButton.isDisable = !hasPost || !hasTitle || busy
        field.isDisable = !hasPost || busy
        saveButton.isDisable = !hasPost || busy || !previewRename(post?.path.orEmpty(), field.text).valid
        cancelButton.isDisable = busy
        chips.forEach { (_, button) -> button.isDisable = busy }
        undoButton.isDisable = busy
    }

    private fun refreshChips() {
        chips.clear()
        chipsFlow.children.clear()
        val titles = model?.altTitles.orEmpty().map { it.trim() }.filter { it.isNotBlank() }.distinct()
        titles.forEach { title ->
            val chip = ToggleButton(title).apply {
                addClass(Styles.FLAT, "vripper-chip", "vripper-rename-chip")
                tooltip(title)
                maxWidth = 230.0
                textOverrun = OverrunStyle.ELLIPSIS
                setOnAction {
                    errorMessage = null
                    field.text = title
                    field.positionCaret(title.length)
                    field.requestFocus()
                }
            }
            chips += title to chip
            chipsFlow.children.add(chip)
        }
        updateSelectedChips()
        refreshMode()
    }

    private fun updateSelectedChips() {
        val current = runCatching { FolderNames.sanitize(field.text) }.getOrDefault("")
        chips.forEach { (title, button) ->
            button.isSelected = title.isNotBlank() && FolderNames.sanitize(title) == current
        }
    }

    private fun updatePreview() {
        if (!editing) return
        val preview = previewRename(model?.path.orEmpty(), field.text)
        previewIcon.iconCode = if (preview.valid) Feather.CHECK else Feather.ALERT_TRIANGLE
        previewBox.styleClass.removeAll("vripper-rename-preview-invalid", "vripper-rename-preview-normalized")
        if (!preview.valid) {
            previewBox.styleClass.add("vripper-rename-preview-invalid")
            previewTitle.text = preview.error ?: "Folder name cannot be empty."
            previewPathLabel.text = ""
            previewPathLabel.isVisible = false
            previewPathLabel.isManaged = false
        } else {
            if (preview.normalized) {
                previewBox.styleClass.add("vripper-rename-preview-normalized")
                previewTitle.text = "Name will be adjusted to a valid folder name"
            } else {
                previewTitle.text = "Valid on Windows, macOS & Linux"
            }
            previewPathLabel.text = preview.destinationPath
            previewPathLabel.isVisible = preview.destinationPath.isNotBlank()
            previewPathLabel.isManaged = previewPathLabel.isVisible
        }
        refreshError()
        refreshAutoRenameState()
    }

    private fun refreshError() {
        val text = errorMessage?.takeIf { it.isNotBlank() }
            ?: if (editing) previewRename(model?.path.orEmpty(), field.text).error else null
        errorLabel.text = text.orEmpty()
        errorLabel.isVisible = !text.isNullOrBlank()
        errorLabel.isManaged = errorLabel.isVisible
    }

    private fun refreshStatus() {
        val text = statusMessage?.takeIf { it.isNotBlank() }
        statusLabel.text = text.orEmpty()
        undoButton.isVisible = undoName != null
        undoButton.isManaged = undoButton.isVisible
        statusRow.isVisible = !text.isNullOrBlank()
        statusRow.isManaged = statusRow.isVisible
    }

    private fun refreshMode() {
        val hasPost = model != null && model!!.id > 0
        headerRow.isVisible = true
        headerRow.isManaged = true
        collapsedRow.isVisible = hasPost && !editing
        collapsedRow.isManaged = collapsedRow.isVisible
        editRow.isVisible = hasPost && editing
        editRow.isManaged = editRow.isVisible
        previewBox.isVisible = hasPost && editing
        previewBox.isManaged = previewBox.isVisible
        chipsRow.isVisible = hasPost && editing && chips.isNotEmpty()
        chipsRow.isManaged = chipsRow.isVisible
        errorLabel.isVisible = errorLabel.text.isNotBlank()
        errorLabel.isManaged = errorLabel.isVisible
        refreshStatus()
        refreshError()
        if (editing) updatePreview()
        refreshAutoRenameState()
    }
}
