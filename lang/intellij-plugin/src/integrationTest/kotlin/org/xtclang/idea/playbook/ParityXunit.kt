package org.xtclang.idea.playbook

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.driver.model.OnDispatcher
import org.xtclang.idea.playbook.probe.HANG_LIMIT
import java.nio.file.Files

/**
 * X348 in Gradle mode, which runs every project's testXtc in one build: here a build that records what it is asked to
 * run and prints xunit's events of the [modules]' tests, as such a build's `json` report does, each event's ID naming its
 * module. Without an imported model, which names each module's project, the build runs the bare testXtc and its console
 * has no Rerun Failed Tests; with one, each project's testXtc, and Rerun Failed Tests reruns the failed test in its own
 * module's project only.
 */
private fun ParityWorkspace.gradleTests(
    data: JsonObject,
    modules: List<JsonObject>,
    console: TestConsole,
) {
    val rootFiles = listOf("gradleFile", "invocations", "events").map { projectRoot.resolve(data.string(it)) }
    rootFiles.forEach { check(!Files.exists(it)) { "X348 needs a project root without $it" } }
    // Gradle's project cache, which holds the imported model, as X129's
    val cache = projectRoot.resolve(".gradle")
    val report = cache.resolve(data.string("model"))
    check(!Files.exists(report)) { "X348 needs a project root without $report" }
    val made = !Files.exists(cache)
    val invocations = projectRoot.resolve(data.string("invocations"))

    fun calls() = if (Files.exists(invocations)) Files.readAllLines(invocations).filter { it.isNotBlank() } else emptyList()

    fun projects() = JsonParser.parseString(console.tests.gradleProjects(console.project))

    val passed = data.strings("passed")
    val failed = data.string("failed")
    val runAll = data.string("runAll")
    val execution = with(driver) { utility(EmbeddedExecutionProbe::class) }
    val previous = mode(execution, console.project, "GRADLE")
    try {
        Files.writeString(projectRoot.resolve(data.string("gradleFile")), data.string("gradleSource"))
        Files.writeString(projectRoot.resolve(data.string("events")), xunitEvents(passed, listOf(failed), data.string("failure")))

        // without an imported model: the bare testXtc, every project's, and no project to send a rerun to
        awaitUi("no Gradle projects without a model", HANG_LIMIT, errorMessage = { projects().toString() }) {
            projects() == JsonObject()
        }
        console.tests.reset(console.project)
        console.tests.runAllTests(console.project)
        val bare = console.ended(passed + failed, "the Gradle build reports every module's tests")
        console.runsEnded("the Gradle build ends")
        check(bare.map { it.string("state") } == passed.map { "passed" } + "failed") { "The Gradle build: ${console.results()}" }
        check(calls() == listOf(data.string("gradleRun"))) { "Run 'All Ecstasy Tests' in Gradle mode: ${calls()}" }
        check(!with(driver) { withContext(OnDispatcher.EDT) { console.tests.rerunFailedOffered(console.project, runAll) } }) {
            "Without a model, the Gradle build has no Rerun Failed Tests"
        }

        // the model that an import writes, whose source sets name each module's project, which the plugin gives the
        // language server once no explicit modules replace it, as it reads the modules from it
        val paths = data.getAsJsonObject("projects")
        Files.createDirectories(report.parent)
        Files.writeString(report, Gson().toJson(model(modules, paths)))
        configure(null)
        awaitUi("the model's Gradle projects", HANG_LIMIT, errorMessage = { projects().toString() }) { projects() == paths }
        console.tests.reset(console.project)
        console.tests.runAllTests(console.project)
        val built = console.ended(passed + failed, "each project's testXtc reports its module's tests")
        console.runsEnded("the projects' build ends")
        check(built.map { it.string("state") } == passed.map { "passed" } + "failed") { "The projects' build: ${console.results()}" }
        check(calls().drop(1) == listOf(data.string("gradleProjectsRun"))) { "Each project's testXtc: ${calls()}" }

        // Rerun Failed Tests: the failed test's module's project only, with its module and the test
        console.tests.reset(console.project)
        console.tests.rerunFailed(console.project, runAll)
        awaitUi("Rerun Failed Tests runs Gradle", HANG_LIMIT, errorMessage = { calls().toString() }) { calls().size == 3 }
        console.runsEnded("the rerun's build ends")
        check(calls().last() == data.string("gradleRerun")) { "Rerun Failed Tests in Gradle mode: ${calls()}" }
    } finally {
        mode(execution, console.project, previous)
        rootFiles.forEach(Files::deleteIfExists)
        Files.deleteIfExists(report)
        if (made) cache.toFile().deleteRecursively()
        configure(emptyList())
    }
}

