package org.xtclang.idea.playbook

import com.google.gson.JsonArray
import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.JEditorUiComponent
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.xtclang.idea.playbook.probe.HANG_LIMIT
import java.nio.file.Path

/** Shared generation data, native intention selection and the editor's own Undo/Redo. */
fun Driver.memberActions(
    data: SharedScenarios.Scenario,
    editor: JEditorUiComponent,
    diagnostics: (JEditorUiComponent, Boolean) -> Unit,
) {
    data.rows("variants").forEach { variant ->
        val original = variant["source"].asString
        val expected = variant["expected"].asString
        val title = variant["title"].asString
        val broken = variant["initiallyValid"]?.asBoolean == false
        editor.text = original
        diagnostics(editor, broken)
        val at = editor.text.indexOf(data.text("anchor"))
        val position = mapOf("line" to 0, "character" to at)

        fun actions() = codeActions(editor, position, position)
        if (title.isEmpty()) {
            val actions =
                awaitUiNotNull("member refusal response", HANG_LIMIT) {
                    try {
                        actions()
                    } catch (failure: ClientRequestFailure) {
                        if (failure.code !in
                            setOf(ResponseErrorCode.RequestCancelled.value, ResponseErrorCode.ContentModified.value)
                        ) {
                            throw failure
                        }
                        null
                    }
                }
            check(
                actions.none {
                    val label = it.asJsonObject["title"].asString
                    (label.startsWith("Implement ") || label.startsWith("Override ")) &&
                        label.contains(" ${data.text("refusalMember")}(")
                },
            )
            check(editor.text == original)
        } else {
            // Let the native intention own its request. A separate protocol probe can supersede
            // that request and leave the native client holding its canceled result.
            val refusals = quickFix(editor, at, title)
            awaitApplied("generated member matches shared source", refusals::first) {
                editor.text == expected
            }
            diagnostics(editor, false)
            listOf("\$Undo" to original, "\$Redo" to expected, "\$Undo" to original).forEach { (action, text) ->
                focusEditor(editor)
                invokeAction(action, now = false, component = editor.component)
                awaitUi("$action restores the shared member source", HANG_LIMIT) {
                    editor.text == text
                }
                diagnostics(editor, broken && text == original)
            }
        }
    }
}

/**
 * The code actions that the language server offers from [start] to [end] in [editor]'s file, with no diagnostics. A
 * change of the graph as the query runs, such as the didOpen that LSP4IJ sends again for an earlier case's file when an
 * editor of it is made, retires the analysis that the query reads: the server then answers that the content changed
 * (ContentModified), and the query, which changes nothing, is asked again, as LSP4IJ asks its own again.
 */
internal fun Driver.codeActions(
    editor: JEditorUiComponent,
    start: Map<String, Int>,
    end: Map<String, Int>,
): JsonArray {
    val uri = Path.of(editor.editor.getVirtualFile().getPath()).toUri().toString()
    return awaitUiNotNull("the code actions of $uri", HANG_LIMIT) {
        try {
            ClientProtocol(this)
                .query(
                    "textDocument/codeAction",
                    mapOf(
                        "textDocument" to mapOf("uri" to uri),
                        "range" to mapOf("start" to start, "end" to end),
                        "context" to mapOf("diagnostics" to emptyList<Any>()),
                    ),
                ).asJsonArray
        } catch (failure: ClientRequestFailure) {
            if (failure.code != ResponseErrorCode.ContentModified.value) throw failure
            null
        }
    }
}
