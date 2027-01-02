package org.xtclang.idea.playbook

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.Editor
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.common.codeEditorForFile
import com.intellij.driver.sdk.ui.components.common.ideFrames
import com.intellij.driver.sdk.ui.ui
import org.xtclang.idea.playbook.probe.HANG_LIMIT
import org.xtclang.idea.playbook.probe.HANG_SECONDS
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.util.Properties
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Embedded build and run through Build Project, Ecstasy run configurations, Stop, console input and the Run lens. */
internal fun ParityScenarios.executionCases() {
    case("X280") { data ->
        write(data.string("libraryFile"), data.string("librarySource"))
        val runnable = open(data.string("file"), data.string("source"))
        val library = open(data.string("libraryFile"))
        clean(runnable)
        clean(library)
        val probe = with(driver) { utility(CodeLensProbe::class) }

        fun runTitles(document: ParityWorkspace.Document) =
            with(driver) { withContext(OnDispatcher.EDT) { probe.titles(document.editor.editor) } }.filter { it.startsWith("▶ Run") }

        // IntelliJ also shows a Run icon in the gutter, on the line of the Run lens (the module declaration)
        val gutter = with(driver) { utility(RunGutterProbe::class) }

        fun runIcons(document: ParityWorkspace.Document) =
            with(driver) { withContext(OnDispatcher.EDT) { gutter.icons(document.editor.editor) } }

        awaitUi("Run lens on a module with run()", HANG_LIMIT) { data.string("runTitle") in runTitles(runnable) }
        awaitUi("Run icon in the gutter of a module with run()", HANG_LIMIT) {
            runIcons(runnable) ==
                listOf("Run ${data.string("module")}@0")
        }
        check(runTitles(library).isEmpty()) { "No Run lens on a module without run(): ${runTitles(library)}" }
        check(runIcons(library).isEmpty()) { "No Run icon on a module without run(): ${runIcons(library)}" }
        replace(library, data.string("uncallable"))
        clean(library)
        check(runTitles(library).isEmpty()) { "No Run lens when run() needs two arguments: ${runTitles(library)}" }
        check(runIcons(library).isEmpty()) { "No Run icon when run() needs two arguments: ${runIcons(library)}" }
        replace(library, data.string("runnableLibrary"))
        clean(library)
        awaitUi("Run lens after adding run()", HANG_LIMIT) { data.string("libraryRunTitle") in runTitles(library) }
        awaitUi("Run icon after adding run()", HANG_LIMIT) { runIcons(library) == listOf("Run ${data.string("libraryModule")}@0") }
        // clicking the icon runs the module, as the lens does; a run builds a configured source module
        val module = data.string("module")
        configure(listOf(SharedScenarios.SourceModule(module, uri(data.string("file")), emptyList())))
        clean(runnable)
        awaitUi("Run icon on the configured module", HANG_LIMIT) { runIcons(runnable) == listOf("Run $module@0") }
        embedded { execution, project ->
            execution.expect(project, module)
            with(driver) { withContext(OnDispatcher.EDT) { gutter.click(runnable.editor.editor, "Run $module") } }
            awaitUi("run from the gutter icon finishes", HANG_LIMIT) { execution.exitCode(module) != Int.MIN_VALUE }
            check(execution.exitCode(module) == 0) { "Exit code ${execution.exitCode(module)}: ${execution.output(module)}" }
        }
    }

    case("X281") { data ->
        write(data.string("libraryFile"), data.string("librarySource"))
        write(data.string("appFile"), data.string("appSource"))
        configure(
            listOf(
                SharedScenarios.SourceModule(data.string("libraryModule"), uri(data.string("libraryFile")), emptyList()),
                SharedScenarios.SourceModule(data.string("appModule"), uri(data.string("appFile")), listOf(data.string("libraryModule"))),
            ),
        )
        val library = open(data.string("libraryFile"))
        val app = open(data.string("appFile"))
        clean(app)
        embedded { execution, project ->
            val built = execution.build(project)
            val text = built.string("text")
            checkBuilt(built)
            data.strings("built").forEach { check(it in text) { "$it in $text" } }
            check(data.string("artifact") in text.replace('\\', '/')) { text }

            replace(library, data.string("brokenLibrary"))
            val file = directory.resolve(data.string("libraryFile"))
            check(Files.readString(file) == data.string("librarySource")) { "The broken library is unsaved before the build" }
            val failed = execution.build(project)
            val failure = failed.string("text")
            // the build compiles the editor's text without saving it
            check(Files.readString(file) == data.string("librarySource")) { "Build leaves the broken library unsaved" }
            check(failed["errors"].asBoolean) { "The build must fail: $failure" }
            check(data.string("failed") in failure) { failure }
            check(data.string("skipped") in failure) { failure }
            check(failure.lines().any { data.string("diagnostic") in it && ": error: " in it }) { failure }
        }
    }

    case("X282") { data ->
        openModule(data)
        embedded { execution, project ->
            val (module, file) = data.string("module") to uri(data.string("file"))
            val arguments = data.strings("args").joinToString(",")
            val output = execution.runToExit(project, module, file, arguments, "embedded run finishes", data.int("exitCode"))
            check(data.string("output") in output) { output }
            check("Process finished with exit code ${data.int("exitCode")}" in output) { output }
        }
    }

    case("X283") { data ->
        val forever = open(data.string("file"), data.string("source"))
        val next = open(data.string("nextFile"), data.string("nextSource"))
        configure(
            listOf(
                SharedScenarios.SourceModule(data.string("module"), uri(data.string("file")), emptyList()),
                SharedScenarios.SourceModule(data.string("nextModule"), uri(data.string("nextFile")), emptyList()),
            ),
        )
        clean(forever)
        clean(next)
        embedded { execution, project ->
            val module = data.string("module")
            execution.run(project, module, uri(data.string("file")), "")
            awaitUi("long-running program starts", HANG_LIMIT) { data.string("started") in execution.output(module) }
            // Rerun from the Run tool window stops the program and starts a new run
            execution.rerun(project, module)
            awaitUi("rerun starts a new run", HANG_LIMIT) { data.string("started") in execution.output(module) }
            execution.stop(module)
            awaitUi("stopped program reports its exit", HANG_LIMIT) { execution.exitCode(module) != Int.MIN_VALUE }

            // the worker is free again: the native Run lens runs the next program
            val nextModule = data.string("nextModule")
            execution.expect(project, nextModule)
            val probe = with(driver) { utility(CodeLensProbe::class) }
            val title = "▶ Run $nextModule"
            open(data.string("nextFile"))
            awaitUi("Run lens on the next program", HANG_LIMIT) {
                title in with(driver) { withContext(OnDispatcher.EDT) { probe.titles(next.editor.editor) } }
            }
            with(driver) {
                focusEditor(next.editor)
                withContext(OnDispatcher.EDT) { probe.click(next.editor.editor, title) }
            }
            awaitUi("next program finishes", HANG_LIMIT) { execution.exitCode(nextModule) != Int.MIN_VALUE }
            check(execution.exitCode(nextModule) == data.int("nextExitCode")) {
                "Exit code ${execution.exitCode(nextModule)}: ${execution.output(nextModule)}"
            }
        }
    }

    case("X284") { data ->
        open(data.string("file"), data.string("source"))
        configure(listOf(SharedScenarios.SourceModule(data.string("module"), uri(data.string("file")), emptyList())))
        embedded { execution, project ->
            val output = execution.runToExit(project, data.string("module"), uri(data.string("file")), "", "failed build ends the run", 1)
            check(data.string("diagnostic") in output) { output }
            check(data.string("message") in output) { output }
            check(!output.lines().any { it.startsWith("Process finished") && "exit code 0" in it }) { "Nothing ran: $output" }
        }
    }

    case("X285") { data ->
        openModule(data)
        embedded { execution, project ->
            val module = data.string("module")
            val runners =
                JsonParser
                    .parseString(
                        with(driver) { withContext(OnDispatcher.EDT) { execution.runners(project, module) } },
                    ).asJsonObject
            check(runners["run"].asBoolean) { "Run must be available: $runners" }
            check(runners["debug"].asBoolean) { "Debug must be offered with the embedded compiler: $runners" }
            execution.runToExit(project, module, uri(data.string("file")), "", "embedded run finishes", data.int("exitCode"))

            // Debug runs the module in a debug session in the language server, to the same exit code
            val debugger = with(driver) { utility(DebugSessionProbe::class) }
            debugger.debug(project, module, uri(data.string("file")), 0)
            val ended = debugger.awaitState(project, module, "debug session ends with the program", HANG_LIMIT) { it.has("exitCode") }
            check(ended.int("exitCode") == data.int("exitCode")) { "Debug session: $ended" }

            // Evaluate Expression while the program runs would ask as a line typed in the Debug console does, which the
            // server takes as the program's input: it is not offered until the program is paused, and the program goes
            // on waiting for its line
            val asking = data.string("inputModule")
            openModule(data.string("inputFile"), asking, data.string("inputSource"))
            debugger.debug(project, asking, uri(data.string("inputFile")), 0)
            debugger.awaitState(project, asking, "the program asks for its line", HANG_LIMIT) {
                data.string("prompt") in it["console"]?.asString.orEmpty()
            }
            check(!debugger.evaluatesWhileRunning(project, asking)) { "Evaluate Expression is offered while the program runs" }
            val waiting = JsonParser.parseString(debugger.state(project, asking)).asJsonObject
            check(!waiting.has("exitCode") && data.string("greeting") !in waiting["console"]?.asString.orEmpty()) {
                "The program read the expression as its line: $waiting"
            }
            debugger.stopSession(project, asking)
            debugger.awaitState(project, asking, "stopping the session ends the program", HANG_LIMIT) { it.has("exitCode") }
        }
    }
}

/** Console input for embedded runs; registered after the adapter chooser to keep catalog order. */
internal fun ParityScenarios.executionInputCases() {
    case("X287") { data ->
        openModule(data)
        embedded { execution, project ->
            val module = data.string("module")
            val console = with(driver) { utility(TourProbe::class) }
            execution.run(project, module, uri(data.string("file")), "")
            awaitUi("program prompts for input", HANG_LIMIT) { data.string("prompt") in execution.output(module) }
            // typed into the Run console, as the keyboard types there: the line goes to the program at its Enter.
            // The console is the selected run's, which this one becomes as the Run window shows its tab
            awaitUi("the Run window shows the run of $module") { execution.show(project, module) }
            console.typeInConsole(data.string("input") + "\n", false)
            awaitUi("program reads the typed line", HANG_LIMIT) { data.string("greeting") in execution.output(module) }
            // and the Run console's Send EOF ends the input
            console.windowAction("Run", "SendEOF")
            awaitUi("program ends after the end of input", HANG_LIMIT) { execution.exitCode(module) != Int.MIN_VALUE }
            val output = execution.output(module)
            check(execution.exitCode(module) == data.int("exitCode")) { "Exit code ${execution.exitCode(module)}: $output" }
            check(data.string("ended") in output) { output }
        }
    }
}

/** Build modes beside a Gradle build and repeated runs; registered after console input to keep catalog order. */
internal fun ParityScenarios.buildModeCases() {
    case("X288") { data ->
        besideGradleProject(data, { execution, folder -> createdBeside(execution, folder, data) }) { execution, project, root ->
            val module = data.string("module")
            val file = root.resolve(data.string("moduleFile"))

            fun runToEnd(message: String): String = execution.runToExit(project, module, file.toUri().toString(), "", message, 0)

            // the default is embedded, also beside a Gradle build that IntelliJ imported, and says which of the build's
            // settings apply
            check(with(driver) { utility(BuildModeProbe::class) }.effective(project) == "EMBEDDED") { "A new project builds embedded" }
            connect(project, file, data.string("moduleFile"))
            val built = execution.build(project)
            val text = built.string("text")
            checkBuilt(built)
            check(EMBEDDED_BUILD in text) { text }
            check(data.string("notice") in text) { text }
            // the notice links to the settings page that chooses the mode
            check(built["links"].asJsonArray.any { it.asString == SETTINGS_PAGE }) { "No link to $SETTINGS_PAGE: ${built["links"]}" }
            // which stands with every other page of the plugin under one node, and is linked beside the build tools
            val paths =
                with(driver) {
                    withContext(OnDispatcher.EDT) {
                        SETTINGS_PAGES.keys.associateWith { execution.settingsPath(project, it) }
                    }
                }
            check(paths == SETTINGS_PAGES) { "Settings pages: $paths" }
            runToEnd("embedded run finishes").let { check(data.string("output") in it && data.string("gradleRun") !in it) { it } }
            // Gradle has compiled nothing
            data.strings("artifacts").forEach { check(!Files.exists(root.resolve(it))) { "Embedded mode must not call Gradle: $it" } }

            // Gradle, chosen as Select Ecstasy Build Mode chooses it: Build Project runs the imported Gradle build, and
            // Run runs Gradle's runXtc
            chooseBuildMode(project, file, GRADLE_CHOICE, "GRADLE")
            gradleBuildAndRun(execution, project, root, data)

            // and back: Run is embedded again
            chooseBuildMode(project, file, EMBEDDED_CHOICE, "EMBEDDED")
            runToEnd("embedded run after switching back finishes").let {
                check(data.string("output") in it && data.string("gradleRun") !in it) { it }
            }
        }
    }

    case("X289") { data ->
        val document = openModule(data)
        embedded { execution, project ->
            fun runOnce(message: String): String =
                execution.runToExit(project, data.string("module"), uri(data.string("file")), "", message, data.int("exitCode"))
            runOnce("first run finishes").let { check(data.string("first") in it) { it } }
            runOnce("second run of the unchanged module finishes").let { check(data.string("first") in it) { it } }
            // edited and not saved: the run builds and runs the edit, not the earlier build; IntelliJ itself saves
            // the file before a run
            replace(document, data.string("edited"))
            val file = directory.resolve(data.string("file"))
            check(Files.readString(file) == data.string("source")) { "The edit is unsaved before the run" }
            val edited = runOnce("run of the edited module finishes")
            check(data.string("second") in edited && data.string("first") !in edited) { edited }
            awaitSaved(file, data.string("edited"))
        }
    }
}

/**
 * Runs [body] in [data]'s project, which [open] makes in a folder of its own beside the playbook's project and opens in a
 * window of its own, as New Project does, with its Gradle build imported, as Load Gradle Project does; then ends the
 * case's runs and imports, closes the project and removes the folder. Its build takes the Ecstasy Gradle plugin and XDK
 * last published to mavenLocal.
 */