/**
 * The model that a Gradle import writes of [modules], `lsp-model.json`: each module the test source set of its own
 * project, whose path in the build tree [paths] gives by the module's name.
 */
private fun ParityWorkspace.model(
    modules: List<JsonObject>,
    paths: JsonObject,
): Map<String, Any> =
    mapOf(
        "schemaVersion" to 1,
        "sourceSets" to
            modules.map { module ->
                val path = paths.string(module.string("module"))
                val file = uri(module.string("file"))
                mapOf(
                    "projectId" to "${directory.toUri()}#$path",
                    "projectPath" to path,
                    "projectDirectory" to directory.toUri().toString(),
                    "buildFile" to directory.resolve("build.gradle.kts").toUri().toString(),
                    "sourceSet" to "test",
                    "sourceRoots" to listOf(directory.toUri().toString()),
                    "sourceFiles" to listOf(file),
                    "moduleRoots" to listOf(file),
                    "resourceSourceRoots" to emptyList<String>(),
                    "resourceRoots" to emptyList<String>(),
                    "resourceTask" to "$path:processTestXtcResources",
                    "projectDependencies" to emptyList<String>(),
                    "modulePath" to emptyList<String>(),
                    "buildTreePath" to path,
                )
            },
    )

/**
 * xunit's events of the tests [passed] and [failed], by their IDs as VS Code's, `<module>/<selector>`, each a line as a
 * Gradle build's `json` report prints them, with IDs as xunit's `UniqueId.path`, which start with the module's name;
 * each failed test fails with [failure].
 */
private fun xunitEvents(
    passed: List<String>,
    failed: List<String>,
    failure: String,
): String {
    val tests = passed.map { it to "passed" } + failed.map { it to "failed" }
    val events =
        listOf(mapOf("event" to "run", "version" to 1)) +
            tests.groupBy { it.first.substringBefore('/') }.flatMap { (module, results) ->
                val root = "$module:"
                val started = mapOf("event" to "started", "id" to root, "name" to module, "selector" to "", "container" to true)
                listOf(started) +
                    results.flatMap { (id, status) ->
                        val selector = id.substringAfter('/')
                        val test = "$module:void $selector()"
                        listOf(
                            mapOf("event" to "started", "id" to test, "parent" to root, "name" to selector, "selector" to selector),
                            mapOf("event" to "finished", "id" to test, "status" to status) +
                                if (status == "failed") mapOf("message" to failure) else emptyMap(),
                        )
                    } +
                    mapOf("event" to "finished", "id" to root, "status" to "passed")
            }
    return events.joinToString("") { "##xunit ${Gson().toJson(it)}\n" }
}

/** Opens the case's module, configured as the workspace's, with its test console, which has no results yet. */
private fun ParityWorkspace.moduleConsole(data: JsonObject): Pair<ParityWorkspace.Document, TestConsole> {
    val document = openModule(data)
    val console = TestConsole(this)
    console.tests.reset(console.project)
    return document to console
}

/** The state and message of a result, for a check's message. */
private fun JsonObject.shown() = "${string("state")}: ${get("message")?.asString}"

/**
 * X342-X349: xunit tests stopped partway, added while the project is open, thrown, skipped, rerun when they failed, at
 * their sources, in several modules, run with Run 'All Ecstasy Tests' and rerun when they failed, and run by the xtc
 * command line, in IntelliJ's test console.
 */
