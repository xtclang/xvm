import com.diffplug.gradle.spotless.SpotlessCheck
import com.diffplug.gradle.spotless.SpotlessExtension
import com.diffplug.spotless.FormatterFunc
import com.diffplug.spotless.LineEnding
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.FileTree
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType
import java.io.Serializable

/**
 * Formats the Java and Ecstasy sources in the project directory, which is as far as Spotless reaches, with the
 * repository's code standards: the Spotless formats javaLayout and javaAndXtc. Locally, check repairs formatting first
 * with spotlessApply; under CI, check only verifies committed source with spotlessCheck. An explicit spotlessCheck is
 * read-only in both.
 *
 * @param excluded patterns, relative to the project directory, of the sources that another build formats
 * @return the task through which check formats the sources: spotlessApply locally, spotlessCheck under CI
 */
fun Project.formatJavaAndXtcSources(excluded: List<String> = emptyList()): TaskProvider<Task> {
    // Include new sources without maintaining a separate file list; generated output and local worktrees are excluded.
    fun sources(vararg patterns: String): FileTree =
        fileTree(layout.projectDirectory) {
            include(*patterns)
            exclude(
                "**/build/**", "**/out/**", "**/node_modules/**",
                "**/.*/**"
            )
            exclude(excluded)
        }

    extensions.configure<SpotlessExtension> {
        format("javaLayout") {
            target(sources("**/*.java"))
            lineEndings = LineEnding.PRESERVE
            custom("binaryOperatorSpacing", BinaryOperatorSpacingStep())
            custom("localPaddingAndControlSpacing", WhitespaceStep())
        }
        format("javaAndXtc") {
            target(sources("**/*.java", "**/*.x"))
            // Accept LF and CRLF without imposing a repository-wide line-ending convention.
            lineEndings = LineEnding.PRESERVE
            trimTrailingWhitespace()
            leadingTabsToSpaces(4)
            // A remaining tab may be literal data: require an explicit repair rather than alter it.
            forbidRegex("noTabs", "\t", "Literal tabs are forbidden; use spaces or a \\t escape in string literals.")
            replaceRegex("consecutiveBlankLines", "(?m)^(?:\\h*\\n){2,}", "\n")
            endWithNewline()
        }
    }

    // Both formats cover Java files. Apply layout first so the shared whitespace step
    // reads its output instead of racing to overwrite the same source files.
    tasks.named("spotlessJavaAndXtc") {
        mustRunAfter("spotlessJavaLayoutApply")
    }

    // Local check/build repairs formatting first; CI only verifies committed source.
    val ci = providers.environmentVariable("CI").isPresent
    if (!ci) {
        val spotlessApply = tasks.named("spotlessApply")
        tasks.named("check") {
            dependsOn(spotlessApply)
        }
        // Order the actual per-format checks, not just their aggregate lifecycle task.
        tasks.withType<SpotlessCheck>().configureEach {
            mustRunAfter(spotlessApply)
        }
    }
    return tasks.named(if (ci) "spotlessCheck" else "spotlessApply")
}

// Spotless serializes a custom step's function to tell whether its output is up to date.
private class BinaryOperatorSpacingStep : FormatterFunc, Serializable {
    override fun apply(input: String): String = JavaBinaryOperatorSpacing.format(input)
}

private class WhitespaceStep : FormatterFunc, Serializable {
    override fun apply(input: String): String = JavaWhitespace.format(input)
}