private fun ParityWorkspace.besideGradleProject(
    data: JsonObject,
    open: (EmbeddedExecutionProbe, Path) -> Project,
    body: (EmbeddedExecutionProbe, Project, Path) -> Unit,
) {
    val folder = projectRoot.parent.resolve(id)
    check(!Files.exists(folder)) { "$id needs no $folder" }
    val root = folder.resolve(data.string("project"))
    val execution = with(driver) { utility(EmbeddedExecutionProbe::class) }
    var opened: Project? = null
    val failure =
        runCatching {
            val project = open(execution, Files.createDirectories(folder)).also { opened = it }
            with(driver) { discoverOwnSources(project) }
            importGradleBuild(project, data.string("project"))
            body(execution, project, root)
        }.exceptionOrNull()
    val cleanup =
        cleanupSteps(
            // the wizard's, which a failure may leave open, and which would hold every later step
            "Closing the case's dialogs" to {
                with(driver) { utility(TourProbe::class) }.let { tour -> if (tour.dialogShowing()) tour.closeDialogs() }
            },
            "Ending the case's runs" to { opened?.let { endWork(execution, listOf(it)) } },
            // also one whose open outlasted a wait that gave up, which opened stays null for
            "Closing the case's project" to { with(driver) { closeBeside(root) } },
            "Removing the case's folder" to {
                folder.toFile().deleteRecursively()
                changed(folder)
            },
        )
    if (failure != null) {
        cleanup?.let(failure::addSuppressed)
        throw failure
    }
    cleanup?.let { throw it }
}

/**
 * Has the language server of [project], a project beside the playbook's, discover the project's sources, as a project
 * does where no settings name a graph: with a configuration of its own, which the graph that cases give the playbook's
 * project through LSP4IJ's settings of all projects ([configure]) does not reach.
 */
private fun Driver.discoverOwnSources(project: Project) =
    withContext(OnDispatcher.EDT) {
        val settings = new(LspServerSettings::class)
        settings.setConfigurationContent("""{"xtc":{"compiler":{"sourceModules":null}}}""")
        service<ProjectLspSettings>(project).updateSettings("xtcLanguageServer", settings)
    }

/** [data]'s project as the project creator makes it in [folder], with [data]'s source in its module, opened in a window of its own. */
private fun ParityWorkspace.createdBeside(
    execution: EmbeddedExecutionProbe,
    folder: Path,
    data: JsonObject,
): Project {
    val root = createdProject(execution, folder, data)
    Files.writeString(root.resolve(data.string("moduleFile")), data.string("source"))
    return with(driver) { openBeside(root) }
}

/**
 * Build Project and Run of [data]'s module in [project], at [root], in Gradle mode: Build Project runs the imported Gradle
 * build's classes and testClasses, which compile the module and its tests, and not the embedded compiler; Run calls the
 * build's runXtc, which runs the module with [arguments].
 */
private fun ParityWorkspace.gradleBuildAndRun(
    execution: EmbeddedExecutionProbe,
    project: Project,
    root: Path,
    data: JsonObject,
    arguments: String = "",
) {
    val built = gradleBuild(execution, project)
    check(!built["aborted"].asBoolean && !built["errors"].asBoolean) { "Build Project failed: $built" }
    check(EMBEDDED_BUILD !in built.string("text")) { "The embedded compiler must not take a Gradle-mode build: $built" }
    check(ran(built, GRADLE_COMPILE) && ran(built, GRADLE_COMPILE_TESTS)) { "Gradle compiled the module and its tests: $built" }
    data.strings("artifacts").forEach { check(Files.exists(root.resolve(it))) { "Build Project's Gradle build writes $it: $built" } }
    val file = root.resolve(data.string("moduleFile")).toUri().toString()
    val output = execution.runToExit(project, data.string("module"), file, arguments, "Gradle run finishes", 0)
    check(data.string("gradleRun") in output && data.string("output") in output) { output }
}

/** X354, registered after X353 in catalog order: Build and Run in the automatic build mode, beside a Gradle build and without one. */
internal fun ParityScenarios.automaticBuildModeCases() {
    case("X354") { data ->
        besideGradleProject(data, { execution, folder -> createdBeside(execution, folder, data) }) { execution, project, root ->
            val modes = with(driver) { utility(BuildModeProbe::class) }
            val file = root.resolve(data.string("moduleFile"))
            connect(project, file, data.string("moduleFile"))
            // automatic, chosen as Select Ecstasy Build Mode chooses it: Gradle while the project has a Gradle build
            chooseBuildMode(project, file, AUTOMATIC_CHOICE, "GRADLE")
            gradleBuildAndRun(execution, project, root, data)

            // and the embedded compiler once the project has none, with no choice made again
            data.strings("buildFiles").map(root::resolve).forEach {
                Files.delete(it)
                changed(it)
            }
            check(modes.effective(project) == "EMBEDDED") { "Automatic without a Gradle build is embedded" }
            val output = execution.runToExit(project, data.string("module"), file.toUri().toString(), "", "embedded run finishes", 0)
            check(data.string("output") in output && data.string("gradleRun") !in output) { output }
        }
    }
}

