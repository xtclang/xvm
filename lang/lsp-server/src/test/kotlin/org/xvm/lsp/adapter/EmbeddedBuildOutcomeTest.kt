package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.api.EmbeddingSupport
import org.xvm.api.ModuleSet
import org.xvm.api.ModuleSetBuild
import org.xvm.lsp.adapter.xdk.CompilerHooks
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkBuildResult
import org.xvm.lsp.adapter.xdk.XdkBuiltModule
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.model.Diagnostic
import org.xvm.testing.awaited
import java.io.File
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * An embedded build answers each module as the embedding's compile of its module set did, and each module sees only its
 * own configured closure there, as in a compile of its own and in Gradle's build: a module is never reported built from
 * an earlier compile where the embedding skipped it, and one that imports a project module that its configuration does
 * not declare fails, and hears that a dependency on that module is missing, so that no module is reused against a module
 * it was never keyed by.
 */
class EmbeddedBuildOutcomeTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `a build refuses colliding output names before it writes or deletes anything`() {
        CompilerTestSupport.configure()
        val folder = directory.toUri().toString()
        val names = listOf("Main.east.org", "Main.west.org")
        XdkAdapter().use { adapter ->
            adapter.replaceSourceModules(
                names.map { name -> XdkSourceModule(name, directory.source("$name/Main", "module $name {}")) },
            )
            val memory = adapter.buildAsync(null, rebuild = false, folder = folder).awaited()
            assertThat(memory.succeeded).describedAs(memory.diagnostics.toString()).isTrue()
            assertThatThrownBy {
                adapter.buildAsync(null, rebuild = false, folder = folder, write = true).awaited()
            }.hasStackTraceContaining("Main.east.org").hasStackTraceContaining("Main.west.org")
            assertThat(directory.resolve("build/xtc/embedded")).doesNotExist()
        }
    }

    @Test
    fun `a module that the embedding skips is not reported built from an earlier compile of the same inputs`() {
        CompilerTestSupport.configure()
        val library = directory.source("Library", LIBRARY)
        val user = directory.source("User", user("User"))
        val app = directory.source("App", APP)
        val skipUser = AtomicBoolean()
        skipping(skipUser).use { adapter ->
            adapter.replaceSourceModules(
                listOf(
                    XdkSourceModule("Library", library),
                    XdkSourceModule("User", user, setOf("Library")),
                    XdkSourceModule("App", app, setOf("User")),
                ),
            )
            val first = adapter.buildAsync("App", rebuild = false).awaited()
            assertThat(first.module("User").succeeded).describedAs(first.diagnostics.toString()).isTrue()

            // App changed, so the build calls the embedding, which skips User for its failed dependency, while the server
            // keeps User's earlier success
            File(URI(app)).writeText(APP.replace("twice()", "twice() + 1"))
            adapter.didChangeWatchedFile(app, 2)
            skipUser.set(true)
            val second = adapter.buildAsync("App", rebuild = false).awaited()
            val skipped = second.module("User")
            assertThat(skipped.succeeded).isFalse()
            assertThat(skipped.reused).isFalse()
            assertThat(skipped.artifact).isNull()
            assertThat(second.diagnostics.filter { it.location.uri == user }.map { it.code })
                .containsExactly(Diagnostic.Codes.DEPENDENCY_FAILED)
        }
    }

    @Test
    fun `a build whose every module an earlier build of the same inputs answers compiles nothing and calls no embedding`() {
        CompilerTestSupport.configure()
        val library = directory.source("Library", LIBRARY)
        val user = directory.source("User", user("User"))
        val calls = AtomicInteger()
        val support = EmbeddingSupport.instance()
        XdkAdapter(
            CompilerHooks(
                analyzeCursor = { source, _, cursor, repository, errors -> support.analyzeIncomplete(source, cursor, repository, errors) },
                compileSet = { set, planner ->
                    calls.incrementAndGet()
                    support.compileModuleSet(set, planner)
                },
            ),
        ).use { adapter ->
            adapter.replaceSourceModules(
                listOf(XdkSourceModule("Library", library), XdkSourceModule("User", user, setOf("Library"))),
            )
            val first = adapter.buildAsync("User", rebuild = false).awaited()
            assertThat(first.modules.map { it.succeeded to it.reused }).containsExactly(true to false, true to false)
            assertThat(calls.get()).isEqualTo(1)

            val second = adapter.buildAsync("User", rebuild = false).awaited()
            assertThat(second.modules.map { it.succeeded to it.reused }).containsExactly(true to true, true to true)
            // Memory builds have no file paths. Compare the revisions of the artifacts they actually return.
            val revisions = first.artifacts.associate { it.module to it.revision }
            assertThat(revisions).containsKeys("Library", "User")
            assertThat(second.artifacts.associate { it.module to it.revision }).isEqualTo(revisions)
            assertThat(second.modules.map { it.revision }).isEqualTo(second.modules.map { revisions.getValue(it.name) })
            assertThat(calls.get()).isEqualTo(1)

            // a changed module is compiled by the embedding again, and its user, which the changed body does not affect, is not
            File(URI(library)).writeText(LIBRARY.replace("= 1", "= 2"))
            adapter.didChangeWatchedFile(library, 2)
            val third = adapter.buildAsync("User", rebuild = false).awaited()
            assertThat(third.modules.map { it.succeeded to it.reused }).containsExactly(true to false, true to true)
            assertThat(calls.get()).isEqualTo(2)
        }
    }

    @Test
    fun `a kept module stays compared with what it was compiled against over several edits`() {
        CompilerTestSupport.configure()
        val library = directory.source("Library", LIBRARY)
        val user = directory.source("User", user("User"))
        XdkAdapter().use { adapter ->
            adapter.replaceSourceModules(
                listOf(XdkSourceModule("Library", library), XdkSourceModule("User", user, setOf("Library"))),
            )

            fun built(text: String): XdkBuildResult {
                File(URI(library)).writeText(text)
                adapter.didChangeWatchedFile(library, 2)
                return adapter.buildAsync("User", rebuild = false).awaited()
            }
            val first = adapter.buildAsync("User", rebuild = false).awaited()
            assertThat(first.module("User").succeeded).describedAs(first.diagnostics.toString()).isTrue()

            // bodies change twice, and User is kept both times
            listOf("= 2", "= 3").forEach { value ->
                assertThat(built(LIBRARY.replace("= 1", value)).module("User").reused).describedAs(value).isTrue()
            }
            // what User calls changes under a module that was kept, and then back
            val broken = built(LIBRARY.replace("Int value()", "String value()").replace("= 1", "= \"one\""))
            assertThat(broken.module("User").reused).isFalse()
            assertThat(broken.module("User").succeeded).isFalse()
            val reverted = built(LIBRARY)
            assertThat(reverted.module("User").reused).isFalse()
            assertThat(reverted.module("User").revision).isEqualTo(first.module("User").revision)
        }
    }

    @Test
    fun `a module compiles again after a change of a dependency's API that its own text does not show it uses`() {
        CompilerTestSupport.configure()
        val library = directory.source("Library", AUTO.replace("@Auto ", ""))
        val middle = directory.source("Middle", "module Middle {\n    package lib import Library;\n}\n")
        val user =
            directory.source(
                "User",
                "module User {\n    package middle import Middle;\n    package lib import Library;\n\n" +
                    "    Int take(Object o) = 1;\n    Int take(Int n) = 2;\n    Int run() = take(lib.P);\n}\n",
            )
        XdkAdapter().use { adapter ->
            adapter.replaceSourceModules(
                listOf(
                    XdkSourceModule("Library", library),
                    XdkSourceModule("Middle", middle, setOf("Library")),
                    XdkSourceModule("User", user, setOf("Library", "Middle")),
                ),
            )
            val first = adapter.buildAsync("User", rebuild = false).awaited()
            assertThat(first.module("User").succeeded).describedAs(first.diagnostics.toString()).isTrue()
            // the package now converts to an Int, which calls the other method
            File(URI(library)).writeText(AUTO)
            adapter.didChangeWatchedFile(library, 2)
            val changed = adapter.buildAsync("User", rebuild = false).awaited()
            assertThat(changed.module("User").reused).isFalse()
            assertThat(changed.module("User").revision).isNotEqualTo(first.module("User").revision)
        }
    }

    @Test
    fun `a module whose configuration declares another dependency compiles again`() {
        CompilerTestSupport.configure()
        val library = directory.source("Library", LIBRARY)
        val other = directory.source("Other", "module Other {}")
        val user = directory.source("User", user("User"))
        XdkAdapter().use { adapter ->
            fun built(dependencies: Set<String>): XdkBuiltModule {
                adapter.replaceSourceModules(
                    listOf(
                        XdkSourceModule("Library", library),
                        XdkSourceModule("Other", other),
                        XdkSourceModule("User", user, dependencies),
                    ),
                )
                return adapter.buildAsync("User", rebuild = false).awaited().module("User")
            }
            assertThat(built(setOf("Library")).succeeded).isTrue()
            assertThat(built(setOf("Library", "Other"))).matches { it.succeeded && !it.reused }
            assertThat(built(setOf("Library", "Other")).reused).isTrue()
        }
    }

    @Test
    fun `a module that shared its name with another builds again once the other has its own name`() {
        CompilerTestSupport.configure()
        val library = directory.source("Library", LIBRARY)
        val other = directory.source("Other", LIBRARY)
        val user = directory.source("User", user("User"))
        val folder = directory.toUri().toString()
        XdkAdapter().use { adapter ->
            adapter.replaceSourceModules(
                listOf(
                    XdkSourceModule("Library", library),
                    XdkSourceModule("Other", other),
                    XdkSourceModule("User", user, setOf("Library")),
                ),
            )
            val first = adapter.buildAsync(null, rebuild = false, folder = folder).awaited()
            assertThat(first.module("Other").succeeded).isFalse()

            // only Other changes, and Library, whose sources are the same, was never at fault
            File(URI(other)).writeText("module Other {}\n")
            adapter.didChangeWatchedFile(other, 2)
            val second = adapter.buildAsync(null, rebuild = false, folder = folder).awaited()
            assertThat(second.diagnostics).isEmpty()
            assertThat(second.modules.map { it.succeeded }).containsOnly(true)
        }
    }

    @Test
    fun `a module that imports a project module its configuration does not declare hears that a dependency on it is missing`() {
        CompilerTestSupport.configure()
        val library = directory.source("Library", LIBRARY)
        // Undeclared imports Library, which its configuration leaves out, as a Gradle project without the dependency does
        val undeclared = directory.source("Undeclared", user("Undeclared"))
        val top = directory.source("Top", TOP)
        XdkAdapter().use { adapter ->
            adapter.replaceSourceModules(
                listOf(
                    XdkSourceModule("Library", library),
                    XdkSourceModule("Undeclared", undeclared),
                    XdkSourceModule("Top", top, setOf("Library", "Undeclared")),
                ),
            )
            val first = adapter.buildAsync("Top", rebuild = false).awaited()
            assertThat(first.module("Library").succeeded).isTrue()
            assertThat(first.module("Undeclared").succeeded).isFalse()
            assertThat(first.diagnostics.filter { it.location.uri == undeclared }.map { it.code }).contains(NOT_VISIBLE)
            assertThat(first.module("Top").succeeded).isFalse()

            // after a change of Library that Undeclared no longer compiles against, Undeclared is still not built
            File(URI(library)).writeText(LIBRARY.replace("Int value()", "String value()").replace("= 1", "= \"one\""))
            adapter.didChangeWatchedFile(library, 2)
            val second = adapter.buildAsync("Top", rebuild = false).awaited()
            assertThat(second.module("Undeclared").succeeded).isFalse()
            assertThat(second.module("Undeclared").artifact).isNull()
            assertThat(second.diagnostics.filter { it.location.uri == undeclared }.map { it.code }).contains(NOT_VISIBLE)
        }
    }

    /**
     * An adapter whose embedded builds tell the server that the embedding skipped User for its failed dependency Library
     * once [skipUser] is set, whatever the embedding did with it.
     */
    private fun skipping(skipUser: AtomicBoolean): XdkAdapter {
        val support = EmbeddingSupport.instance()
        return XdkAdapter(
            CompilerHooks(
                analyzeCursor = { source, _, cursor, repository, errors -> support.analyzeIncomplete(source, cursor, repository, errors) },
                compileSet = { set, planner ->
                    support.compileModuleSet(
                        set,
                        object : ModuleSet.Planner {
                            override fun plan(turn: ModuleSet.Turn): ModuleSet.Plan = planner.plan(turn)

                            override fun finished(done: ModuleSet.Done) {
                                val outcome = done.outcome()
                                planner.finished(
                                    if (skipUser.get() && outcome.name() == "User") {
                                        ModuleSet.Done(
                                            ModuleSetBuild.Outcome(
                                                outcome.sourceModule(),
                                                outcome.name(),
                                                outcome.source(),
                                                outcome.sourceFile(),
                                                ModuleSetBuild.Status.SKIPPED,
                                                null,
                                                outcome.group(),
                                                setOf("Library"),
                                            ),
                                            null,
                                            done.errs(),
                                        )
                                    } else {
                                        done
                                    },
                                )
                            }
                        },
                    )
                },
            ),
        )
    }

    private fun XdkBuildResult.module(name: String): XdkBuiltModule = modules.single { it.name == name }

    private companion object {
        /**
         * The embedding's "imports a module that it may not see": the server knows that the module is in the build, where
         * Gradle's own build can only say "Cannot find a module", COMPILER-24, as the module is not on its module path.
         */
        const val NOT_VISIBLE = "EMB-15"

        const val LIBRARY = "module Library { static Int value() = 1; }\n"

        /** A package with a conversion to an Int. */
        const val AUTO = "module Library {\n    package P {\n        @Auto Int zork() = 1;\n    }\n}\n"

        const val APP = "module App {\n    package user import User;\n\n    Int run() = user.twice();\n}\n"

        const val TOP =
            "module Top {\n    package lib import Library;\n    package undeclared import Undeclared;\n\n" +
                "    Int run() = lib.value() + undeclared.twice();\n}\n"

        /** A module that imports Library and uses its value as an Int. */
        fun user(name: String) = "module $name {\n    package lib import Library;\n\n    Int twice() = lib.value() * 2;\n}\n"
    }
}
