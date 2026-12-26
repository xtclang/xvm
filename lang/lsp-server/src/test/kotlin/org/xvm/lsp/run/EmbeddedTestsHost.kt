package org.xvm.lsp.run

import org.xvm.api.EmbeddingSupport
import org.xvm.api.EmbeddingSupport.Control
import org.xvm.asm.ErrorList
import org.xvm.asm.ModuleRepository
import org.xvm.compiler.BuildRepository
import org.xvm.lsp.adapter.xdk.XdkLibraries
import org.xvm.tool.TestRunner
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * A JVM of its own for [EmbeddingSupport.runTests], which takes the only runtime that a JVM can have: it runs tests, tries
 * to start others and a program while they run, which last until it writes the file `go`, then runs tests again, and a
 * program, after which it tries tests once more. It prints how each went, a line starting with `host:`.
 */
object EmbeddedTestsHost {
    private const val TESTS =
        "module Waits {\n    package xunit import xunit.xtclang.org;\n\n    @Test\n    void waits() {\n" +
            "        @Inject(\"who\") String who;\n        @Inject Directory curDir;\n        assert who == \"host\";\n" +
            "        while (!curDir.fileFor(\"go\").exists) {}\n    }\n}\n"
    private const val PROGRAM =
        "module Hello {\n    void run() {\n        @Inject Console console;\n        console.print(\"hello\");\n    }\n}\n"

    private val embedding = EmbeddingSupport.instance()

    @JvmStatic
    fun main(args: Array<String>) {
        XdkLibraries.configure()
        val tests = compiled(TESTS)
        val program = compiled(PROGRAM)

        val running = tests(tests, "first")
        tests(tests, "second")
        program(program)
        File("go").writeText("")
        ended(running, "first")
        ended(tests(tests, "third"), "third")
        program(program)
        tests(tests, "fourth")
        Runtime.getRuntime().halt(0)
    }

    private fun compiled(source: String): ModuleRepository =
        BuildRepository().apply {
            val errors = ErrorList(10)
            storeModule(checkNotNull(embedding.compile(source, BuildRepository(), errors)) { errors.errors })
        }

    /** Starts the tests, or says that they were refused. */
    private fun tests(
        repository: ModuleRepository,
        name: String,
    ): Control? {
        val errors = ErrorList(10)
        val injections = mapOf("who" to listOf("host"), TestRunner.XUNIT_TEST_OUTPUT_DIR to listOf("xunit-$name"))
        return embedding.runTests(repository, "Waits", injections, null, errors).also {
            if (it == null) println("host: $name tests refused: ${errors.errors.single().messageText}")
        }
    }

    private fun ended(
        tests: Control?,
        name: String,
    ) {
        tests?.close()
        println("host: $name tests ended ${tests?.result()} running=${tests?.running()}")
    }

    private fun program(repository: ModuleRepository) {
        val errors = ErrorList(10)
        val output = StringWriter()
        val control = embedding.run(repository, "Hello", null, PrintWriter(output, true), File("."), emptyMap(), null, errors)
        control?.join()
        control?.close()
        println(
            "host: program " +
                if (control == null) "refused: ${errors.errors.single().messageText}" else "printed ${output.toString().trim()}",
        )
    }
}