/** Fresh program state, refused entry methods and dropped arguments; registered after the on-type cases, as the catalog orders X292–X294. */
internal fun ParityScenarios.runEntryCases() {
    case("X292") { data ->
        openModule(data)
        embedded { execution, project ->
            val (module, file) = data.string("module") to uri(data.string("file"))
            repeat(2) { round ->
                val output = execution.runToExit(project, module, file, "", "run ${round + 1} finishes", data.int("exitCode"))
                // the counter keeps its count within a run, and a run that went on from the run before it would
                // print the counts after that run's
                check(data.string("output") in output && data.string("carriedOver") !in output) { output }
            }
        }
    }

    case("X293") { data ->
        val library = open(data.string("file"), data.string("source"))
        val twoArguments = open(data.string("twoArgumentsFile"), data.string("twoArgumentsSource"))
        configure(
            listOf(
                SharedScenarios.SourceModule(data.string("module"), uri(data.string("file")), emptyList()),
                SharedScenarios.SourceModule(data.string("twoArgumentsModule"), uri(data.string("twoArgumentsFile")), emptyList()),
            ),
        )
        clean(library)
        clean(twoArguments)
        embedded { execution, project ->
            // neither module has a Run lens, so each runs from an Ecstasy run configuration
            fun refused(
                module: String,
                file: String,
                expected: String,
            ): String {
                val output = execution.runToExit(project, module, uri(file), "", "run of $module is refused", data.int("exitCode"))
                check(expected in output) { output }
                // the reason alone, as xtc run reports it, not a failure to create the program's container
                check(data.string("containerFailure") !in output) { output }
                return output
            }
            refused(data.string("module"), data.string("file"), data.string("message"))
            val output = refused(data.string("twoArgumentsModule"), data.string("twoArgumentsFile"), data.string("twoArgumentsMessage"))
            check(data.string("twoArgumentsOutput") !in output) { "Nothing ran: $output" }
        }
    }

    case("X294") { data ->
        openModule(data)
        embedded { execution, project ->
            val (module, file) = data.string("module") to uri(data.string("file"))
            val arguments = data.strings("args").joinToString(",")
            val output = execution.runToExit(project, module, file, arguments, "run with dropped arguments finishes", data.int("exitCode"))
            val warning = output.indexOf(data.string("warning"))
            check(
                warning >= 0 && warning < output.indexOf(data.string("output")),
            ) { "The warning comes before the program's output: $output" }
        }
    }

    case("X303") { data ->
        // the project as New Project makes it, through the wizard's pages, in a window of its own, whose Gradle build
        // IntelliJ imports, as Load Gradle Project does
        besideGradleProject(data, { execution, folder -> wizardProject(execution, folder, data) }) { execution, project, root ->
            mode(execution, project, "GRADLE")
            val module = data.string("module")
            val file = root.resolve(data.string("moduleFile"))
            // Build Project runs the Gradle build's classes and testClasses, and the Ecstasy Application configuration
            // runs Gradle's runXtc
            gradleBuildAndRun(execution, project, root, data, data.string("args"))

            // a type error in the saved module fails the build, which says where, and the run reports it instead of running
            Files.writeString(file, data.string("broken"))
            changed(file)
            val broken = gradleBuild(execution, project)
            check(broken["errors"].asBoolean) { "The broken module's build fails: $broken" }
            check(data.string("brokenCode") in broken.string("text") && data.string("brokenLocation") in broken.string("text")) {
                "The Build tool window says what fails: $broken"
            }
            val failed =
                execution.runToExit(
                    project,
                    module,
                    file.toUri().toString(),
                    data.string("args"),
                    "Gradle run of the broken module finishes",
                )
            check(execution.exitCode(module) != 0) { "The broken module must not run: $failed" }
            check(data.string("brokenCode") in failed && data.string("brokenLocation") in failed) { failed }
        }
    }

    case("X304") { data ->
        openModule(data)
        debugging(data) {
            val line = data.int("breakpointLine")
            debugger.debug(project, module, uri(data.string("file")), line)
            val stopped = awaitStop()
            checkStoppedAt(stopped, line, data.string("file"))
            val frames = stopped.frames()
            // the program's frames are the whole stack, without the runner that hosts it
            check(frames.size == data.getAsJsonArray("frames").size()) { "The stack is not the program's frames: $frames" }
            checkFrames(frames, data.getAsJsonArray("frames"))
            val console = stopped.string("console")
            check(data.string("before") in console && data.string("after") !in console) { "Console while paused: $console" }

            resumeToExit(data.int("exitCode"), data.string("after"))
        }
    }

    case("X305") { data ->
        openModule(data)
        debugging(data) {
            val line = data.int("breakpointLine")
            debugger.debug(project, module, uri(data.string("file")), line)
            val stopped = awaitStop()
            check(stopped.int("line") == line) { "Stopped at: $stopped" }

            val locals = variables("")
            data.getAsJsonArray("locals").map { it.asJsonArray }.forEach { expected ->
                val variable = locals.firstOrNull { it.string("name") == expected[0].asString }
                // LSP4IJ shows strings and numbers without their type
                val type = variable?.get("type")?.asString.orEmpty()
                check(
                    variable != null && variable.string("value") == expected[1].asString && type in listOf("", expected[2].asString),
                ) {
                    "${expected[0].asString} is not ${expected[1].asString} of ${expected[2].asString}: $locals"
                }
            }
            check(locals.single { it.string("name") == "sum" }["expands"].asBoolean.not()) { "sum does not expand: $locals" }
            listOf("point" to "fields", "ints" to "elements").forEach { (name, key) ->
                val children = variables(name).map { listOf(it.string("name"), it.string("value")) }
                val expected = data.getAsJsonArray(key).map { pair -> pair.asJsonArray.map { it.asString } }
                check(children == expected) { "$name shows $children, not $expected" }
            }

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X306") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop { it["line"]?.asInt == data.int("breakpointLine") }
            data.getAsJsonArray("steps").map { it.asJsonArray }.forEach { step ->
                val (kind, name, line) = Triple(step[0].asString, step[1].asString, step[2].asInt)
                debugger.step(project, module, kind)
                val stopped = awaitStop("step $kind stops at $name:$line") { it.isAt(name, line) }
                if (kind == "into") {
                    val caller = stopped.frames()[1]
                    val (expected, callerLine) = data.frame("caller")
                    check(expected in caller.string("name") && caller.int("line") == callerLine) { "Below $name: $caller" }
                }
            }

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X307") { data ->
        openModule(data)
        debugging(data) {
            // no breakpoint: LSP4IJ turns the adapter's Uncaught Exceptions filter on, as it is by default
            debugger.debug(project, module, uri(data.string("file")), 0)
            val stopped = awaitStop("the program stops at the exception")
            val frames = stopped.frames()
            // the program's frames are the whole stack, without the runner that hosts it
            check(frames.size == data.getAsJsonArray("frames").size()) { "The stack is not the program's frames: $frames" }
            checkFrames(frames, data.getAsJsonArray("frames"))
            val locals = variables("")
            val exception = locals.first()
            check(exception.string("name") == data.string("variable") && data.string("exception") in exception.string("type")) {
                "The exception is not the frame's first variable: $locals"
            }
            val argument = data.strings("argument")
            check(locals.any { it.string("name") == argument[0] && it.string("value") == argument[1] }) { "No ${argument[0]}: $locals" }

            // the hint is the exceptionInfo answer: the exception, its message and its stack, from check()
            awaitExceptionHint(listOf(data.string("exception"), data.string("message"), "check"))

            resumeToExit(data.int("exitCode"), data.string("message"), "Resume lets the program fail")
        }
    }

    case("X308") { data ->
        openModule(data)
        debugging(data) {
            // no breakpoint: the program loops forever once it has printed
            debugger.debug(project, module, uri(data.string("file")), 0)
            debugger.awaitState(project, module, "the program runs", HANG_LIMIT) {
                data.string("started") in it["console"]?.asString.orEmpty()
            }

            debugger.pause(project, module)
            val paused = awaitStop("Pause stops the program")
            val top = paused.frames().first()
            check(data.string("frame") in top.string("name") && top.int("line") in data.getAsJsonArray("lines").map { it.asInt }) {
                "Paused at: $paused"
            }

            // the program never ends on its own: stopping the session ends it
            debugger.stopSession(project, module)
            debugger.awaitState(project, module, "stopping the session ends the program", HANG_LIMIT) { it.has("exitCode") }
        }
    }

    case("X309") { data ->
        openModule(data)
        debugging(data) {
            // no breakpoint, and the program throws nothing, so a stop is the configuration's stop on entry
            debugger.debugFromEntry(project, module, uri(data.string("file")))
            val stopped = awaitStop("the program stops at its first line")
            val top = stopped.frames().first()
            check(data.string("frame") in top.string("name") && top.int("line") <= data.int("lastLine")) { "Stopped at: $stopped" }
            check(data.string("output") !in stopped.string("console")) { "Nothing has run yet: ${stopped.string("console")}" }

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X310") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop()

            checkWatches(data)
            check(evaluate(data.string("expands"))["expands"]?.asBoolean == true) { "${data.string("expands")} does not expand" }

            resumeToExit(data.int("exitCode"))
        }
    }

    case("X311") { data ->
        openModule(data)
        debugging(data) {
            val file = uri(data.string("file"))
            // the logpoint doesn't suspend, and logs its expression's value
            debugger.addLogpoint(project, file, data.int("logLine"), data.string("logExpression"))
            // the breakpoint stops at the hit its hit condition names, among those where its condition holds
            debugger.debugWhen(project, module, file, data.int("breakpointLine"), data.string("condition"), data.string("hitCondition"))
            val stopsAt = data.string("stopsAt")
            awaitUi("the program stops where i is $stopsAt", HANG_LIMIT) {
                runCatching { evaluate("i")["value"]?.asString }.getOrNull() == stopsAt
            }
            val ended = resumeToExit(data.int("exitCode"), message = "the program runs to its exit")
            checkLogged(ended, data.string("logValue"))
        }
    }

    case("X312") { data ->
        openModule(data)
        debugging(data) {
            // as LSP4IJ's exception breakpoints panel checks the filter with its condition, and unchecks the adapter's
            // Uncaught Exceptions, which is checked by default
            val filters =
                JsonObject().apply {
                    addProperty(data.string("filter"), data.string("condition"))
                    add("uncaught", JsonNull.INSTANCE)
                }
            val previous = debugger.exceptionFilters(filters.toString())
            try {
                debugger.debug(project, module, uri(data.string("file")), 0)
                val stopped = awaitStop("the program stops at the exception class the condition names")
                check(data.string("caught") in stopped.string("console")) { "The caught exception stopped the program: $stopped" }
                val (name, line) = data.frame("frame")
                val top = stopped.frames().first()
                check(name in top.string("name") && top.int("line") == line) { "Stopped at: $stopped" }

                // the hint is the exceptionInfo answer: the exception, its description and its stack, from check()
                awaitExceptionHint(listOf(data.string("exception"), data.string("description"), data.string("stackTrace")))

                resumeToExit(data.int("exitCode"), message = "Resume lets the program fail")
            } finally {
                debugger.exceptionFilters(previous)
            }
        }
    }

    case("X313") { data ->
        openModule(data)
        debugging(data) {
            val file = uri(data.string("file"))
            // the logpoint doesn't suspend, and logs its expression's value
            debugger.addLogpoint(project, file, data.int("logLine"), data.string("logExpression"))
            debugger.debugWhen(project, module, file, data.int("breakpointLine"), data.string("condition"), "")

            data.strings("conditionStops").forEachIndexed { stop, expected ->
                // a stop is the next one once i has the value it stops at
                awaitUi("the program stops where i is $expected", HANG_LIMIT) {
                    runCatching { evaluate("i")["value"]?.asString }.getOrNull() == expected
                }
                if (stop == 0) checkWatches(data)
                debugger.resume(project, module)
            }
            val ended = debugger.awaitState(project, module, "the program runs to its exit", HANG_LIMIT) { it.has("exitCode") }
            check(ended.int("exitCode") == data.int("exitCode")) { "Debug session: $ended" }
            checkLogged(ended, data.string("logValue"))
        }
    }

    case("X314") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop()

            // the Evaluate Expression dialog's evaluations run code: LSP4IJ sends them as the console's (repl)
            fun run(code: String) = JsonParser.parseString(debugger.evaluateFrom(project, module, code, "DIALOG")).asJsonObject
            val (call, value) = data.strings("call")
            val rebuilt = debugger.viewRebuilds(project, module)
            val ran = run(call)
            check(ran["value"]?.asString == value) { "$call is not $value: $ran" }
            // the run invalidates the variables, so LSP4IJ rebuilds the session's views
            awaitUi("the run invalidates the variables", HANG_LIMIT) { debugger.viewRebuilds(project, module) > rebuilt }
            val (watch, watched) = data.strings("watch")
            val shown = evaluate(watch)
            check(shown["value"]?.asString == watched) { "$watch is not $watched after $call: $shown" }
            // TODO INTELLIJ: UP41 — LSP4IJ sends DAP `cancel` for an evaluation whose result is abandoned
            // (redhat-developer/lsp4ij#2122, #2386, #2441), but IntelliJ never tells an evaluator that the Evaluate
            // dialog has abandoned one (IJPL-260358), so a canceled run is checked in VS Code only
            val ended = run(data.string("loop"))["error"]?.asString.orEmpty()
            check(data.string("limited") in ended) { "${data.string("loop")} does not end at its time limit: $ended" }

            resumeToExit(data.int("exitCode"))
        }
    }

    case("X315") { data ->
        openModule(data)
        debugging(data) {
            debugger.debugRunningProgram(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop()

            // the worker's service answers once its fiber, which the stop holds otherwise, has done its work
            val (call, value) = data.strings("call")
            val rebuilt = debugger.viewRebuilds(project, module)
            val ran = JsonParser.parseString(debugger.evaluateFrom(project, module, call, "DIALOG")).asJsonObject
            check(ran["value"]?.asString == value) { "$call is not $value: $ran" }
            // the program ran, so the run invalidates the threads, stacks and variables, and LSP4IJ rebuilds the views
            awaitUi("the run invalidates the threads, stacks and variables", HANG_LIMIT) {
                debugger.viewRebuilds(project, module) > rebuilt
            }

            resumeToExit(data.int("exitCode"))
        }
    }

    case("X316") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop()

            // the object's fields, then its lazy variables, whose values run code only when asked for
            val expands = data.string("expands")
            val fields = variables(expands)
            val expected = data.getAsJsonArray("fields").map { pair -> pair.asJsonArray.map { it.asString } }
            check(fields.map { listOf(it.string("name"), it.string("value")) } == expected) { "$expands shows $fields" }
            data.getAsJsonArray("lazy").map { it.asJsonArray }.forEach { pair ->
                val (name, value) = pair[0].asString to pair[1].asString
                val lazy = fields.single { it.string("name") == name }
                // a lazy variable has a Show value link, which asks for its value
                check(lazy.has("link")) { "$name has no Show value link: $lazy" }
                val shown = debugger.showValue(project, module, "$expands/$name")
                check(shown == value) { "$name shows $shown, not $value" }
            }

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X317") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop()

            fun locals() = variables("").associate { it.string("name") to it.string("value") }

            fun pairs(key: String) = data.getAsJsonArray(key).map { pair -> pair.asJsonArray.let { it[0].asString to it[1].asString } }
            val decimal = locals()
            pairs("decimal").forEach { (name, value) -> check(decimal[name] == value) { "$name is not $value: $decimal" } }
            // two objects with the same fields have different identity codes
            val identities = data.strings("identities").map { decimal.getValue(it) }
            identities.forEach { check(Regex(".+ #\\d+").matches(it)) { "No identity code: $identities" } }
            check(identities.distinct().size == identities.size) { "The identity codes are not different: $identities" }

            check(debugger.showHex(project, module, true)) { "No Show Values as Hexadecimal" }
            val hex = pairs("hex").toMap()
            awaitUi("the values show in hexadecimal", HANG_LIMIT) { locals().filterKeys { it in hex } == hex }
            debugger.showHex(project, module, false)
            val shown = pairs("decimal").toMap()
            awaitUi("the values show in decimal again", HANG_LIMIT) { locals().filterKeys { it in shown } == shown }

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X318") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop()

            val expands = data.string("expands")
            val first = JsonParser.parseString(debugger.pagedVariables(project, module, expands, 0)).asJsonObject
            val elements = first.getAsJsonArray("children").map { it.asJsonObject }
            check(elements.first().string("name") == "[0]" && elements.first().string("value") == "0") { "First: ${elements.first()}" }
            // a page of elements, then IntelliJ's own "..." node, which reads the next page
            check(first["more"].asBoolean) { "The elements are not paged: ${elements.size} shown" }
            val total = data.int("elements")
            check(elements.size == data.int("shown") && first.int("remaining") == total - data.int("shown")) {
                "${elements.size} elements and ${first.int("remaining")} more"
            }
            val all = JsonParser.parseString(debugger.pagedVariables(project, module, expands, 10)).asJsonObject
            val every = all.getAsJsonArray("children").map { it.asJsonObject }
            val (name, value) = data.strings("last")
            check(every.size == total && !all["more"].asBoolean) { "${every.size} elements, more: ${all["more"]}" }
            check(every.last().string("name") == name && every.last().string("value") == value) { "Last: ${every.last()}" }

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X319") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop()

            // the Variables view's Set Value: a value of another type is refused with the reason, and the variable
            // keeps its value; an expression of its type is its new value
            val (name, expression, value) = data.strings("set")
            val (other, reason) = data.strings("refused")

            fun shown() = variables("").single { it.string("name") == name }.string("value")
            val before = shown()
            val refused = debugger.setValue(project, module, name, other)
            check(reason in refused) { "Set Value of $other says $refused" }
            check(shown() == before) { "$name changed to ${shown()}" }
            check(debugger.setValue(project, module, name, expression).isEmpty()) { "Set Value of $expression failed" }
            check(shown() == value) { "$name is ${shown()}, not $value" }

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X320") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop()

            // Basic Completion in Evaluate Expression, which LSP4IJ answers with the adapter's completions: after a
            // dot, the members of the value before it, those that start with what is typed of the name
            val members = data.strings("members")
            val (typed, name, completed) = data.strings("typed")
            val offered = JsonParser.parseString(debugger.complete(project, module, members.first(), members[1])).asJsonObject
            val names = offered.getAsJsonArray("items").map { it.asString }
            check(names.containsAll(members.drop(1))) { "${members.first()} offers $names" }
            val chosen = JsonParser.parseString(debugger.complete(project, module, typed, name)).asJsonObject
            val filtered = chosen.getAsJsonArray("items").map { it.asString }
            check(name in filtered && members.drop(1).filter { it != name }.none { it in filtered }) { "$typed offers $filtered" }
            // the chosen name replaces what is typed of it
            check(offered["inserted"].asBoolean && offered.string("text") == members.first() + members[1]) {
                "Choosing ${members[1]}: $offered"
            }
            check(chosen["inserted"].asBoolean && chosen.string("text") == completed) { "Completing $typed with $name: $chosen" }

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X321") { data ->
        val document = openModule(data)
        debugging(data) {
            val file = uri(data.string("file"))
            debugger.debug(project, module, file, data.int("breakpointLine"))
            awaitStop()

            // lines typed above the stop, which the program was not built with, reach the server unsaved
            debugger.insert(project, file, data.int("insertLine"), data.strings("inserted").joinToString("") { "$it\n" })
            settle(document)

            // a breakpoint on a line that moved is placed on the line the program has for it, and the first one moved
            // with its line; one on a typed line is refused with the reason
            val (moved, typed, now) = listOf(data.int("moved"), data.int("typed"), data.int("stoppedNow"))
            debugger.addBreakpoint(project, file, moved)
            debugger.addBreakpoint(project, file, typed)
            awaitUi(
                "the breakpoints are placed on the lines the program has, or refused",
                HANG_LIMIT,
                getter = {
                    JsonParser
                        .parseString(debugger.breakpoints(project, module, file))
                        .asJsonArray
                        .map { it.asJsonObject }
                        .associateBy { it.int("line") }
                },
                checker = { states ->
                    states[moved]?.string("state") == "verified" &&
                        states[now]?.string("state") == "verified" &&
                        states[typed]?.string("state") == "invalid" &&
                        states[typed]?.string("message") == data.string("reason")
                },
            )

            // the next stop, on the moved line, shows its frames on their lines now
            debugger.resume(project, module)
            val stopped = awaitStop("the program stops at the moved line") { it["line"]?.asInt == moved }
            checkFrames(stopped.frames(), data.getAsJsonArray("frames"))

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X322") { data ->
        openModule(data)
        embedded { execution, project ->
            val module = data.string("module")
            val file = uri(data.string("file"))
            val line = data.int("breakpointLine")
            for (round in 1..data.int("rounds")) {
                // a run to its exit
                val output = execution.runToExit(project, module, file, "", "run $round finishes")
                check(execution.exitCode(module) == 0 && data.string("done") in output) {
                    "Run $round: exit code ${execution.exitCode(module)}: $output"
                }

                // a run that loops until Stop ends it
                execution.run(project, module, file, data.string("spin"))
                awaitUi("looping run $round starts", HANG_LIMIT) { data.string("started") in execution.output(module) }
                check(
                    JsonParser.parseString(execution.active(project)).asJsonObject.int("runs") >= 1,
                ) { "Looping run $round is not active" }
                execution.stop(module)
                awaitUi("stopped run $round reports its exit", HANG_LIMIT) { execution.exitCode(module) != Int.MIN_VALUE }
                check(data.string("done") !in execution.output(module)) { "Stopped run $round: ${execution.output(module)}" }

                // a debug session that stops at a breakpoint and resumes to its exit
                debugRun(project, module) {
                    debugger.debug(project, module, file, line)
                    val stopped = awaitStop("debug session $round stops at the breakpoint")
                    check(stopped.int("line") == line) { "Debug session $round stopped at: $stopped" }
                    check(JsonParser.parseString(execution.active(project)).asJsonObject.int("debugSessions") >= 1) {
                        "Debug session $round is not open while it is stopped"
                    }
                    resumeToExit(0, data.string("done"), "debug session $round runs to its exit")
                }

                // the round leaves no run and no debug session open
                awaitUi("round $round leaves no run or debug session", HANG_LIMIT) {
                    JsonParser
                        .parseString(
                            execution.active(project),
                        ).asJsonObject
                        .let { it.int("runs") == 0 && it.int("debugSessions") == 0 }
                }
            }
        }
    }

    case("X323") { data ->
        openModule(data)
        debugging(data) {
            val file = uri(data.string("file"))
            val cursor = data.int("cursorLine")
            debugger.debug(project, module, file, data.int("breakpointLine"))
            awaitStop()

            // Run to Cursor, on a line in the loop after a long count
            debugger.runToCursor(project, module, file, cursor)
            // the count takes longer than the continue request's round trip: LSP4IJ keeps the temporary breakpoint until
            //  the program stops (#1773)
            val stopped =
                debugger.awaitState(project, module, "Run to Cursor stops at the cursor's line", HANG_LIMIT) {
                    it.has("exitCode") || it["suspended"]?.asBoolean == true
                }
            val atCursor = !stopped.has("exitCode") && stopped["line"]?.asInt == cursor
            check(atCursor) { "Run to Cursor did not stop at line $cursor: $stopped" }
            // the loop's first round, before it prints
            check(data.string("printed") !in stopped.string("console")) { "Console at the cursor: ${stopped.string("console")}" }

            // no breakpoint stays on the cursor's line: Resume runs the loop's other rounds to the exit, without a stop
            debugger.resume(project, module)
            val ended =
                debugger.awaitState(project, module, "Resume runs the program to its exit", HANG_LIMIT) {
                    it.has("exitCode") || it["suspended"]?.asBoolean == true
                }
            check(ended.has("exitCode")) { "Resume stopped again: $ended" }
            check(ended.int("exitCode") == data.int("exitCode")) { "Debug session: $ended" }
            check(data.string("output") in ended.string("console")) { "Console after Resume: ${ended.string("console")}" }
        }
    }

    case("X324") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            val stopped = awaitStop("the program stops in the lambda") { it.has("frames") }
            val frames = stopped.frames()
            data.strings("frames").forEachIndexed { index, name ->
                check(frames.getOrNull(index)?.string("name")?.contains(name) == true) { "Frame $index is not $name: $frames" }
            }

            // the library's frame is in the source bundled with it, at its line
            val library = frames[1]
            val file = library.string("file")
            check(file.endsWith(data.string("librarySource"))) { "The library's frame is in $file" }
            val text = Files.readAllLines(Path.of(file))[library.int("line") - 1]
            check(data.string("libraryText") in text) { "Line ${library.int("line")} of $file: $text" }

            // the lambda runs once, so Resume runs the program to its exit
            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X325") { data ->
        openModule(data)
        debugging(data) {
            // by then, run() has asked the busy worker for its count, and waits for the answer
            debugger.debugWhen(project, module, uri(data.string("file")), data.int("breakpointLine"), data.string("condition"), "")
            awaitStop("the worker stops at its count")

            // the stopped fiber first, then run()'s, which waits for the worker, with its own stack
            val threads =
                JsonParser
                    .parseString(debugger.threads(project, module))
                    .asJsonArray
                    .map { it.asJsonObject }
            // the worker takes in the call that run() waits for, as a fiber not started yet, when it next
            // schedules, before the stop or after it
            val names = threads.map { it.string("name") }
            check(names == data.strings("threads") || names == data.strings("threads") + data.string("queuedThread")) {
                "Threads: $threads"
            }
            val frames = threads[1].frames()
            val expected = data.getAsJsonArray("waitingFrames")
            check(frames.size == expected.size()) { "The waiting fiber's frames: $frames" }
            checkFrames(frames, expected)

            debugger.clearBreakpoints(project)
            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X326") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop("the program stops in the lambda")

            // the views list the program's file and its libraries' bundled sources, and say which modules are its own
            val own = data.getAsJsonObject("modules").entrySet().associate { it.key to it.value.asBoolean }
            var shown = JsonObject()

            fun paths() =
                shown
                    .getAsJsonArray("sources")
                    ?.map {
                        it.asJsonObject["path"]
                            ?.asString
                            .orEmpty()
                            .replace('\\', '/')
                    }.orEmpty()
            awaitUi("the Loaded Sources and Modules views show the program's", HANG_LIMIT, { "Views: $shown" }) {
                shown = JsonParser.parseString(debugger.loadedSources(project, module)).asJsonObject
                val modules =
                    shown.getAsJsonArray("modules").associate {
                        it.asJsonObject.string("name") to
                            it.asJsonObject["isUserCode"]?.asBoolean
                    }
                shown["sourcesShown"].asBoolean &&
                    shown["modulesShown"].asBoolean &&
                    paths().any { it.endsWith("/${data.string("file")}") } &&
                    paths().any { it.endsWith("/${data.string("librarySource")}") } &&
                    own.all { (name, isOwn) -> modules[name] == isOwn }
            }
            val library = paths().first { it.endsWith("/${data.string("librarySource")}") }
            check(
                !library.startsWith(project.getBasePath().orEmpty().replace('\\', '/')),
            ) { "A library source in the project: $library" }

            debugger.clearBreakpoints(project)
            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X327") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop("the program stops at the line with two calls")

            // the calls of the line, in the order it makes them, as Smart Step Into offers them
            val targets = JsonParser.parseString(debugger.smartStepTargets(project, module)).asJsonArray.map { it.asString }
            check(targets == data.strings("targets")) { "Smart Step Into variants: $targets" }

            // into the second call: the first runs without stopping, and the step ends in the chosen one
            debugger.smartStepInto(project, module, data.string("into"))
            val (name, line) = data.frame("frame")
            awaitStop("the step stops in the chosen call") { it.isAt(name, line) }

            debugger.clearBreakpoints(project)
            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X328") { data ->
        openModule(data)
        debugging(data) {
            // as the Breakpoints dialog adds it, with a condition on the method's parameter
            debugger.addFunctionBreakpoint(project, data.string("function"), data.string("condition"))
            debugger.debug(project, module, uri(data.string("file")), 0)

            // the second call, the first whose n is more than 5, below run()'s line that makes it
            val (name, line) = data.frame("frame")
            val (caller, callerLine) = data.frame("caller")
            val stopped = awaitStop("the program stops where it enters the method") { it["line"]?.asInt == line }
            val frames = stopped.frames()
            check(name in frames[0].string("name") && caller in frames[1].string("name") && frames[1].int("line") == callerLine) {
                "Frames: $frames"
            }
            val shown = JsonParser.parseString(debugger.functionBreakpoints(project, module)).asJsonArray.map { it.asJsonObject }
            check(shown.map { it.string("state") } == listOf("verified")) { "Function breakpoints: $shown" }

            resumeToExit(data.int("exitCode"), data.string("output"))
        }
    }

    case("X329") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop("the program stops in inner()")

            // the frames that the Frames view offers Reset Frame on: not run(), which the runtime called
            val offered = JsonParser.parseString(debugger.resettable(project, module)).asJsonArray.map { it.asBoolean }
            check(offered == data.getAsJsonArray("canRestart").map { it.asBoolean }) { "Reset Frame offered: $offered" }

            // as Reset Frame does: its caller calls it again, and it stops at its first line
            debugger.clearBreakpoints(project)
            debugger.resetFrame(project, module, data.string("restart"))
            val (name, line) = data.frame("frame")
            awaitStop("the restarted frame stops at its first line") { it.isAt(name, line) }

            val console = resumeToExit(data.int("exitCode"), data.string("output")).string("console")
            check(console.split(data.string("printed")).size - 1 == 2) { "Console after Resume: $console" }
        }
    }

    case("X330") { data ->
        openModule(data)
        debugging(data) {
            debugger.debug(project, module, uri(data.string("file")), data.int("breakpointLine"))
            awaitStop("the program stops before the first add()")

            // as Break on Value Change on the counter's count, in the Variables view's menu, adds it
            check(debugger.breakOnValueChange(project, "${data.string("variable")}/${data.string("field")}")) {
                "Break on Value Change is not offered"
            }
            var watched = listOf<JsonObject>()
            awaitUi("the data breakpoint is installed", HANG_LIMIT, { "Data breakpoints: $watched" }) {
                watched = JsonParser.parseString(debugger.dataBreakpoints(project, module)).asJsonArray.map { it.asJsonObject }
                watched.singleOrNull()?.let { it.string("text") == data.string("description") && it.string("state") == "verified" } ==
                    true
            }

            // each add() stops at the line after the one that changed the count
            debugger.clearLineBreakpoints(project)
            val (name, line) = data.frame("frame")
            repeat(data.getAsJsonArray("changes").size()) { index ->
                debugger.resume(project, module)
                awaitStop("change ${index + 1} stops the program") { it.isAt(name, line) }
            }

            resumeToExit(data.int("exitCode"), data.string("output"))
            // the adapter's data ID lasts only the session, so the breakpoint goes with it
            awaitUi("the data breakpoint goes with the session", HANG_LIMIT) {
                JsonParser.parseString(debugger.dataBreakpoints(project, module)).asJsonArray.isEmpty
            }
        }
    }

    case("X331") { data ->
        openModule(data)
        debugging(data) {
            val file = uri(data.string("file"))
            debugger.debug(project, module, file, data.int("breakpointLine"))
            awaitStop("the program stops in add()")

            // the values IntelliJ draws at the ends of the lines, each variable of the stopped frame once
            val expected = data.getAsJsonObject("frameValues").entrySet().associate { it.key to it.value.asString }
            var shown = listOf<Pair<Int, String>>()
            awaitUi("the debugger draws the inline values", HANG_LIMIT, { "Inline values: $shown" }) {
                shown =
                    JsonParser.parseString(debugger.inlineValues(project, file)).asJsonArray.map {
                        it.asJsonObject.int("line") to it.asJsonObject.string("text")
                    }
                // the renderer's text is the name and the value, which it draws with " = " between them
                expected.all { (name, value) -> shown.any { (_, text) -> text.filterNot { it in " =" } == "$name$value" } }
            }
            check(shown.none { (_, text) -> text.startsWith("count") || text.startsWith("after") }) { "Inline values: $shown" }

            debugger.clearBreakpoints(project)
            resumeToExit(data.int("exitCode"))
        }
    }
}