internal fun ParityScenarios.xunitCases() {
    case("X342") { data ->
        val (document, console) = moduleConsole(data)
        console.run(document, data.string("runAll"))
        val tests = data.strings("tests")

        fun state(id: String) = console.result(id)?.string("state")

        // xunit runs the module's tests one at a time, in an order of its own: whichever is first passes, and the next waits
        awaitUi("a test passes and the next one waits", HANG_LIMIT, errorMessage = { console.results().toString() }) {
            tests.any { state(it) == "passed" } && tests.any { state(it) == "running" }
        }
        val passed = tests.single { state(it) == "passed" }
        val waiting = tests.single { state(it) == "running" }
        val other = (tests - passed - waiting).single()
        val icons = mapOf(passed to "green", waiting to "plain", other to "plain", data.strings("items").first() to "plain")
        console.icons(document.editor.editor, icons, "the passed test's icon is green while the next test runs")
        check(state(waiting) == "running") { "the run goes on: ${console.results()}" }

        console.tests.stop(console.project, data.string("runAll"))
        awaitUi("the stopped run ends its tests", HANG_LIMIT, errorMessage = { console.results().toString() }) {
            state(waiting) == "terminated"
        }
        check(state(passed) == "passed" && state(other).let { it == null || it == "not run" }) { "$passed, $other: ${console.results()}" }
        console.runsEnded("the stopped run ends")
        awaitUi("no program of the stopped run is left", HANG_LIMIT) {
            protocol.status()["embeddedRuns"]?.asInt == 0
        }
        // run alone, the test that waited is its run's first and passes; its icon shows that after what the stop left
        console.tests.reset(console.project)
        console.run(document, "Test ${waiting.substringAfter('/')}")
        val (alone) = console.ended(listOf(waiting), "the test that waited runs alone")
        check(alone.string("state") == "passed") { "$waiting alone: ${alone.shown()}" }
        console.icons(document.editor.editor, icons + (waiting to "green"), "the stopped run left the other icons as they were")
        closeEditor(document)
    }

    case("X343") { data ->
        val (document, console) = moduleConsole(data)
        val after = data.string("after")
        val text = data.string("source").replace(after, after + data.string("added"))
        replace(document, text)
        save(document)
        // the gutter shows the added test's icon, from the server's analysis of the edit, with no restart
        console.run(document, data.string("runIcon"))
        val (added) = console.ended(listOf(data.string("addedItem")), "the added test runs")
        check(added.string("state") == "passed") { "second: ${added.shown()}" }
        console.runsEnded("the added test's run ends")
        check(console.results().keySet() == setOf(console.location(data.string("addedItem")))) { "It runs alone: ${console.results()}" }
        closeEditor(document)
    }

    case("X344") { data ->
        val (document, console) = moduleConsole(data)
        console.run(document, data.string("runAll"))
        val (failed, errored) = console.ended(listOf(data.string("failed"), data.string("errored")), "Run reports both tests")
        check(failed.string("state") == "failed" && data.string("failure") in failed.string("message")) { "fails: ${failed.shown()}" }
        check(errored.string("state") == "error" && data.string("error") in errored.string("message")) {
            "A test that throws is an error, apart from a failure: ${errored.shown()}"
        }
        closeEditor(document)
    }

    case("X345") { data ->
        val (document, console) = moduleConsole(data)
        console.run(document, data.string("runAll"))
        val (passed, disabled, precondition) =
            console.ended(listOf(data.string("passed"), data.string("disabled"), data.string("precondition")), "Run reports every test")
        check(passed.string("state") == "passed") { "runs: ${passed.shown()}" }
        check(
            disabled.string("state") == "ignored" && data.string("disabledReason") in disabled.string("message"),
        ) { "later: ${disabled.shown()}" }
        check(precondition.string("state") == "ignored" && data.string("preconditionReason") in precondition.string("message")) {
            "assumes: ${precondition.shown()}"
        }
        closeEditor(document)
    }

    case("X346") { data ->
        val (document, console) = moduleConsole(data)
        val passed = data.strings("passed")
        val failed = data.strings("failed")
        console.run(document, data.string("runAll"))
        val first = console.ended(passed + failed, "Run reports every test")
        check(first.map { it.string("state") } == passed.map { "passed" } + failed.map { "failed" }) { "The run: ${console.results()}" }
        // the module and the class of a test that failed are red with it
        val red = data.strings("items").filter { it !in passed }
        console.icons(document.editor.editor, passed.associateWith { "green" } + red.associateWith { "red" }, "the run's icons")
        console.runsEnded("the run ends")
        console.tests.reset(console.project)
        console.tests.rerunFailed(console.project, data.string("runAll"))
        val rerun = console.ended(failed, "Rerun Failed Tests reports the failed tests")
        console.runsEnded("Rerun Failed Tests ends")
        check(rerun.all { it.string("state") == "failed" }) { "The rerun: ${console.results()}" }
        check(
            console.results().keySet() == failed.map(console::location).toSet(),
        ) { "The rerun runs only the failed tests: ${console.results()}" }
        closeEditor(document)
    }

    case("X347") { data ->
        val (document, console) = moduleConsole(data)
        console.run(document, data.string("runAll"))
        val tests = data.getAsJsonObject("tests").entrySet().associate { (id, line) -> id to line.asInt }
        val ran = console.ended(tests.keys.toList(), "Run reports every test")
        tests.entries.zip(ran).forEach { (test, result) ->
            // the console goes to the test's declaration, the line of its name
            check(result.int("line") == test.value - 1 && result.string("file").endsWith(data.string("file"))) { "${test.key}: $result" }
        }
        val deep = checkNotNull(console.result(data.string("failed")))
        check(deep.string("state") == "failed" && data.string("failure") in deep.string("message")) { "deep: ${deep.shown()}" }
        closeEditor(document)
    }

    case("X348") { data ->
        val modules = data.getAsJsonArray("modules").map { it.asJsonObject }
        val documents = modules.map { open(it.string("file"), it.string("source")) }
        configure(modules.map { SharedScenarios.SourceModule(it.string("module"), uri(it.string("file")), emptyList()) })
        documents.forEach(::clean)
        // Run 'All Ecstasy Tests' runs each module's tests in turn into one console, whose locations name each test's module
        val console = TestConsole(this)
        val passed = data.strings("passed")
        val failed = data.string("failed")
        console.tests.reset(console.project)
        console.tests.runAllTests(console.project)
        val reports = console.ended(passed + failed, "every module's tests run")
        check(reports.dropLast(1).all { it.string("state") == "passed" }) { "The runs: ${console.results()}" }
        check(reports.last().string("state") == "failed" && data.string("failure") in reports.last().string("message")) {
            "three: ${reports.last().shown()}"
        }
        // each test goes to its own module's source, though both modules have a three
        (passed + failed).zip(reports).forEach { (id, report) ->
            val file = modules.single { it.string("module") == id.substringBefore('/') }.string("file")
            check(
                report
                    .get("file")
                    ?.asString
                    .orEmpty()
                    .endsWith("/$file"),
            ) { "$id goes to $report" }
        }
        console.runsEnded("Run 'All Ecstasy Tests' ends")
        // its Rerun Failed Tests runs only the failed test, in its own module, and not the other module's of its name
        console.tests.reset(console.project)
        console.tests.rerunFailed(console.project, data.string("runAll"))
        val (rerun) = console.ended(listOf(failed), "Rerun Failed Tests reports the failed test")
        console.runsEnded("Rerun Failed Tests ends")
        check(rerun.string("state") == "failed" && data.string("failure") in rerun.string("message")) { "The rerun: ${rerun.shown()}" }
        check(console.results().keySet() == setOf(console.location(failed))) {
            "The rerun runs only the failed test, of its module: ${console.results()}"
        }
        // each module's icons are of its own tests, though both have a three
        modules.zip(documents).forEach { (module, document) ->
            val own = "${module.string("module")}/"
            val colors = (passed.associateWith { "green" } + (failed to "red")).filterKeys { it.startsWith(own) }
            val all = if ("red" in colors.values) "red" else "green"
            console.icons(document.editor.editor, colors + (own to all), "$own has the icons of its own tests")
        }
        gradleTests(data, modules, console)
        documents.forEach(::closeEditor)
    }

    case("X349") { data ->
        val module = data.string("module")
        val file = projectRoot.resolve(data.string("file"))
        val compiled = data.strings("compiled").map(projectRoot::resolve)
        compiled.plusElement(file).forEach { check(!Files.exists(it)) { "X349 needs a project root without $it" } }
        Files.writeString(file, data.string("source"))
        val document = open(file, data.string("file"))
        val console = TestConsole(this)
        try {
            console.tests.reset(console.project)
            console.tests.runCommandLine(console.project, module, file.toUri().toString())
            val (passed, failed) = console.ended(listOf(data.string("passed"), data.string("failed")), "xtc test reports both tests")
            check(passed.string("state") == "passed") { "adds: ${passed.shown()}" }
            check(failed.string("state") == "failed" && data.string("failure") in failed.string("message")) { "fails: ${failed.shown()}" }
        } finally {
            closeEditor(document)
            Files.deleteIfExists(file)
            compiled.forEach(Files::deleteIfExists)
            refresh(projectRoot)
        }
    }
}

