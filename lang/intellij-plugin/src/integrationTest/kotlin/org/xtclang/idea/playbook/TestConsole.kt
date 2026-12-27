package org.xtclang.idea.playbook

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.Editor
import com.intellij.driver.sdk.singleProject
import org.xtclang.idea.playbook.probe.HANG_LIMIT

/**
 * The test console of a case's module: its test icons and results, as IntelliJ's console has them by each test's
 * `xunit://<module>/<selector>` location, from the IDE-side [TestRunProbe].
 */
internal class TestConsole(
    private val workspace: ParityWorkspace,
) {
    val project = with(workspace.driver) { singleProject() }
    val tests = with(workspace.driver) { utility(TestRunProbe::class) }

    /** A test item's location, by its ID as VS Code's has it, the module and the selector. */
    fun location(id: String) = "xunit://$id"

    fun results(): JsonObject = JsonParser.parseString(tests.results()).asJsonObject

    /** The result of the test [id], or none yet. */
    fun result(id: String): JsonObject? = results().getAsJsonObject(location(id))

    /**
     * Waits until the gutter icons of the tests and containers [colors] names by their IDs, the module's own ending in a
     * `/`, are each of its color: `green` once it passed, `red` once it failed, and `plain` without either.
     */
    fun icons(
        editor: Editor,
        colors: Map<String, String>,
        what: String,
    ) {
        val expected =
            colors.map { (id, color) ->
                (if (id.endsWith('/')) "Tests of ${id.dropLast(1)}" else "Test ${id.substringAfter('/')}") + "=$color"
            }

        fun shown() = with(workspace.driver) { withContext(OnDispatcher.EDT) { tests.iconColors(editor) } }
        awaitUi(what, HANG_LIMIT, errorMessage = { "$it, not $expected" }, getter = ::shown) { it.containsAll(expected) }
    }

    /** Starts Run of the gutter icon with [tooltip] in [document]'s editor, once it shows. */
    fun run(
        document: ParityWorkspace.Document,
        tooltip: String,
    ) {
        val editor = document.editor.editor
        awaitUi("the test icon $tooltip", HANG_LIMIT) {
            with(workspace.driver) { withContext(OnDispatcher.EDT) { tests.icons(editor) } }.any { it.startsWith("$tooltip@") }
        }
        with(workspace.driver) { withContext(OnDispatcher.EDT) { tests.start(editor, tooltip, false) } }
    }

    /** Waits until every test run has ended, its process and its console's tree of tests. */
    fun runsEnded(what: String) =
        awaitUi(what, HANG_LIMIT, errorMessage = { results().toString() }) {
            with(workspace.driver) { withContext(OnDispatcher.EDT) { tests.testRunsEnded(project) } }
        }

    /** Waits until each of [ids] has a result other than running, and answers them. */
    fun ended(
        ids: List<String>,
        what: String,
    ): List<JsonObject> =
        awaitUi(
            what,
            HANG_LIMIT,
            errorMessage = { results().toString() },
            getter = { ids.map(::result) },
            checker = { all -> all.all { it != null && it.string("state") != "running" } },
        ).map { checkNotNull(it) }
}