/**
 * X336: a debug session attaches to a program that the XDK's xtc runs with --debug outside the IDE, through the agent
 * that the XDK's javatools has.
 */
internal fun ParityScenarios.attachCases() {
    case("X336") { data ->
        openModule(data)
        // the scenarios are in lang/test-fixtures/compiler-playbook of the repository whose XDK the program runs with
        val repository =
            Path
                .of(System.getProperty("xtc.playbook.scenarios"))
                .toAbsolutePath()
                .parent.parent.parent.parent
        val windows = "win" in System.getProperty("os.name").lowercase()
        val xtc = repository.resolve("xdk/build/install/xdk/bin").resolve(if (windows) "xtc.bat" else "xtc")
        check(Files.isRegularFile(xtc)) { "X336 runs its program with $xtc; run ./gradlew xdk:installDist first" }
        val project = with(driver) { singleProject() }
        val module = data.string("module")
        val line = data.int("breakpointLine")
        val output = Files.createTempDirectory("xtc-attach")
        val program =
            ProcessBuilder(
                xtc.toString(),
                "run",
                "-o",
                output.toString(),
                "--debug",
                "listen:127.0.0.1:0,suspend",
                Path.of(URI(uri(data.string("file")))).toString(),
            ).redirectErrorStream(true).start()
        val printed = StringBuffer()
        Thread.ofVirtual().start { program.inputReader().forEachLine { printed.append(it).append('\n') } }
        try {
            debugRun(project, module) {
                val listening = Regex(data.string("listening"))
                awaitUi("the program listens for the debugger", HANG_LIMIT, { "Printed: $printed" }) { listening.containsMatchIn(printed) }
                val port = listening.find(printed)!!.groupValues[1].toInt()
                check(data.string("before") !in printed) { "The program waits for the debugger: $printed" }

                debugger.attach(project, module, uri(data.string("file")), line, port)
                val stopped = awaitStop()
                checkStoppedAt(stopped, line, data.string("file"))
                checkFrames(stopped.frames(), data.getAsJsonArray("frames"))
                check(data.string("before") in printed && data.string("after") !in printed) { "Printed while paused: $printed" }

                resumeToExit(data.int("exitCode"))
                check(program.waitFor(HANG_SECONDS, TimeUnit.SECONDS)) { "The program did not end: $printed" }
                check(program.exitValue() == data.int("exitCode")) { "Exit code ${program.exitValue()}: $printed" }
                check(data.string("after") in printed) { "Printed: $printed" }
            }
        } finally {
            program.destroyForcibly()
            output.toFile().deleteRecursively()
        }
    }
}

/** The processes that run [module], which the Ecstasy Gradle plugin starts with the module's name as an argument. */
private fun programs(module: String): List<ProcessHandle> =
    ProcessHandle.allProcesses().filter { module in it.info().arguments().orElse(emptyArray()) }.toList()

/**
 * X337: Debug of an Ecstasy Application configuration in Gradle mode, in a project made as X303 makes it, runs the
 * module's Gradle task under the debugger, whose program connects to the debug session.
 */
internal fun ParityScenarios.gradleDebugCases() {
    case("X337") { data ->
        gradleProject("X337", data) { project, _ ->
            val module = data.string("module")
            val file = projectRoot.resolve(data.string("moduleFile"))
            Files.writeString(file, data.string("source"))
            // the breakpoint is set in the module's editor, as a user sets it
            val document = open(file, data.string("moduleFile"))
            debugRun(project, module) {
                val line = data.int("breakpointLine")
                debugger.debug(project, module, file.toUri().toString(), line)
                val stopped = awaitStop("Gradle runs the program, which stops at the breakpoint")
                checkStoppedAt(stopped, line, data.string("moduleFile"))
                checkFrames(stopped.frames(), data.getAsJsonArray("frames"))
                // the task's output, the program's included, reaches the Debug console through Gradle, so it may come later
                val paused = awaitConsole("the program's output reaches the Debug console", data.string("before"))
                check(data.string("after") !in paused.string("console")) { "Console while paused: ${paused.string("console")}" }

                // the session runs in the language server, which LSP4IJ stops some seconds after its last open file
                // closes, unless a run or session keeps it: closing the module's editor must leave the session stopped.
                // LSP4IJ decides as the document disconnects: a server it is to stop it marks as stopping at once, before
                // its timer runs. The watch starts once the client has closed the document, so it cannot end before that
                // decision on any machine; on a slow one it can only take longer to show a stop.
                val server = protocol.server()
                discard(document)
                val watched = TimeSource.Monotonic.markNow()
                while (watched.elapsedNow() < LSP4IJ_STOP_DELAY) {
                    val status = with(driver) { server.getServerStatus().name() }
                    check(status == "started") { "LSP4IJ stops the language server the debug session runs in: $status" }
                    Thread.sleep(100)
                }
                val kept = JsonParser.parseString(debugger.state(project, module)).asJsonObject
                check(kept["suspended"]?.asBoolean == true) { "The session did not outlive the module's editor: $kept" }

                // a line typed in the Debug console goes to the program through Gradle
                debugger.resume(project, module)
                awaitConsole("the program asks for a line", data.string("prompt"))
                with(driver) { utility(TourProbe::class) }.typeInConsole(data.string("input") + "\n", true)
                val ended = debugger.awaitState(project, module, "the program reads the line and exits", HANG_LIMIT) { it.has("exitCode") }
                check(ended.int("exitCode") == data.int("exitCode")) { "Debug session: $ended" }
                awaitConsole("the rest of the program's output reaches the Debug console", data.string("after"))
            }

            open(file, data.string("moduleFile"))
            debugRun(project, module) {
                debugger.debug(project, module, file.toUri().toString(), data.int("breakpointLine"))
                awaitStop("the program of the second session stops at the breakpoint")
                val programs = programs(module)
                check(programs.isNotEmpty()) { "No process runs $module" }
                debugger.stopSession(project, module)
                awaitUi("Stop ends the program that Gradle runs", HANG_LIMIT) { programs.none(ProcessHandle::isAlive) }
            }
        }
    }
}

/**
 * X338: Debug of an Ecstasy Application configuration in command-line mode runs the module with `xtc run` under the
 * debugger, whose program connects to the debug session. `xtc run --deduce` finds the module by its name in the project
 * directory, whose root has the other cases' sources, so the module is written there, and its compiled form goes next
 * to it, or in `build` when the root has one; the playbook puts the XDK built from this tree on the IDE's PATH.
 */
internal fun ParityScenarios.commandLineDebugCases() {
    case("X338") { data ->
        val module = data.string("module")
        val file = projectRoot.resolve(data.string("file"))
        val compiled = data.strings("compiled").map(projectRoot::resolve)
        compiled.plusElement(file).forEach { check(!Files.exists(it)) { "X338 needs a project root without $it" } }
        Files.writeString(file, data.string("source"))
        val project = with(driver) { singleProject() }
        val line = data.int("breakpointLine")
        // the breakpoint is set in the module's editor, as a user sets it
        val document = open(file, data.string("file"))
        try {
            debugRun(project, module) {
                debugger.debugCommandLine(project, module, file.toUri().toString(), line)
                val stopped =
                    debugger.awaitState(project, module, "xtc runs the program, which stops at the breakpoint", HANG_LIMIT) {
                        it["suspended"]?.asBoolean == true || it.has("exitCode")
                    }
                check(stopped["suspended"]?.asBoolean == true) { "The session ended without stopping: $stopped" }
                checkStoppedAt(stopped, line, data.string("file"))
                checkFrames(stopped.frames(), data.getAsJsonArray("frames"))
                // the command's output, the program's included, reaches the Debug console as the process prints it
                val paused = awaitConsole("the program's output reaches the Debug console", data.string("before"))
                check(data.string("after") !in paused.string("console")) { "Console while paused: ${paused.string("console")}" }

                resumeToExit(data.int("exitCode"))
                awaitConsole("the rest of the program's output reaches the Debug console", data.string("after"))
            }
        } finally {
            // the module was not edited; reloading it after xtc run wrote beside it reads it on the EDT unlocked
            closeEditor(document)
            Files.deleteIfExists(file)
            compiled.forEach(Files::deleteIfExists)
            refresh(projectRoot)
        }
    }
}