/**
 * X355, registered after X354 in catalog order: tests that don't show, of a module that has an error and of one whose
 * dependency has one, which says its dependencies are unavailable, until the errors are fixed.
 */
internal fun ParityScenarios.hiddenTestCases() {
    case("X355") { data ->
        val modules = data["modules"].rows()
        modules.forEach { write(it.string("file"), it.string("source")) }
        configure(
            modules.map {
                SharedScenarios.SourceModule(
                    it.string("module"),
                    uri(it.string("file")),
                    it["dependencies"]
                        ?.asJsonArray
                        ?.map { name ->
                            name.asString
                        }.orEmpty(),
                )
            },
        )

        fun source(file: String) = modules.single { it.string("file") == file }.string("source")
        val (broken, blocked, dependency) = listOf("broken", "blocked", "dependency").map { data.getAsJsonObject(it) }
        val brokenDocument = open(broken.string("file"))
        val blockedDocument = open(blocked.string("file"))
        errors(brokenDocument)
        diagnostics(blockedDocument) { shown -> shown.any { it.code == blocked.string("code") } }
        // the server's list of tests, which the gutter's test icons are drawn from: the module that compiles has its
        // tests, the other two none
        testItems().let { listed ->
            check(
                data.string("listed") in listed && broken.string("item") !in listed && blocked.string("item") !in listed,
            ) { "Tests: $listed" }
        }
        // and the gutters, which one listing of the tests draws for every open file at once: once the module that
        // compiles shows its test's icon, the two with errors show none, from that same listing
        val console = TestConsole(this)
        val control = data.getAsJsonObject("control")
        val controlDocument = open(control.string("file"))
        var gutters = emptyList<List<String>>()
        awaitUi("the test icon ${control.string("icon")} beside the modules with errors", HANG_LIMIT) {
            gutters =
                with(driver) {
                    withContext(OnDispatcher.EDT) {
                        listOf(controlDocument, brokenDocument, blockedDocument).map { console.tests.icons(it.editor.editor) }
                    }
                }
            control.string("icon") in gutters[0]
        }
        check(gutters[1].isEmpty() && gutters[2].isEmpty()) { "Test icons of the modules with errors: ${gutters.drop(1)}" }

        replace(brokenDocument, source(broken.string("file")).replace(broken.string("replaceFrom"), broken.string("replaceWith")))
        val dependencyDocument = open(dependency.string("file"))
        replace(
            dependencyDocument,
            source(dependency.string("file")).replace(dependency.string("replaceFrom"), dependency.string("replaceWith")),
        )
        clean(brokenDocument)
        clean(blockedDocument)
        // once fixed, each module's tests show in its gutter
        listOf(brokenDocument to broken, blockedDocument to blocked).forEach { (document, item) ->
            awaitUi("the test icon ${item.string("icon")}", HANG_LIMIT) {
                with(driver) { withContext(OnDispatcher.EDT) { console.tests.icons(document.editor.editor) } }.contains(item.string("icon"))
            }
        }
        testItems().let { listed -> check(broken.string("item") in listed && blocked.string("item") in listed) { "Tests: $listed" } }
    }
}

/** The tests that the server lists (`xtc/tests`), by their IDs as VS Code's Test Explorer has them: the module and the selector. */
private fun ParityWorkspace.testItems(): List<String> =
    protocol.query("xtc/tests", emptyMap<String, Any>()).rows().flatMap { module ->
        fun tests(test: JsonObject): List<String> =
            listOfNotNull("${module.string("module")}/${test.string("selector")}".takeIf { test.string("kind") == "test" }) +
                test["children"].rows().flatMap(::tests)
        tests(module.getAsJsonObject("tests"))
    }
