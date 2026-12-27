package org.xtclang.idea.playbook

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.LockSemantics
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.FileEditorManager
import com.intellij.driver.sdk.invokeGlobalBackendAction
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.ui
import org.xtclang.idea.playbook.probe.HANG_LIMIT
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

internal fun ParityScenarios.typeMoveCases() {
    listOf(
        "X161",
        "X162",
        "X163",
        "X169",
        "X170",
        "X171",
        "X172",
        "X173",
        "X174",
        "X175",
        "X176",
        "X216",
        "X217",
        "X218",
        "X219",
        "X302",
        "X335",
    ).forEach { id ->
        case(id) { data ->
            val files = data["files"].rows()
            files.forEach { write(it.string("file"), it.string("source")) }
            data["directories"]?.asJsonArray?.forEach { Files.createDirectories(directory.resolve(it.asString)) }
            // a case with no graph of its own moves in the graph that the server discovers in its folder
            val discovered = !data.has("modules")
            if (discovered) discover() else configure(data["modules"])
            val document = open(data.string("root"))
            clean(document)
            // X335 moves with the moved files open in editors, as VS Code's case moves them with refactoring auto-save off:
            // the move's edits of a moved file go to its editor's document, at its new place
            if (data["explorerMove"]?.asBoolean == true) {
                files.filter { it.string("file") != it.string("destination") }.map { it.string("file") }.forEach { file ->
                    if (file.endsWith(".x")) {
                        open(file)
                    } else {
                        with(driver) {
                            withContext(OnDispatcher.EDT) {
                                utility(ProjectLifecycle::class).show(singleProject(), directory.resolve(file).toString())
                            }
                        }
                    }
                }
            }
            if (data.has("consumer")) {
                with(driver) {
                    withContext(OnDispatcher.EDT) {
                        check(
                            service<FileEditorManager>(singleProject()).getAllEditors().none {
                                it.getFile().getPath() == directory.resolve(data.string("consumer")).toString()
                            },
                        )
                    }
                }
            }
            val moves =
                if (data.has("moves")) {
                    data["moves"].rows().map { it.string("from") to it.string("to") }
                } else {
                    listOf(data.string("from") to data.string("to"))
                }
            if (data["refused"]?.asBoolean == true) {
                val protocol = ClientProtocol(driver)
                val beforeGraph = driver.utility(CompilerSettingsPage::class).content(driver.singleProject())
                val proposal =
                    protocol.query(
                        "xtc/renameFiles",
                        mapOf(
                            "files" to
                                moves.map { (from, to) ->
                                    mapOf(
                                        "oldUri" to directory.resolve(from).toUri().toString(),
                                        "newUri" to directory.resolve(to).toUri().toString(),
                                    )
                                },
                        ),
                    )
                check(proposal.isJsonNull) { "A colliding member must reject the entire proposal" }
                files.forEach { check(Files.readString(directory.resolve(it.string("file"))) == it.string("source")) }
                moves.forEach { (_, to) -> check(!Files.exists(directory.resolve(to))) }
                check(driver.utility(CompilerSettingsPage::class).content(driver.singleProject()) == beforeGraph)
                clean(document)
                return@case
            }
            val target = directory.resolve(data.string("destination"))
            refresh(target)
            with(driver) {
                if (data.has("outsideUses")) dismissServerMessages()
                val refusals = IdeRefusals(this)
                withContext(OnDispatcher.EDT) {
                    utility(FileTreeOperations::class).move(
                        singleProject(),
                        moves.map { directory.resolve(it.first).toString() },
                        target.toString(),
                    )
                }
                val dialog = ui.dialog(title = "Move Ecstasy Sources")
                awaitUi("source Move dialog", HANG_LIMIT) { dialog.present() }
                if (data.has("newName")) {
                    val field = cast(dialog.x { byAccessibleName("New name") }.component, MoveNameField::class)
                    withContext(OnDispatcher.EDT) { field.setText(data.string("newName")) }
                }
                withContext(OnDispatcher.EDT) { cast(dialog.button("Refactor").component, NativeButton::class).doClick() }

                // a file that the move doesn't edit has no expected text of its own: it keeps its source
                fun expected(
                    file: JsonObject,
                    moved: Boolean,
                ) = file[if (moved) "expected" else "source"]?.asString ?: file.string("source")

                // each file that is not yet as the move, or its Undo, leaves it, with what it waits for
                fun pending(moved: Boolean): List<String> =
                    files.mapNotNull { file ->
                        val path = directory.resolve(file.string(if (moved) "destination" else "file"))
                        val left = directory.resolve(file.string(if (moved) "file" else "destination"))
                        val expected = expected(file, moved)
                        val source = path.toString().endsWith(".x")
                        // IntelliJ normalizes document buffers to LF; closed files below still assert exact disk
                        // bytes, including CRLF.
                        val text = if (source && Files.exists(path)) documentText(path) else null
                        when {
                            !Files.exists(path) -> "${directory.relativize(path)} is not there"

                            source && text == null -> "IntelliJ has no document of ${directory.relativize(path)}"

                            source && text != expected.replace("\r\n", "\n").replace('\r', '\n') ->
                                "IntelliJ's document of ${directory.relativize(path)} differs"

                            !source && Files.readString(path) != expected -> "${directory.relativize(path)} differs"

                            file.string("file") != file.string("destination") && Files.exists(left) ->
                                "${directory.relativize(left)} is still there"

                            else -> null
                        }
                    }

                // where the disk and IntelliJ have the files, and what the editors show: after a move, IntelliJ can find a
                // file at its new place while the file itself, and so its editor, reports the old one (#1206)
                fun places(): String {
                    val paths = files.flatMap { listOf(it.string("file"), it.string("destination")) }.distinct()
                    val known = paths.filter { utility(ParityFiles::class).getInstance().findFileByPath("$directory/$it") != null }
                    val editors =
                        withContext(OnDispatcher.EDT) {
                            service<FileEditorManager>(singleProject()).getAllEditors().map { it.getFile().getPath() }
                        }
                    return "on disk ${paths.filter { Files.exists(directory.resolve(it)) }}, in IntelliJ $known, " +
                        "in editors ${editors.map { it.removePrefix("$directory/") }}"
                }

                // TODO INTELLIJ: UP116 — a thread that reads a path while IntelliJ moves a folder can leave the folder with
                // its old parent for good: IntelliJ then finds a file at its new place, and the file reports the one it left
                fun checkPaths(moved: Boolean) =
                    files.map { it.string("file") to it.string("destination") }.filter { (from, to) -> from != to }.forEach { (from, to) ->
                        val (left, place) = if (moved) from to to else to to from
                        // the read action waits for a move that is being applied, during which the old path is no bug
                        val found =
                            withContext(OnDispatcher.EDT, semantics = LockSemantics.READ_ACTION) {
                                utility(ParityFiles::class).getInstance().findFileByPath("$directory/$place")
                            }
                        val reported = found?.getPath()
                        if (reported == "$directory/$left") {
                            throw KnownHostFailure("UP116", "IntelliJ finds $place, which reports the path it was moved from, $left")
                        }
                    }

                fun verify(moved: Boolean) {
                    val what = "source Move ${if (moved) "applied" else "undone"}"
                    awaitApplied(what, refusals::first, { "Failed: $what: ${pending(moved).joinToString("; ")}" }) {
                        // looked at in each round, as the refresh that closes the editor hides why
                        pending(moved).also { checkPaths(moved) }.isEmpty()
                    }
                    val openPaths =
                        withContext(OnDispatcher.EDT) {
                            service<FileEditorManager>(singleProject()).getAllEditors().map { it.getFile().getPath() }.toSet()
                        }
                    files.forEach { file ->
                        val path = directory.resolve(file.string(if (moved) "destination" else "file"))
                        if (path.toString() !in openPaths) {
                            awaitSaved(path, expected(file, moved))
                        }
                    }
                    if (data.has("afterModules")) {
                        val content = requireNotNull(utility(CompilerSettingsPage::class).content(singleProject()))
                        val modules =
                            JsonParser
                                .parseString(content)
                                .asJsonObject["xtc"]
                                .asJsonObject["compiler"]
                                .asJsonObject["sourceModules"]

                        fun graph(
                            value: JsonElement,
                            relative: Boolean,
                        ) = value.rows().associate { module ->
                            fun path(value: String) =
                                if (relative) directory.resolve(value).normalize() else Path.of(URI(value)).normalize()
                            module.string("name") to
                                Triple(
                                    path(module.string("uri")),
                                    module.strings("dependencies").toSet(),
                                    module["resourceRoots"]?.takeUnless { it.isJsonNull }?.asJsonArray?.map { path(it.asString) },
                                )
                        }
                        val expected = graph(data[if (moved) "afterModules" else "modules"], true)
                        check(graph(modules, false) == expected) {
                            "Persisted graph differs after Move/Undo/Redo"
                        }
                        clean(open(data.string(if (moved) "afterRoot" else "root")))
                        clean(open(data.string("consumer")))
                    } else {
                        clean(document)
                        if (discovered) clean(open(data.string("consumer")))
                    }
                }

                fun verified(moved: Boolean) =
                    try {
                        verify(moved)
                    } catch (known: KnownHostFailure) {
                        throw known
                    } catch (failure: Throwable) {
                        runCatching { failure.addSuppressed(IllegalStateException(places())) }.onFailure(failure::addSuppressed)
                        throw failure
                    }
                verified(true)
                // the server's message on modules outside the workspace, which it shows as it answers the move, and
                // LSP4IJ as a notification
                data["outsideUses"]?.let { value ->
                    val message =
                        "Ecstasy: ${value.asString}. To include them, use Add consumers from folders in " +
                            "Settings | Languages & Frameworks | Ecstasy | Compiler."
                    awaitUi("the message on modules outside the workspace", HANG_LIMIT) { message in serverMessages() }
                }
                listOf("\$Undo" to false, "\$Redo" to true).forEach { (action, moved) ->
                    awaitUi("project $action is available") {
                        withContext(OnDispatcher.EDT) {
                            utility(FileTreeOperations::class).globalHistoryAvailable(singleProject(), moved)
                        }
                    }
                    invokeGlobalBackendAction(action, project = singleProject(), now = false)
                    awaitUi("$action restores the source path", HANG_LIMIT) {
                        answerUndoQuestion(if (moved) "Redo" else "Undo")
                        Files.exists(directory.resolve(data.string("to"))) == moved
                    }
                    verified(moved)
                }
                if (data.has("afterModules")) {
                    // Directory Move/Undo/Redo must retire the old synchronizer as well as move
                    // files/settings. A later unsaved edit must reach the current URI exactly once.
                    val moved = open(data.string("afterRoot"))
                    val source = moved.text
                    replace(moved, source.replaceFirst("{", "{\n    Int relocationProbe = missingRelocationValue;"))
                    errors(moved)
                    replace(moved, source)
                    clean(moved)
                }
            }
        }
    }
}

/** Enters the target name in the native move dialog. */
@Remote("javax.swing.JTextField")
private interface MoveNameField {
    fun setText(text: String)
}