/**
 * X351, registered after X350 in catalog order: an embedded run in a project whose Gradle model is imported takes the
 * method, arguments and JVM options of the module's xtcRun from the model, says so in its output and leaves out a Java
 * debugger's agent; it says that it is on the interpreter, where xtcRun asks for the JIT; the run configuration's own
 * arguments win.
 */
internal fun ParityScenarios.gradleRunCases() {
    case("X351") { data ->
        // Gradle's project cache, which holds the imported model, as X129's and X348's
        val cache = projectRoot.resolve(".gradle")
        val report = cache.resolve("xtc/lsp-model.json")
        check(!Files.exists(report)) { "X351 needs a project root without $report" }
        val made = !Files.exists(cache)
        val module = data.string("module")
        val file = data.string("file")
        val document = open(file, data.string("source"))
        val project = with(driver) { singleProject() }
        val tests = with(driver) { utility(TestRunProbe::class) }

        fun projects() = JsonParser.parseString(tests.gradleProjects(project)).asJsonObject
        try {
            // the model that an import writes, which the plugin gives the language server once no explicit modules replace it
            Files.createDirectories(report.parent)
            Files.writeString(report, workspaceModel(data["model"], directory))
            configure(null)
            awaitUi("the model's Gradle projects", HANG_LIMIT, errorMessage = { projects().toString() }) {
                projects()[module]?.asString == data.string("project")
            }
            clean(document)
            embedded { execution, _ ->
                fun run(
                    arguments: String,
                    message: String,
                ): String = execution.runToExit(project, module, uri(file), arguments, message, 0)

                // no method or arguments of its own: Gradle's, its JVM options but the debugger's agent, as it says
                val taken = run("", "the embedded run with Gradle's settings finishes")
                listOf("fromGradle", "leftOut", "interpreted", "output").forEach { check(data.string(it) in taken) { taken } }
                // its own arguments win, with Gradle's method
                val own = run(data.strings("args").joinToString(","), "the embedded run with its own arguments finishes")
                listOf("ownFromGradle", "ownOutput").forEach { check(data.string(it) in own) { own } }
                check(data.string("output") !in own) { own }
            }
        } finally {
            Files.deleteIfExists(report)
            if (made) cache.toFile().deleteRecursively()
            configure(emptyList())
        }
    }
}

/**
 * X366, registered after X365 in catalog order: a project whose Gradle build has another XDK than the bundled one builds
 * and runs with Gradle once its model is imported, and the notice, the Build and Run page and Select Ecstasy Build Mode
 * say which XDK it builds with, while a project on the bundled XDK beside it builds and runs embedded. An IntelliJ project
 * has one language server and one build mode, which a folder on another XDK takes to Gradle for all of it, so the build
 * on the other XDK is a project of its own, beside the playbook's in the same IDE, as VS Code has it a folder of its
 * window: its build mode, its notice and IntelliJ's import of its Gradle build are its own. The build on the bundled XDK
 * is at the playbook's project root, whose model the Compiler page imports.
 */
internal fun ParityScenarios.otherXdkCases() {
    case("X366") { data ->
        val rootEntries = data.strings("rootEntries").map(projectRoot::resolve)
        rootEntries.forEach { check(!Files.exists(it)) { "X366 needs a project root without ${projectRoot.relativize(it)}" } }
        // the embedded build's output at the project root, which BundledXdk's run writes, unless an earlier case's is there
        val madeOutput = !Files.exists(projectRoot.resolve(data.string("embeddedOutput")))
        val builds = XdkBuilds(data)
        val project = with(driver) { singleProject() }
        val execution = with(driver) { utility(EmbeddedExecutionProbe::class) }
        val otherRoot = builds.otherRoot(projectRoot)
        check(!Files.exists(otherRoot)) { "X366 needs no $otherRoot" }
        val previous = mode(execution, project, "EMBEDDED")
        var other: Project? = null
        val opened = mutableListOf<ParityWorkspace.Document>()
        val failure =
            runCatching {
                builds.makeXdks(projectRoot)
                // the Gradle model, which the plugin gives the language server without explicit modules
                configure(null)
                with(driver) { withContext(OnDispatcher.EDT) { utility(CompilerSettingsPage::class).useBuildModel(project) } }
                opened += importBundledXdk(builds)
                writeXdkBuild(builds, data.getAsJsonObject("other"), data.string("otherVersion"), otherRoot)
                val opened = with(driver) { openBeside(otherRoot) }.also { other = it }
                val otherProtocol = ClientProtocol(driver) { opened }
                importOtherXdk(builds, execution, opened, otherProtocol)
                checkGradleReason(builds, opened, otherProtocol)
                // the project on the bundled XDK still builds and runs embedded, beside the one on the other XDK
                runBundledXdk(builds, execution, project)
                runOtherXdk(data, execution, opened)
            }.exceptionOrNull()
        // each step on its own, the case's runs and imports first, which would write into the projects as they go
        val cleanup =
            cleanupSteps(
                "Ending the case's runs and its imports" to { endWork(execution, listOfNotNull(other, project)) },
                // also one whose open outlasted a wait that gave up, which other stays null for
                "Closing the project on the other XDK" to { with(driver) { closeBeside(otherRoot) } },
                "Removing the project on the other XDK" to {
                    otherRoot.toFile().deleteRecursively()
                    changed(otherRoot)
                },
                "Closing the case's editors" to { opened.forEach(::closeEditor) },
                "Setting the build mode back" to { mode(execution, project, previous) },
                // the playbook's project, which builds with Gradle at no point of the case: its build is on the bundled XDK
                "Removing the case's builds and the model" to { removeXdkBuilds(data, builds, madeOutput, project) },
            )
        if (failure != null) {
            cleanup?.let(failure::addSuppressed)
            throw failure
        }
        cleanup?.let { throw it }
    }
}

/**
 * X367, registered after X366 in catalog order: in a project whose Gradle build makes a resource, Build Project, Run and
 * Debug with the embedded compiler have Gradle make it, and copy the other resources, first.
 */
internal fun ParityScenarios.gradleInputCases() {
    case("X367") { data ->
        fun inputProject(
            execution: EmbeddedExecutionProbe,
            folder: Path,
        ): Project {
            val root = createdProject(execution, folder, data)
            Files.writeString(root.resolve("build.gradle.kts"), data.string("build"), StandardOpenOption.APPEND)
            val (page, resource) = data.strings("first")
            listOf("page" to page, "resource" to resource, "moduleFile" to data.string("source")).forEach { (file, text) ->
                val path = root.resolve(data.string(file))
                Files.createDirectories(path.parent)
                Files.writeString(path, text)
            }
            return with(driver) { openBeside(root) }
        }
        besideGradleProject(data, ::inputProject) { execution, project, root ->
            val module = data.string("module")
            val file = root.resolve(data.string("moduleFile"))

            fun write(
                path: String,
                text: String,
            ) = root.resolve(data.string(path)).let {
                Files.writeString(it, data.string(text))
                changed(it)
            }

            fun run(
                output: String,
                message: String,
            ) {
                val text = execution.runToExit(project, module, file.toUri().toString(), "", message, 0)
                check((data.strings("ran") + data.string(output)).all { it in text }) { text }
            }
            mode(execution, project, "EMBEDDED")
            connect(project, file, data.string("moduleFile"))
            with(driver) { withContext(OnDispatcher.EDT) { utility(CompilerSettingsPage::class).useBuildModel(project) } }
            importModel(project, data.string("project"))

            val built = execution.build(project)
            checkBuilt(built)
            check(data.strings("ran").all { it in built.string("text") }) { built.string("text") }
            run("firstOutput", "the first run finishes")
            write("page", "editedPage")
            run("editedPageOutput", "the run after an edit of what Gradle makes the resource from finishes")
            write("resource", "editedResource")
            run("editedResourceOutput", "the run after an edit of a resource finishes")
            write("moduleFile", "editedSource")
            run("editedSourceOutput", "the run after an edit of the module finishes")

            debugRun(project, module) {
                val line = data.int("breakpointLine")
                debugger.debug(project, module, file.toUri().toString(), line)
                val stopped = awaitStop()
                checkStoppedAt(stopped, line, data.string("moduleFile"))
                checkFrames(stopped.frames(), data.getAsJsonArray("frames"))
                resumeToExit(data.int("exitCode"), data.string("editedSourceOutput"))
            }

            write("page", "brokenPage")
            val failed = execution.build(project)
            check(failed["errors"].asBoolean) { "The build whose Gradle task fails: $failed" }
            check(data.strings("failure").all { it in failed.string("text") }) { failed.string("text") }
        }
    }
}

/**
 * X368, registered after X367 in catalog order: a run in Gradle mode, which the language server has Gradle do, takes typed
 * input and a stop, and Gradle's daemon outlives the server. The build's own JVM options give it a daemon that no other case
 * started.
 */
internal fun ParityScenarios.gradleInteractionCases() {
    case("X368") { data ->
        val module = data.string("module")
        val settings = projectRoot.resolve(data.string("gradleFile"))
        val properties = projectRoot.resolve("gradle.properties")
        val invocations = projectRoot.resolve(data.string("invocations"))
        val files = listOf(settings, properties, invocations)
        files.forEach { check(!Files.exists(it)) { "X368 needs a project root without $it" } }
        openModule(data)
        embedded { execution, project ->
            val console = with(driver) { utility(TourProbe::class) }

            /** Runs the module, types [line] once the program asks for it, and waits until [until] holds, as [message] says. */
            fun answer(
                line: String,
                message: String,
                until: () -> Boolean,
            ): String {
                execution.run(project, module, uri(data.string("file")), "")
                awaitUi("$message: the program asks", HANG_LIMIT) { data.string("prompt") in execution.output(module) }
                awaitUi("the Run window shows the run of $module") { execution.show(project, module) }
                console.typeInConsole(line + "\n", false)
                awaitUi(message, HANG_LIMIT, condition = until)
                return execution.output(module)
            }

            fun ended() = execution.exitCode(module) != Int.MIN_VALUE

            fun daemon(output: String) = checkNotNull(Regex(data.string("daemon")).find(output)) { output }.groupValues[1]

            try {
                Files.writeString(settings, data.string("gradleSource"))
                Files.writeString(properties, data.string("properties"))
                mode(execution, project, "GRADLE")
                val first = answer(data.string("input"), "the run reads the typed line and ends", ::ended)
                check(execution.exitCode(module) == 0 && data.string("greeting") in first) { first }

                answer(data.string("wait"), "the run goes on after its line") { data.string("waiting") in execution.output(module) }
                execution.stop(module)
                awaitUi("Stop ends the run", HANG_LIMIT, condition = ::ended)
                // the run's own end, not that the server knew no such run
                check(execution.exitCode(module) != 0 && "Stopped." !in execution.output(module)) { execution.output(module) }

                val previous = protocol.server().getCurrentProcessId()
                protocol.server().restart()
                protocol.awaitRestart("the language server restarts", previous)
                awaitUi("the restarted server has started", HANG_LIMIT) { protocol.serverStatus() == "started" }
                val again = answer(data.string("input"), "the run after the restart ends", ::ended)
                check(execution.exitCode(module) == 0) { again }
                check(daemon(again) == daemon(first)) { "Gradle's daemon outlives the language server that started it: $first$again" }
                val calls = Files.readAllLines(invocations).filter(String::isNotBlank)
                check(calls.size == 3 && calls.all { data.string("gradleRun") in it }) { "$calls" }
            } finally {
                files.forEach(Files::deleteIfExists)
            }
        }
    }
}

/**
 * Runs each of [steps], a cleanup's, on its own, so that one that fails leaves the next to run, and answers what failed,
 * each as its step names it, as one [PlaybookCleanupFailure], or null when nothing did.
 */
private fun cleanupSteps(vararg steps: Pair<String, () -> Unit>): Throwable? {
    val failures =
        steps.mapNotNull { (what, step) ->
            runCatching(step).exceptionOrNull()?.let { IllegalStateException("$what: ${it.message}", it) }
        }
    return failures.firstOrNull()?.let { first -> PlaybookCleanupFailure(first).apply { failures.drop(1).forEach(::addSuppressed) } }
}

/**
 * The project on the bundled XDK, at the project root, with its model imported, whose project reaches the plugin, and its
 * module open, so that the project's server runs and says how it builds; answers the module's document.
 */
private fun ParityWorkspace.importBundledXdk(builds: XdkBuilds): ParityWorkspace.Document {
    val bundled = builds.data.getAsJsonObject("bundled")
    val project = with(driver) { singleProject() }
    writeXdkBuild(builds, bundled, builds.version, projectRoot)
    val document = open(projectRoot.resolve(bundled.string("file")), bundled.string("file"))
    importModel(project, bundled.string("project"))
    check(
        withinOrFail(HANG_LIMIT, "$id: the model's Gradle project of ${bundled.string("module")}") {
            JsonParser
                .parseString(with(driver) { utility(TestRunProbe::class) }.gradleProjects(project))
                .asJsonObject
                .has(bundled.string("module"))
        },
    ) { "The model has no Gradle project of ${bundled.string("module")}; ${Quiescence.stuck}" }
    return document
}

/**
 * The project on the bundled XDK in [project], while the one on the other XDK builds with Gradle beside it: the server
 * gives it no reason, and Build Project and Run use the embedded compiler.
 */
private fun ParityWorkspace.runBundledXdk(
    builds: XdkBuilds,
    execution: EmbeddedExecutionProbe,
    project: Project,
) {
    val bundled = builds.data.getAsJsonObject("bundled")
    // the status of the server that BundledXdk's open module keeps running, not its absence
    val protocol = ClientProtocol(driver) { project }
    check(withinOrFail(HANG_LIMIT, "$id: BundledXdk's server runs") { protocol.serverStatus() == "started" }) {
        "BundledXdk's server: ${protocol.serverStatus()}; ${Quiescence.stuck}"
    }
    val folders = gradleFolders(protocol)
    check(gradleReasons(project).isEmpty() && folders?.isEmpty() == true) {
        "BundledXdk has no reason to build with Gradle: ${gradleReasons(project)}, $folders"
    }
    check(with(driver) { utility(BuildModeProbe::class) }.effective(project) == "EMBEDDED") { "BundledXdk builds embedded" }
    val built = execution.build(project)
    checkBuilt(built)
    check(
        builds.data.string("embeddedBuild") in built.string("text"),
    ) { "The embedded compiler builds BundledXdk: ${built.string("text")}" }
    val embedded =
        execution.runToExit(
            project,
            bundled.string("module"),
            rootUri(bundled.string("file")),
            "",
            "the embedded run of BundledXdk finishes",
            0,
        )
    check(bundled.string("output") in embedded) { embedded }
}

