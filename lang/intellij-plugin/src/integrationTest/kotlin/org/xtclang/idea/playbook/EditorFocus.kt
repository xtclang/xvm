package org.xtclang.idea.playbook

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.Editor
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.IdeaFrameUI
import com.intellij.driver.sdk.ui.components.common.JEditorUiComponent
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.remote.Component
import com.intellij.driver.sdk.ui.remote.Window
import org.xtclang.idea.playbook.probe.HANG_LIMIT

/** Close transient UI between isolated scenarios, including after an assertion fails. */
fun Driver.dismissPopups() {
    withContext(OnDispatcher.EDT) {
        utility(NativeEventQueue::class).getInstance().getPopupManager().closeAllPopups()
        service<EditorHints>().hideAllHints()
    }
}

/**
 * Runs the action [actionId] on [component], as its key does, once IntelliJ lets it, as [what] names it in messages: in
 * dumb mode, as for a moment when a change on disk is pushed, IntelliJ disables an action that is not dumb aware, or
 * refuses one that starts then as not DumbAware, as X38 and X357 found once each in a full catalog.
 */
internal fun Driver.invokeWhenSmart(
    actionId: String,
    component: Component,
    what: String,
) = awaitUi("$what runs", HANG_LIMIT) {
    runCatching { invokeAction(actionId, component = component) }
        .onFailure { failure -> if (DUMB_REFUSALS.none { failure.message.orEmpty().contains(it) }) throw failure }
        .isSuccess
}

/** How IntelliJ refuses an action that is not dumb aware in dumb mode, in [invokeWhenSmart]: disabled, or as it starts. */
private val DUMB_REFUSALS = listOf("action is disabled", "action is not DumbAware")

/** Locates IntelliJ's popup manager so cleanup can dismiss native popups deterministically. */
@Remote("com.intellij.ide.IdeEventQueue")
interface NativeEventQueue {
    fun getInstance(): NativeEventQueue

    fun getPopupManager(): NativePopupManager
}

/** Dismisses native popups before the next scenario changes editor focus. */
@Remote("com.intellij.ide.IdePopupManager")
interface NativePopupManager {
    fun closeAllPopups(): Boolean
}

/**
 * Closes the modal dialog that a case leaves open, which would hold every later call that waits for the EDT outside
 * it, and answers it by its title and text; null for none. Asked without the EDT's non-modal queue, which it holds.
 */
fun Driver.closeHeldDialog(): String? = utility(HeldDialogProbe::class).close()

/** The probe's handle on a modal dialog that a case leaves open. */
@Remote("org.xtclang.idea.playbook.probe.HeldDialogs", plugin = "org.xtclang.playbook.probe")
interface HeldDialogProbe {
    fun close(): String?
}

/**
 * Native popups require focus; AppIcon activates the window without Driver's title-bar mouse click. The editor is in
 * [frame], the IDE's one window unless a case has opened a second project's.
 */
fun Driver.focusEditor(
    editor: JEditorUiComponent,
    frame: IdeaFrameUI = ideFrame(),
) {
    val window = cast(frame.component, Window::class)
    val nativeEditor = editor.editor
    withContext(OnDispatcher.EDT) {
        if (!window.isFocused()) utility(NativeAppFocus::class).getInstance().activate(window)
    }
    // AppIcon activation is asynchronous. Requesting component focus in that same EDT event
    // can be superseded when the window restores its previous focus owner.
    awaitUi("native IDE window focus", HANG_LIMIT) {
        withContext(OnDispatcher.EDT) { window.isFocused() }
    }
    withContext(OnDispatcher.EDT) {
        utility(NativeEditorUi::class).focusEditor(nativeEditor)
    }
    awaitUi(
        "native editor focus",
        HANG_LIMIT,
        errorMessage = {
            withContext(OnDispatcher.EDT) {
                utility(NativeEditorUi::class).focusState(nativeEditor)
            }
        },
    ) {
        withContext(OnDispatcher.EDT) {
            window.isFocused() && utility(NativeEditorUi::class).isEditorActive(nativeEditor)
        }
    }
}

/**
 * Restore application focus without replaying the action that opened a dialog or applied an edit.
 */
