package org.xtclang.idea.run

import com.intellij.build.BuildProgressListener
import com.intellij.build.events.FailureResult
import com.intellij.build.events.FinishBuildEvent
import com.intellij.build.events.OutputBuildEvent
import com.intellij.build.events.SuccessResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.xtclang.idea.LightEditor
import org.xvm.lsp.protocol.MakeInputsParams
import org.xvm.lsp.protocol.MakeInputsResult
import org.xvm.testing.awaited
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.writeText

/** The Gradle run that makes an embedded build's inputs, with a script in the place of the build's Gradle wrapper. */
@DisabledOnOs(OS.WINDOWS, disabledReason = "the wrapper of the test is a shell script")
class GradleInputsTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @TempDir
    lateinit var root: Path

    private val events = CopyOnWriteArrayList<Any>()

    @Test
    fun `the tasks run in the build's own directory, and their output and end show in the Build window`() {
        assertThat(make("echo \"$(pwd -P) $*\"")).isEqualTo(MakeInputsResult(0))
        assertThat(output()).contains("${root.toRealPath()} :ui:prepareXtcInputs --console=plain")
        assertThat(events.filterIsInstance<FinishBuildEvent>().single().result).isInstanceOf(SuccessResult::class.java)
    }

    @Test
    fun `a failure answers with the exit code and the end of what Gradle printed`() {
        val result = make("for i in $(seq 1 100); do echo line ${'$'}i; done; echo 'yarn: command not found' >&2; exit 3")
        assertThat(result.exitCode).isEqualTo(3)
        assertThat(result.output).contains("yarn: command not found", "line 100").doesNotContain("line 1\n")
        assertThat(events.filterIsInstance<FinishBuildEvent>().single().result).isInstanceOf(FailureResult::class.java)
    }

    private fun make(script: String): MakeInputsResult {
        root
            .resolve("gradlew")
            .apply { writeText("#!/bin/sh\n$script\n") }
            .toFile()
            .setExecutable(true)
        return GradleInputs(editor.fixture.project, BuildProgressListener { _, event -> events += event })
            .make(MakeInputsParams(root.toUri().toString(), listOf(":ui:prepareXtcInputs"), listOf("Ui")))
            .awaited()
    }

    private fun output() = events.filterIsInstance<OutputBuildEvent>().joinToString("") { it.message }
}