/**
 * The project on the other XDK, [project], with the embedded compiler chosen: IntelliJ imports its Gradle build, which
 * makes its module Gradle's, so that Build Project runs its Gradle tasks; its module opens, whose server [protocol] has
 * it; and the Compiler page imports its model, after which the server says why it builds with Gradle.
 */
private fun ParityWorkspace.importOtherXdk(
    builds: XdkBuilds,
    execution: EmbeddedExecutionProbe,
    project: Project,
    protocol: ClientProtocol,
) {
    val other = builds.data.getAsJsonObject("other")
    val file = Path.of(project.getBasePath()).resolve(other.string("file"))
    mode(execution, project, "EMBEDDED")
    importGradleBuild(project, other.string("project"))
    with(driver) {
        withContext(OnDispatcher.EDT) { utility(ProjectLifecycle::class).show(project, file.toString()) }
        withContext(OnDispatcher.EDT) { utility(CompilerSettingsPage::class).useBuildModel(project) }
    }
    awaitOpened(protocol, file, other.string("file"))
    importModel(project, other.string("project"))
    check(
        withinOrFail(HANG_LIMIT, "$id: the server says why ${other.string("project")} builds with Gradle") {
            gradleReasons(project).isNotEmpty()
        },
    ) { "No reason to build with Gradle: ${gradleFolders(protocol)}; ${Quiescence.stuck}" }
}

/**
 * Opens [file] in an editor of [project], a project beside the playbook's, and waits until its language server has
 * started and has the file, as [what] names it.
 */
private fun ParityWorkspace.connect(
    project: Project,
    file: Path,
    what: String,
) {
    with(driver) { withContext(OnDispatcher.EDT) { utility(ProjectLifecycle::class).show(project, file.toString()) } }
    awaitOpened(ClientProtocol(driver) { project }, file, what)
}

/** Waits until the server of [protocol] has started and LSP4IJ has opened [file] in it, as [what] names it. */
private fun ParityWorkspace.awaitOpened(
    protocol: ClientProtocol,
    file: Path,
    what: String,
) = check(
    withinOrFail(HANG_LIMIT, "$id: LSP4IJ opens $what") {
        // the server's start first, which the wait watches, as server() would wait out the hang's bound for one
        protocol.serverStatus() == "started" && protocol.server().getOpenedDocuments().any { it.getFile().getPath() == file.toString() }
    },
) { "LSP4IJ has not opened $what; ${Quiescence.stuck}" }

/**
 * The project on the other XDK, [project], in Gradle mode: Build Project runs its Gradle tasks through IntelliJ's
 * Gradle integration, which compile the module again, and not the embedded compiler; and Run goes through Gradle's
 * runXtc, which runs the module with the other XDK, which it extracted.
 */
private fun ParityWorkspace.runOtherXdk(
    data: JsonObject,
    execution: EmbeddedExecutionProbe,
    project: Project,
) {
    val root = Path.of(project.getBasePath())
    val other = data.getAsJsonObject("other")
    // what the module's compile writes, which it writes again only if it compiles
    val artifact = root.resolve(other.string("artifact"))
    Files.deleteIfExists(artifact)
    changed(artifact)
    val state = gradleBuild(execution, project)
    check(!state["aborted"].asBoolean && !state["errors"].asBoolean && state["tasks"].asInt > 0) {
        "Build Project did not build the project's modules: $state"
    }
    check(EMBEDDED_TITLE !in state.strings("titles") && data.string("embeddedBuild") !in state.string("text")) {
        "The embedded compiler must not build ${other.string("project")}: $state"
    }
    check(ran(state, GRADLE_COMPILE)) { "Gradle compiled ${other.string("module")} for Build Project: $state" }
    check(Files.exists(artifact)) { "Gradle's compile wrote ${other.string("artifact")}: $state" }
    val run =
        execution.runToExit(
            project,
            other.string("module"),
            root.resolve(other.string("file")).toUri().toString(),
            "",
            "the Gradle run of ${other.string("module")} finishes",
            0,
        )
    check(other.string("output") in run) { run }
    ZipFile(root.resolve(other.string("javatools")).toFile()).use { jar ->
        check(jar.getEntry(data.string("marker")) != null) { "The Gradle run extracted the other XDK, whose javatools.jar has the marker" }
    }
}

/**
 * Build Project of [project], whose Gradle build IntelliJ imported, waited for while the IDE works, and how it ended, with
 * what the Build tool window showed: Gradle's output, a line for each of its tasks.
 */
private fun ParityWorkspace.gradleBuild(
    execution: EmbeddedExecutionProbe,
    project: Project,
): JsonObject {
    execution.startBuild(project)
    var state = JsonObject()
    check(
        withinOrFail(HANG_LIMIT, "$id: Build Project ends") {
            state = JsonParser.parseString(execution.buildState()).asJsonObject
            state["done"].asBoolean
        },
    ) { "Build Project did not end: $state; ${Quiescence.stuck}" }
    return state
}

/** IntelliJ's own import of the Gradle build at [project]'s root, which makes its modules Gradle's, waited for. */
private fun ParityWorkspace.importGradleBuild(
    project: Project,
    what: String,
) = with(driver) {
    val imports = utility(GradleImportsProbe::class)
    withContext(OnDispatcher.EDT) { imports.link(project) }
    check(withinOrFail(HANG_LIMIT, "$id: IntelliJ imports the Gradle build of $what") { imports.imported(project) }) {
        "IntelliJ did not import the Gradle build of $what; ${Quiescence.stuck}"
    }
}

/** X366's Gradle builds: this tree's XDK version and wrapper, the XDK that xdk:installDist put in this tree, and the case's repository of XDKs. */
private class XdkBuilds(
    val data: JsonObject,
) {
    val tree: Path =
        Path
            .of(System.getProperty("xtc.playbook.scenarios"))
            .parent.parent.parent.parent
    val version: String =
        checkNotNull(
            Regex(data.string("versionPattern"), RegexOption.MULTILINE)
                .find(Files.readString(tree.resolve(data.string("versionFile"))))
                ?.groupValues
                ?.get(1),
        ) { "An XDK version in ${data.string("versionFile")}" }

    /**
     * The first ten digits of the commit and the branch that this tree's installed javatools.jar was built at, as its
     * build information names them, which the other XDK's javatools keeps, as the case adds only its marker: what the
     * server's reason names the other XDK's build by.
     */
    val built: List<String> by lazy {
        val info =
            ZipFile(tree.resolve(data.string("installed")).resolve(JAVATOOLS_JAR).toFile()).use { jar ->
                Properties().apply { jar.getInputStream(jar.getEntry("build-info.properties")).use(::load) }
            }
        val commit = info.getProperty("git.commit").orEmpty()
        val branch = info.getProperty("git.status").orEmpty()
        check(Regex("[0-9a-f]{7,64}").matches(commit) && branch.isNotBlank()) {
            "X366 needs an installed XDK whose build information names its commit and branch: $info"
        }
        listOf(commit.take(10), branch)
    }

    /** The other XDK's repository, beside the project rather than in it. */
    fun repository(projectRoot: Path): Path = projectRoot.parent.resolve("X366-${data.string("repository")}")

    /** The root of the project on the other XDK, beside the playbook's project as the repository is. */
    fun otherRoot(projectRoot: Path): Path = projectRoot.parent.resolve("X366-${data.getAsJsonObject("other").string("project")}")

    /**
     * Makes both XDKs in [repository] from this tree's, as xdk:installDist put it in the catalog's `installed`: this
     * tree's version, the XDK that the language server bundles, and the other, as VS Code's case makes them; the Ecstasy plugin
     * comes from mavenLocal.
     */
    fun makeXdks(projectRoot: Path) {
        val installed = tree.resolve(data.string("installed"))
        check(Files.isRegularFile(installed.resolve("javatools/javatools.jar"))) {
            "X366 makes its XDKs from ${data.string("installed")}; run ./gradlew xdk:installDist first"
        }
        requireMavenLocal("X366", data.strings("mavenLocal"), version)
        caseXdk(installed, repository(projectRoot), version, data.string("pom"))
        caseXdk(
            installed,
            repository(projectRoot),
            data.string("otherVersion"),
            data.string("pom"),
            data.string("marker") to data.string("markerText"),
        )
    }
}

/** The URI of [file] under the project root. */
private fun ParityWorkspace.rootUri(file: String): String = projectRoot.resolve(file).toUri().toString()

/** Why the server says [project] builds and runs with Gradle, as the plugin keeps it. */
private fun ParityWorkspace.gradleReasons(project: Project): List<String> =
    with(driver) {
        JsonParser.parseString(utility(BuildModeProbe::class).reasons(project)).asJsonArray.map { it.asString }
    }

/**
 * The reasons of the folders that the server of [protocol] builds and runs with Gradle, as its status says: none when the
 * project has no server, as LSP4IJ stops it once the project's last Ecstasy file has closed, which reads the model again
 * as it starts; null while the server starts or stops, or gives no status, which a check takes as not known.
 */
private fun gradleFolders(protocol: ClientProtocol): List<String>? =
    when (protocol.serverStatus()) {
        "started" ->
            runCatching { protocol.status()["gradleFolders"] }
                .getOrNull()
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.entrySet()
                ?.map { it.value.asString }

        null, "stopped" -> emptyList()

        else -> null
    }

/** Writes the Gradle build of [build], one of X366's projects, at [root], on the XDK [xdk], with this tree's wrapper. */
private fun ParityWorkspace.writeXdkBuild(
    builds: XdkBuilds,
    build: JsonObject,
    xdk: String,
    root: Path,
) {
    val data = builds.data
    val repository = builds.repository(projectRoot).toUri().toString()
    val files =
        mapOf(
            "settings.gradle.kts" to SharedScenarios.text(data.string("settings"), build.string("project"), repository),
            "build.gradle.kts" to SharedScenarios.text(data.string("build"), builds.version, xdk, build.string("module")),
            build.string("file") to build.string("source"),
        )
    files.forEach { (file, text) ->
        Files.createDirectories(root.resolve(file).parent)
        Files.writeString(root.resolve(file), text)
    }
    data.strings("wrapper").forEach { file ->
        Files.createDirectories(root.resolve(file).parent)
        Files.copy(builds.tree.resolve(file), root.resolve(file), StandardCopyOption.REPLACE_EXISTING)
    }
    if (!System.getProperty("os.name").startsWith("Windows")) check(root.resolve("gradlew").toFile().setExecutable(true))
    (files.keys + data.strings("wrapper")).forEach { changed(root.resolve(it)) }
}

/**
 * Imports the Gradle model of the build at [project]'s root, as the Compiler page's Refresh Gradle Model does, and
 * publishes it, as [what] names it.
 */
private fun ParityWorkspace.importModel(
    project: Project,
    what: String,
) {
    val page = with(driver) { withContext(OnDispatcher.EDT) { utility(CompilerImportPage::class).open(project) } }
    try {
        val before = page.description()
        with(driver) { withContext(OnDispatcher.EDT) { page.click("Refresh Gradle Model") } }
        check(
            withinOrFail(HANG_LIMIT, "$id: the import of $what ends") { page.description().let { it != before && "Last import:" in it } },
        ) {
            "The import of $what: ${page.description()}; ${Quiescence.stuck}"
        }
        check(IMPORTED in page.description()) { "The import of $what: ${page.description()}" }
        // the imported model, which the plugin gives the language server
        with(driver) { withContext(OnDispatcher.EDT) { utility(CompilerSettingsPage::class).refreshBuildModel(project) } }
    } finally {
        with(driver) { withContext(OnDispatcher.EDT) { page.closePage() } }
    }
}

/**
 * Checks what says why [project], on another XDK, builds with Gradle: the server's reason and, by [protocol], its status,
 * the notice, which the project is given as the session's first of it, the Build and Run page, and Select Ecstasy Build
 * Mode's popup, from its module's editor, each naming the other XDK's build as [builds] has it.
 */
private fun ParityWorkspace.checkGradleReason(
    builds: XdkBuilds,
    project: Project,
    protocol: ClientProtocol,
) {
    val data = builds.data

    fun said(key: String) = SharedScenarios.text(data.string(key), *builds.built.toTypedArray())
    val reason = gradleReasons(project).single()
    check(reason.startsWith(said("reason"))) { reason }
    check(gradleFolders(protocol) == listOf(reason)) { "The server's status: ${gradleFolders(protocol)}" }
    with(driver) {
        val modes = utility(BuildModeProbe::class)
        check(modes.effective(project) == "GRADLE") { "${data.getAsJsonObject("other").string("project")} builds with Gradle" }

        fun notices() = JsonParser.parseString(modes.notices(project, data.string("noticeTitle"))).asJsonArray.map { it.asString }
        check(
            withinOrFail(HANG_LIMIT, "$id: the notice says why the project builds with Gradle") {
                notices().any {
                    said("intellijNotice") in
                        it
                }
            },
        ) {
            "The notices: ${notices()}; ${Quiescence.stuck}"
        }
        val page = JsonParser.parseString(withContext(OnDispatcher.EDT) { modes.page(project) }).asJsonObject
        val choices = page.getAsJsonObject("choices").entrySet().associate { it.key to it.value.asBoolean }
        check(choices.filterValues { !it }.keys == setOf(EMBEDDED_CHOICE)) { "The page's choices: $choices" }
        check(page.getAsJsonArray("comments").any { reason in it.asString }) { "The page's comments: ${page["comments"]}" }
        val rows = buildModes(project, Path.of(data.getAsJsonObject("other").string("file")))
        dismissPopups()
        check(rows.any { it.startsWith(said("popup")) }) { "Select Ecstasy Build Mode: $rows" }
    }
}

/**
 * Shows Select Ecstasy Build Mode from the editor of [file] in the window of [project], a project beside the playbook's,
 * as Tools | Select Ecstasy Build Mode does there, and answers the popup's rows once it shows them.
 */
private fun ParityWorkspace.buildModes(
    project: Project,
    file: Path,
): List<String> =
    with(driver) {
        val frame = ui.ideFrames().list().single { it.project?.getBasePath() == project.getBasePath() }
        val editor = frame.codeEditorForFile(file.fileName.toString())
        val popup = utility(NativePopupChoices::class)
        focusEditor(editor, frame)
        invokeAction(SELECT_BUILD_MODE, now = false, component = editor.component)
        var rows: List<String>? = null
        check(
            withinOrFail(HANG_LIMIT, "$id: Select Ecstasy Build Mode shows its choices") {
                rows = withContext(OnDispatcher.EDT) { popup.listRows() }
                rows != null
            },
        ) { "No Select Ecstasy Build Mode popup; ${Quiescence.stuck}" }
        rows.orEmpty()
    }