internal fun Driver.restorePopupFocus(editor: Editor): Boolean {
    // TODO LSP4IJ: UP20 (IntelliJ Driver) captures modality before posting its EDT call.
    // A dialog can open between those steps. Use the probe's bounded Swing dispatch until
    // Driver makes observation/focus calls safe across a modal transition.
    fun focused() = withContext(OnDispatcher.DEFAULT) { utility(NativeEditorUi::class).hasFocus(editor) }
    if (focused()) return false
    withContext(OnDispatcher.DEFAULT) {
        utility(NativeEditorUi::class).popupFocus(editor, true)
    }
    try {
        awaitUi(
            "restored native IDE focus",
            HANG_LIMIT,
            errorMessage = {
                withContext(OnDispatcher.DEFAULT) { utility(NativeEditorUi::class).focusState(editor) }
            },
        ) {
            focused()
        }
    } finally {
        withContext(OnDispatcher.DEFAULT) {
            utility(NativeEditorUi::class).popupFocus(editor, false)
        }
    }
    println("IntelliJ playbook: restored IDE focus without pointer input")
    return true
}

/** Only the unapplied popup inspection can be reopened; callers accept edits after the wait. */
internal class PopupInspection(
    private val driver: Driver,
    private val editor: JEditorUiComponent,
    private val reopen: () -> Unit,
) {
    private val document = driver.cast(editor.document, DocumentVersion::class)
    private val stamp = document.getModificationStamp()
    private val originalText = editor.text
    private val nativeEditor = editor.editor
    private val caretOffset = driver.withContext(OnDispatcher.EDT) { nativeEditor.getCaretModel().getOffset() }

    // IntelliJ drops an editor hint shown while another application is active, and the popup's
    // controller never shows it again. A switch away and back between two polls leaves no focus
    // loss to observe, so the IDE's own deactivations count as focus loss too.
    private var deactivations = deactivations()

    fun recover() {
        val deactivated = deactivations() != deactivations
        if (driver.restorePopupFocus(nativeEditor) || deactivated) {
            deactivations = deactivations()
            reopenUnapplied()
            println("IntelliJ playbook: reopened an unapplied popup after focus loss")
        }
    }

    private fun deactivations(): Int = driver.withContext(OnDispatcher.DEFAULT) { driver.utility(NativeEditorUi::class).deactivations() }

    /** A cold intention request may populate its cache without opening a menu. */
    fun reopenUnapplied() {
        check(document.getModificationStamp() == stamp) {
            "Source changed during popup inspection; refusing to replay an action. " +
                "Before: ${originalText.take(300)}; now: ${editor.text.take(300)}"
        }
        driver.withContext(OnDispatcher.EDT) {
            driver.utility(NativeEditorUi::class).closeCompletion(nativeEditor)
        }
        driver.dismissPopups()
        driver.focusEditor(editor)
        // Focusing another component can move the caret without changing the source. Reopen
        // this unapplied query at its captured position, never at an unrelated click location.
        driver.withContext(OnDispatcher.EDT) { nativeEditor.getCaretModel().moveToOffset(caretOffset) }
        reopen()
    }
}

internal fun JEditorUiComponent.scrollToCaretNow() {
    val nativeEditor = editor
    driver.withContext(OnDispatcher.EDT) {
        driver.utility(NativeEditorUi::class).scrollToCaret(nativeEditor)
    }
}

/** Uses the IDE-side focus probe to activate the intended editor. */
@Remote("org.xtclang.idea.playbook.probe.EditorUi", plugin = "org.xtclang.playbook.probe")
internal interface NativeEditorUi {
    fun focusEditor(editor: Editor)

    fun isEditorActive(editor: Editor): Boolean

    fun focusState(editor: Editor): String

    fun renameState(editor: Editor): String

    fun renameAvailable(editor: Editor): Boolean

    fun inlayTooltips(editor: Editor): String

    fun reformatRanges(
        editor: Editor,
        ranges: String,
    )

    fun goToSymbol(
        project: Project,
        query: String,
        container: String,
        nonProject: Boolean,
    ): String

    fun interruptFocus(): Window

    fun closeCompletion(editor: Editor)

    fun hasFocus(editor: Editor): Boolean

    fun deactivations(): Int

    fun popupFocus(
        editor: Editor,
        restoring: Boolean,
    )

    fun scrollToCaret(editor: Editor)
}

/** Requests native application focus before keyboard-driven editor actions. */
@Remote("com.intellij.ui.AppIcon")
interface NativeAppFocus {
    fun getInstance(): NativeAppFocus

    fun requestFocus(window: Window)

    fun requestFocus()
}

private fun NativeAppFocus.activate(window: Window) {
    requestFocus(window)
    // On macOS the window overload uses requestForeground(false). The application overload
    // uses true, which also restores the IDE when another application owns desktop focus.
    requestFocus()
}