/**
 * Chooses the build mode that [choice] names in Select Ecstasy Build Mode, from the editor of [file] in [project]'s window,
 * as a user chooses it there, and waits until Build and Run use [effective], EMBEDDED or GRADLE.
 */
private fun ParityWorkspace.chooseBuildMode(
    project: Project,
    file: Path,
    choice: String,
    effective: String,
) {
    val rows = buildModes(project, file)
    with(driver) {
        check(withContext(OnDispatcher.EDT) { utility(NativePopupChoices::class).chooseListRowNamed(choice) }) {
            "No $choice in Select Ecstasy Build Mode: $rows"
        }
        val modes = utility(BuildModeProbe::class)
        awaitUi("Build and Run use the ${choice.lowercase()} mode", HANG_LIMIT) { modes.effective(project) == effective }
    }
}

/**
 * Ends what of the case still runs in [projects], which would write into them as it goes: their runs' processes, and an
 * import of the Gradle model, which it cancels; and waits until they have ended.
 */
private fun ParityWorkspace.endWork(
    execution: EmbeddedExecutionProbe,
    projects: List<Project>,
) {
    with(driver) {
        val progress = utility(ProgressUi::class)
        projects.forEach { project ->
            utility(BuildModeProbe::class).endRuns(project)
            // the import's Cancel, which its progress's panel shows
            if (withContext(OnDispatcher.EDT) { progress.visible(project, IMPORT_TITLE) }) {
                withContext(OnDispatcher.EDT) {
                    progress.show(project)
                    progress.cancel(project, IMPORT_TITLE)
                    progress.hide(project)
                }
            }
        }
        check(
            withinOrFail(HANG_LIMIT, "$id: the case's runs and imports end") {
                projects.all { project ->
                    JsonParser.parseString(execution.active(project)).asJsonObject["runs"].asInt == 0 &&
                        !withContext(OnDispatcher.EDT) { progress.visible(project, IMPORT_TITLE) }
                }
            },
        ) { "The case's runs or imports still run: ${projects.map(execution::active)}; ${Quiescence.stuck}" }
    }
}

/**
 * Removes X366's build at the root of [project], the playbook's, the embedded build's output when the case [madeOutput],
 * or else the bundled module's in it, the case's repository of XDKs, and the model.
 */
private fun ParityWorkspace.removeXdkBuilds(
    data: JsonObject,
    builds: XdkBuilds,
    madeOutput: Boolean,
    project: Project,
) {
    val output = projectRoot.resolve(data.string("embeddedOutput"))
    if (madeOutput) {
        output.toFile().deleteRecursively()
    } else {
        Files.deleteIfExists(output.resolve("lib/${data.getAsJsonObject("bundled").string("module")}.xtc"))
    }
    changed(output)
    removeRootEntries(data)
    builds.repository(projectRoot).toFile().deleteRecursively()
    with(driver) { withContext(OnDispatcher.EDT) { utility(CompilerSettingsPage::class).clearProjectGraph(project) } }
    configure(emptyList(), project)
    refreshBuildModel(project)
}

/**
 * Publishes the XDK that xdk:installDist put in [installed] to the Maven repository [repository] as [version]: a
 * distribution archive, as publishLocal makes it, whose entries are in `xdk-<version>`, with the Unix modes of its files,
 * the launchers' among them, and the POM that [pom] gives for the version. With a [marker], its javatools.jar has that
 * file and its text too, which makes it another XDK for the language server, as the revision of javatools.jar is one of
 * what it compares.
 */
private fun caseXdk(
    installed: Path,
    repository: Path,
    version: String,
    pom: String,
    marker: Pair<String, String>? = null,
) {
    val target = Files.createDirectories(repository.resolve("org/xtclang/xdk/$version"))
    val archive = target.resolve("xdk-$version.zip")
    FileSystems.newFileSystem(archive, POSIX_ZIP + ("create" to "true")).use { zip ->
        Files.walk(installed).use { paths -> paths.filter(Files::isRegularFile).toList() }.forEach { file ->
            val name = installed.relativize(file).joinToString("/")
            val entry = zip.getPath("xdk-$version", name)
            Files.createDirectories(entry.parent)
            val bytes = Files.readAllBytes(file)
            Files.write(entry, if (marker != null && name == JAVATOOLS_JAR) withEntry(bytes, marker) else bytes)
            Files.setPosixFilePermissions(entry, Files.getPosixFilePermissions(file))
        }
    }
    val launchers =
        Files.list(installed.resolve("bin")).use { files ->
            files.toList().associate {
                it.fileName.toString() to
                    Files.getPosixFilePermissions(it)
            }
        }
    check(launcherModes(archive) == launchers) { "The XDK $version's launchers lost their modes: ${launcherModes(archive)}" }
    Files.writeString(target.resolve("xdk-$version.pom"), SharedScenarios.text(pom, version))
}

/** The Unix modes of the launchers in the XDK [archive]'s `bin`, by their names. */
private fun launcherModes(archive: Path): Map<String, Set<PosixFilePermission>> =
    FileSystems.newFileSystem(archive, POSIX_ZIP).use { zip ->
        Files.walk(zip.getPath("/")).use { paths ->
            paths
                .filter { it.parent?.fileName?.toString() == "bin" && Files.isRegularFile(it) }
                .toList()
                .associate { it.fileName.toString() to Files.getPosixFilePermissions(it) }
        }
    }

/** The XDK's javatools.jar, by its path in the XDK. */
private const val JAVATOOLS_JAR = "javatools/javatools.jar"

/** The jar [jar] with the [entry] file and its text added, after its own entries. */
private fun withEntry(
    jar: ByteArray,
    entry: Pair<String, String>,
): ByteArray {
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { copy ->
        ZipInputStream(jar.inputStream()).use { input ->
            generateSequence { input.nextEntry }.forEach {
                copy.putNextEntry(ZipEntry(it.name))
                input.copyTo(copy)
                copy.closeEntry()
            }
        }
        copy.putNextEntry(ZipEntry(entry.first))
        copy.write(entry.second.toByteArray())
        copy.closeEntry()
    }
    return bytes.toByteArray()
}

/** A zip file system's options that read and keep its entries' Unix modes. */
private val POSIX_ZIP = mapOf("enablePosixFileAttributes" to "true")

/** How the Compiler page says that a Gradle import succeeded. */
private const val IMPORTED = "Ecstasy compiler inputs imported."

/** The progress of the Compiler page's Refresh Gradle Model. */
private const val IMPORT_TITLE = "Refresh Ecstasy compiler paths"

/** The Build tool window's title of the embedded compiler's Build Project. */
private const val EMBEDDED_TITLE = "Build Ecstasy Modules"

/** The Build and Run page's choice that a project on another XDK does not have, and Select Ecstasy Build Mode's row of it. */
private const val EMBEDDED_CHOICE = "Embedded compiler"

/** Select Ecstasy Build Mode's row of the Gradle mode. */
private const val GRADLE_CHOICE = "Gradle"

/** Select Ecstasy Build Mode's row of the automatic mode. */
private const val AUTOMATIC_CHOICE = "Automatic (Gradle when the project has a Gradle build)"

/** Tools › Select Ecstasy Build Mode. */
private const val SELECT_BUILD_MODE = "xtc.selectBuildMode"

/**
 * Whether the Gradle build of a Build Project, [built], ran [task]: Gradle's output in the Build tool window has the task's
 * line without an outcome, such as UP-TO-DATE or NO-SOURCE, which a task that did not run has after its name; or the
 * build cache had the task's output, of an earlier build of the same inputs.
 */
private fun ran(
    built: JsonObject,
    task: String,
): Boolean = built.string("text").lines().any { it.trim() in setOf("> Task $task", "> Task $task FROM-CACHE") }

/** The Gradle task that compiles a project's main Ecstasy module. */
private const val GRADLE_COMPILE = ":compileXtc"

/** The Gradle task that compiles a project's Ecstasy test module. */
private const val GRADLE_COMPILE_TESTS = ":compileTestXtc"

/** Where publishLocal publishes the Ecstasy plugin and the XDK. */
private val MAVEN_LOCAL: Path = Path.of(System.getProperty("user.home"), ".m2", "repository")

/** Checks that mavenLocal has each of [artifacts] at [version], which case [id] builds with, as publishLocal puts them there. */
internal fun requireMavenLocal(
    id: String,
    artifacts: List<String>,
    version: String,
) = artifacts.forEach { artifact ->
    check(Files.isDirectory(MAVEN_LOCAL.resolve(artifact).resolve(version))) {
        "$id builds with $artifact $version from mavenLocal; run ./gradlew publishLocal first"
    }
}

/** Removes [data]'s root entries, which its case made at the project root, and its shared directories once nothing else is in them. */
internal fun ParityWorkspace.removeRootEntries(data: JsonObject) {
    data.strings("rootEntries").map(projectRoot::resolve).forEach {
        it.toFile().deleteRecursively()
        changed(it)
    }
    // only when nothing else, such as embedded build output, is left in them
    data.strings("sharedDirectories").forEach { projectRoot.resolve(it).toFile().delete() }
}

/**
 * Makes a project with the plugin's project creator, as New Project does, at the project root, where Gradle mode runs
 * Gradle, with the project in Gradle mode, runs [body] with it, and removes it again, once its runs have ended, with
 * the mode as it was. Its build takes the Ecstasy Gradle plugin and XDK last published to mavenLocal.
 */
internal fun ParityWorkspace.gradleProject(
    id: String,
    data: JsonObject,
    body: (Project, EmbeddedExecutionProbe) -> Unit,
) {
    // Gradle mode runs Gradle in the project root, so the project goes there; nothing of it may be there yet,
    // apart from the build directory, which embedded builds share
    val rootEntries = data.strings("rootEntries").map(projectRoot::resolve)
    rootEntries.forEach { check(!Files.exists(it)) { "$id needs a project root without ${projectRoot.relativize(it)}" } }
    val project = with(driver) { singleProject() }
    val execution = with(driver) { utility(EmbeddedExecutionProbe::class) }
    val generated = Files.createTempDirectory("xtc-new-project")
    val previous = mode(execution, project, "GRADLE")
    val failure =
        runCatching {
            createdProject(execution, generated, data).toFile().copyRecursively(projectRoot.toFile())
            projectRoot.resolve("gradlew").toFile().setExecutable(true)
            body(project, execution)
        }.exceptionOrNull()
    val cleanup =
        cleanupSteps(
            "Ending the case's runs" to {
                // on their own first, as a debug test's Gradle run ends after its session: one that still ran would write
                // the project's .gradle again once the root's entries had gone; what is left then is ended
                withinOrFail(HANG_LIMIT, "$id: the case's runs end") {
                    JsonParser.parseString(execution.active(project)).asJsonObject["runs"].asInt == 0
                }
                endWork(execution, listOf(project))
            },
            "Setting the build mode back" to { mode(execution, project, previous) },
            "Removing the case's project" to {
                removeRootEntries(data)
                generated.toFile().deleteRecursively()
            },
        )
    if (failure != null) {
        cleanup?.let(failure::addSuppressed)
        throw failure
    }
    cleanup?.let { throw it }
}

/**
 * Makes [data]'s project in [parent] with the plugin's project creator, as New Project does, and answers its root. Its
 * build takes the Ecstasy Gradle plugin and XDK last published to mavenLocal, which it checks are there.
 */
private fun ParityWorkspace.createdProject(
    execution: EmbeddedExecutionProbe,
    parent: Path,
    data: JsonObject,
): Path {
    val created = JsonParser.parseString(execution.newProject(parent.toString(), data.string("project"))).asJsonObject
    check(created["success"].asBoolean) { created.string("message") }
    val root = parent.resolve(data.string("project"))
    check(root.resolve("gradlew").toFile().setExecutable(true))
    requireBuildable(root, data)
    return root
}

/** Checks that mavenLocal has the Ecstasy Gradle plugin and XDK of the version that the catalog of [data]'s project at [root] names. */
private fun ParityWorkspace.requireBuildable(
    root: Path,
    data: JsonObject,
) {
    val catalog = Files.readString(root.resolve(data.string("catalog")))
    val version = Regex(data.string("versionPattern"), RegexOption.MULTILINE).find(catalog)?.groupValues?.get(1)
    checkNotNull(version) { "An XTC version in ${data.string("catalog")}" }
    requireMavenLocal(id, data.strings("mavenLocal"), version)
}

/**
 * Makes [data]'s project in [folder] through the New Project wizard's pages, as File | New | Project does: its Ecstasy
 * generator, the project's name, location and type, and Create, with the project opened in a new window when IntelliJ
 * asks where; answers the project once its window shows, with the files and the run configuration that the wizard made.
 */
private fun ParityWorkspace.wizardProject(
    execution: EmbeddedExecutionProbe,
    folder: Path,
    data: JsonObject,
): Project =
    with(driver) {
        val tour = utility(TourProbe::class)
        val lifecycle = utility(ProjectLifecycle::class)
        val root = folder.resolve(data.string("project"))
        tour.action("NewProject")
        awaitUi("New Project shows the Ecstasy generator", HANG_LIMIT) { tour.dialogShowing() && tour.selectItem("Ecstasy") }
        // the generator's page, which shows once it is chosen
        awaitUi("the Ecstasy generator's page shows", HANG_LIMIT) { tour.fieldShows("Project type") }
        tour.form("Name", data.string("project"))
        tour.form("Location", folder.toString())
        val type = data.string("projectType")
        check(tour.form("Project type", type) == type) { "New Project makes an $type project unless another is chosen" }
        awaitUi("New Project's Create is enabled", HANG_LIMIT) { tour.buttonEnabled("Create") }
        tour.click("Create")
        // where to open it, when IntelliJ asks: in a new window, beside the playbook's project
        var asked = false
        val project =
            awaitUiNotNull("the new project opens", HANG_LIMIT) {
                if (!asked && tour.buttonEnabled(NEW_WINDOW)) {
                    asked = true
                    tour.click(NEW_WINDOW)
                }
                lifecycle.openAt(root.toString())
            }
        awaitUi(
            "the window of ${data.string("project")} shows",
            HANG_LIMIT,
        ) { withContext(OnDispatcher.EDT) { lifecycle.visible(project) } }
        awaitUi("the wizard makes ${data.string("catalog")}", HANG_LIMIT) { Files.isRegularFile(root.resolve(data.string("catalog"))) }
        check(Files.isExecutable(root.resolve("gradlew"))) { "The wizard's gradlew is executable" }
        requireBuildable(root, data)
        // the wizard's run configuration of the module, which it selects
        val selected = JsonParser.parseString(execution.selectedConfiguration(project)).asJsonObject
        check(selected.string("name") == "Run ${data.string("module")}" && selected.string("module") == data.string("module")) {
            "The wizard selects a run configuration of ${data.string("module")}: $selected"
        }
        project
    }

/** The button of IntelliJ's question where to open a new project that opens it in a window of its own. */
private const val NEW_WINDOW = "New Window"

/** Waits until the module's debug session satisfies [accept], and returns that state. */
private fun DebugSessionProbe.awaitState(
    project: Project,
    module: String,
    message: String,
    timeout: Duration,
    accept: (JsonObject) -> Boolean,
): JsonObject {
    var state = JsonObject()
    awaitUi(message, timeout, { "Debug session: $state" }) {
        state = JsonParser.parseString(state(project, module)).asJsonObject
        accept(state)
    }
    return state
}

/**
 * How long the Gradle debug case watches the server after the module's editor closes: longer than LSP4IJ's own wait to
 * stop a server once its last open file has closed, five seconds by default, though LSP4IJ shows a stop it has decided
 * on as soon as the file disconnects.
 */
private val LSP4IJ_STOP_DELAY = 8.seconds

/** What the Build tool window shows when the embedded compiler takes Build Project. */
private const val EMBEDDED_BUILD = "with the embedded compiler"

/** The settings page that chooses the build mode, which the embedded build's notice links to. */
private const val SETTINGS_PAGE = "Settings | Languages & Frameworks | Ecstasy | Build and Run"

/** The plugin's settings pages by configurable id, with their paths in the Settings tree. */
private val SETTINGS_PAGES =
    listOf("Build and Run" to "xtc.build", "Compiler" to "xtc.compiler", "Language Service" to "xtc.service")
        .associate { (name, id) -> id to "Languages & Frameworks/Ecstasy/$name" } +
        mapOf(
            "xtc.service.defaults" to "Languages & Frameworks/Ecstasy/Language Service Defaults",
            "xtc.runtime" to "Languages & Frameworks/Ecstasy/Server Runtime and Logs",
            "xtc.build.pointer" to "Build, Execution, Deployment/Ecstasy",
        )

/** Runs [body] with the project in embedded build mode, restoring the previous mode afterwards. */
internal fun ParityWorkspace.embedded(body: (EmbeddedExecutionProbe, Project) -> Unit) {
    val project = with(driver) { singleProject() }
    val execution = with(driver) { utility(EmbeddedExecutionProbe::class) }
    val previous = mode(execution, project, "EMBEDDED")
    try {
        body(execution, project)
    } finally {
        mode(execution, project, previous)
    }
}

/** Sets the project's build mode, answering the one it had. */
internal fun ParityWorkspace.mode(
    execution: EmbeddedExecutionProbe,
    project: Project,
    value: String,
): String = with(driver) { withContext(OnDispatcher.EDT) { execution.mode(project, value) } }

/** Build Project, with its answer: the Build tool window's text, and whether it had errors or was aborted. */
private fun EmbeddedExecutionProbe.build(project: Project): JsonObject =
    JsonParser.parseString(build(project, HANG_SECONDS.toInt())).asJsonObject

/** Checks that the embedded build [built] has neither errors nor was aborted. */
private fun checkBuilt(built: JsonObject) =
    check(!built["errors"].asBoolean && !built["aborted"].asBoolean) { "Embedded build failed: ${built.string("text")}" }

/**
 * Runs [module] from [uri] with [arguments] and waits for its exit, as [message] says; checks its exit code when
 * [expected] is given, and returns its output.
 */
private fun EmbeddedExecutionProbe.runToExit(
    project: Project,
    module: String,
    uri: String,
    arguments: String,
    message: String,
    expected: Int? = null,
): String {
    run(project, module, uri, arguments)
    awaitUi(message, HANG_LIMIT) { exitCode(module) != Int.MIN_VALUE }
    val output = output(module)
    expected?.let { check(exitCode(module) == it) { "Exit code ${exitCode(module)}: $output" } }
    return output
}

/** A debug session of [module] in [project], through the IDE-side probe. */
private class DebugRun(
    val debugger: DebugSessionProbe,
    val project: Project,
    val module: String,
) {
    /** Waits until the program is suspended in a state that [accept] takes, as [message] says, and returns that state. */
    fun awaitStop(
        message: String = "the program stops at the breakpoint",
        accept: (JsonObject) -> Boolean = { true },
    ): JsonObject = debugger.awaitState(project, module, message, HANG_LIMIT) { it["suspended"]?.asBoolean == true && accept(it) }

    /** Waits until the Debug console shows [text], as [message] says, and returns that state. */
    fun awaitConsole(
        message: String,
        text: String,
    ): JsonObject = debugger.awaitState(project, module, message, HANG_LIMIT) { text in it.string("console") }

    /**
     * Resumes the program and waits for its exit, as [message] says, which must be with [exitCode] and, when [output] is
     * given, with it in the console; returns the ended state.
     */
    fun resumeToExit(
        exitCode: Int,
        output: String? = null,
        message: String = "Resume runs the program to its exit",
    ): JsonObject {
        debugger.resume(project, module)
        val ended = debugger.awaitState(project, module, message, HANG_LIMIT) { it.has("exitCode") }
        check(ended.int("exitCode") == exitCode) { "Debug session: $ended" }
        output?.let { check(it in ended.string("console")) { "Console after Resume: ${ended.string("console")}" } }
        return ended
    }

    /** The variables at [path] in the Variables view, the stopped frame's own for an empty path. */
    fun variables(path: String): List<JsonObject> =
        JsonParser.parseString(debugger.variables(project, module, path)).asJsonArray.map { it.asJsonObject }

    fun evaluate(expression: String): JsonObject = JsonParser.parseString(debugger.evaluate(project, module, expression)).asJsonObject

    /** Checks the values of the case's watches, and that its refused expression is refused with the reason. */
    fun checkWatches(data: JsonObject) {
        data.getAsJsonArray("watches").map { it.asJsonArray }.forEach { watch ->
            val shown = evaluate(watch[0].asString)
            // LSP4IJ shows strings and numbers without their type
            val type = shown["type"]?.asString.orEmpty()
            check(shown["value"]?.asString == watch[1].asString && type in listOf("", watch[2].asString)) {
                "${watch[0].asString} is not ${watch[1].asString}: $shown"
            }
        }
        val refused = data.strings("refused")
        val error = evaluate(refused[0])["error"]?.asString.orEmpty()
        check(refused[1] in error) { "${refused[0]} is not refused with the reason: $error" }
    }

    /** Waits until LSP4IJ shows the exception's information, the exceptionInfo answer with each of [parts], where it was thrown. */
    fun awaitExceptionHint(parts: List<String>) {
        var hints = listOf<String>()
        awaitUi("LSP4IJ shows the exception's information where it was thrown", HANG_LIMIT, { "Hints: $hints" }) {
            hints = JsonParser.parseString(debugger.hintTexts()).asJsonArray.map { it.asString }
            hints.any { hint -> parts.all { it in hint } }
        }
    }
}

/** Runs [body] with a debug session of [module] in [project], and clears its breakpoints afterwards. */
private fun ParityWorkspace.debugRun(
    project: Project,
    module: String,
    body: DebugRun.() -> Unit,
) {
    val run = DebugRun(with(driver) { utility(DebugSessionProbe::class) }, project, module)
    try {
        run.body()
    } finally {
        run.debugger.clearBreakpoints(project)
    }
}

/** Runs [body] with a debug session of the case's module, in embedded build mode. */
private fun ParityWorkspace.debugging(
    data: JsonObject,
    body: DebugRun.() -> Unit,
) = embedded { _, project -> debugRun(project, data.string("module"), body) }

/** A debug state's frames. */
private fun JsonObject.frames(): List<JsonObject> = getAsJsonArray("frames").map { it.asJsonObject }

/** Whether the state's top frame is in [name], at [line]. */
private fun JsonObject.isAt(
    name: String,
    line: Int,
): Boolean =
    this["line"]?.asInt == line &&
        getAsJsonArray("frames")
            ?.firstOrNull()
            ?.asJsonObject
            ?.string("name")
            ?.contains(name) == true

/** The case's [key], a frame's name and line. */
private fun JsonObject.frame(key: String): Pair<String, Int> = getAsJsonArray(key).let { it[0].asString to it[1].asInt }

/** Checks that [frames] begin with the [expected] ones, each a name the frame's contains and its line. */
private fun checkFrames(
    frames: List<JsonObject>,
    expected: JsonArray,
) = expected.map { it.asJsonArray }.forEachIndexed { index, frame ->
    val shown = frames.getOrNull(index)
    check(shown != null && frame[0].asString in shown.string("name") && shown.int("line") == frame[1].asInt) {
        "Frame $index is not ${frame[0].asString} at ${frame[1].asInt}: $frames"
    }
}

/** Checks that the program stopped at [line] of [file]. */
internal fun checkStoppedAt(
    stopped: JsonObject,
    line: Int,
    file: String,
) = check(stopped.int("line") == line && stopped.string("file").endsWith(file)) { "Stopped at: $stopped" }

/** Checks that the ended program's console has a line of the logpoint's [value]. */
private fun checkLogged(
    ended: JsonObject,
    value: String,
) = ended.string("console").let { console -> check(console.lines().any { it.trim() == value }) { "The logpoint logged nothing: $console" } }

/** Debug of an Ecstasy Application configuration, through LSP4IJ's DAP client, recorded by the IDE-side probe. */
@Remote("org.xtclang.idea.playbook.probe.DebugSessionUi", plugin = "org.xtclang.playbook.probe")
internal interface DebugSessionProbe {
    fun debug(
        project: Project,
        module: String,
        uri: String,
        breakpointLine: Int,
    )

    fun debugRunningProgram(
        project: Project,
        module: String,
        uri: String,
        breakpointLine: Int,
    )

    fun debugFromEntry(
        project: Project,
        module: String,
        uri: String,
    )

    fun debugCommandLine(
        project: Project,
        module: String,
        uri: String,
        breakpointLine: Int,
    )

    fun attach(
        project: Project,
        module: String,
        uri: String,
        breakpointLine: Int,
        port: Int,
    )

    fun state(
        project: Project,
        module: String,
    ): String

    fun variables(
        project: Project,
        module: String,
        path: String,
    ): String

    fun showValue(
        project: Project,
        module: String,
        path: String,
    ): String

    fun showHex(
        project: Project,
        module: String,
        on: Boolean,
    ): Boolean

    fun setValue(
        project: Project,
        module: String,
        path: String,
        expression: String,
    ): String

    fun complete(
        project: Project,
        module: String,
        text: String,
        pick: String,
    ): String

    fun pagedVariables(
        project: Project,
        module: String,
        path: String,
        pages: Int,
    ): String

    fun step(
        project: Project,
        module: String,
        kind: String,
    )

    fun resume(
        project: Project,
        module: String,
    )

    fun viewRebuilds(
        project: Project,
        module: String,
    ): Int

    fun runToCursor(
        project: Project,
        module: String,
        uri: String,
        line: Int,
    )

    fun threads(
        project: Project,
        module: String,
    ): String

    fun smartStepTargets(
        project: Project,
        module: String,
    ): String

    fun resettable(
        project: Project,
        module: String,
    ): String

    fun addFunctionBreakpoint(
        project: Project,
        name: String,
        condition: String,
    )

    fun functionBreakpoints(
        project: Project,
        module: String,
    ): String

    fun inlineValues(
        project: Project,
        uri: String,
    ): String

    fun breakOnValueChange(
        project: Project,
        path: String,
    ): Boolean

    fun dataBreakpoints(
        project: Project,
        module: String,
    ): String

    fun clearLineBreakpoints(project: Project)

    fun resetFrame(
        project: Project,
        module: String,
        name: String,
    )

    fun smartStepInto(
        project: Project,
        module: String,
        text: String,
    )

    fun evaluate(
        project: Project,
        module: String,
        expression: String,
    ): String

    fun evaluateFrom(
        project: Project,
        module: String,
        expression: String,
        origin: String,
    ): String

    fun evaluatesWhileRunning(
        project: Project,
        module: String,
    ): Boolean

    fun hintTexts(): String

    fun pause(
        project: Project,
        module: String,
    )

    fun stopSession(
        project: Project,
        module: String,
    )

    fun exceptionFilters(filters: String): String

    fun loadedSources(
        project: Project,
        module: String,
    ): String

    fun debugWhen(
        project: Project,
        module: String,
        uri: String,
        breakpointLine: Int,
        condition: String,
        hitCondition: String,
    )

    fun addLogpoint(
        project: Project,
        uri: String,
        line: Int,
        expression: String,
    )

    fun clearBreakpoints(project: Project)

    fun addBreakpoint(
        project: Project,
        uri: String,
        line: Int,
    )

    fun breakpoints(
        project: Project,
        module: String,
        uri: String,
    ): String

    fun insert(
        project: Project,
        uri: String,
        line: Int,
        text: String,
    )
}

/** The Run icons in an editor's gutter, as "Run Module@line", and a click on one. */
@Remote("org.xtclang.idea.playbook.probe.RunGutterUi", plugin = "org.xtclang.playbook.probe")
internal interface RunGutterProbe {
    fun icons(editor: Editor): List<String>

    fun click(
        editor: Editor,
        tooltip: String,
    )
}

/** What the project's build mode says while the server builds some of it with Gradle; see the IDE-side probe. */
@Remote("org.xtclang.idea.playbook.probe.BuildModeUi", plugin = "org.xtclang.playbook.probe")
internal interface BuildModeProbe {
    fun reasons(project: Project): String

    fun endRuns(project: Project): Int

    fun effective(project: Project): String

    fun notices(
        project: Project,
        title: String,
    ): String

    fun page(project: Project): String
}

/** IntelliJ's own import of a project's Gradle build; see the IDE-side probe. */
@Remote("org.xtclang.idea.playbook.probe.GradleImports", plugin = "org.xtclang.playbook.probe")
internal interface GradleImportsProbe {
    fun link(project: Project)

    fun imported(project: Project): Boolean
}

/** Embedded Build Project and runs, recorded by the IDE-side probe. */
@Remote("org.xtclang.idea.playbook.probe.EmbeddedExecutionUi", plugin = "org.xtclang.playbook.probe")
interface EmbeddedExecutionProbe {
    fun settingsPath(
        project: Project,
        id: String,
    ): String

    fun mode(
        project: Project,
        value: String,
    ): String

    fun newProject(
        parent: String,
        name: String,
    ): String

    fun build(
        project: Project,
        timeoutSeconds: Int,
    ): String

    fun startBuild(project: Project)

    /** The name and module of [project]'s selected run configuration, as JSON. */
    fun selectedConfiguration(project: Project): String

    fun buildState(): String

    fun run(
        project: Project,
        module: String,
        uri: String,
        arguments: String,
    )

    fun expect(
        project: Project,
        module: String,
    )

    fun runners(
        project: Project,
        module: String,
    ): String

    fun rerun(
        project: Project,
        module: String,
    )

    fun show(
        project: Project,
        module: String,
    ): Boolean

    fun output(module: String): String

    fun exitCode(module: String): Int

    fun stop(module: String)

    fun active(project: Project): String
}
