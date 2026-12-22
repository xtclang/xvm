import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * Protects the experimental API ratchet: a use that no entry accepts fails, named with the class that uses it, an entry
 * that nothing uses fails, and entries can't be vague. Uses report-format fixtures copied from the verifier's reports.
 */
class ExperimentalApiPolicyTest {
    @TempDir lateinit var reports: Path

    private val name = "verifier-experimental-apis.txt"
    private val features = "com.redhat.devtools.lsp4ij.client.features.LSPClientFeatures"
    private val filter = "com.intellij.build.DefaultBuildDescriptor.withExecutionFilter"
    private val policy = listOf("# reviewed", "", "$features = client features", "$filter = the settings link")

    private val classUse = "Experimental API class $features is referenced in org.xtclang.idea.lsp.XtcRenameHandler.isAvailableOnDataContext(DataContext) : boolean. " +
        "This class can be changed in a future release leading to incompatibilities"
    private val memberUse = "Experimental API method $features.getProject() : com.intellij.openapi.project.Project is invoked in " +
        "org.xtclang.idea.lsp.XtcClientFeatures\$createLauncherBuilder\$1.snapshot(String) : DiagnosticResultMessages.Snapshot. " +
        "This method can be changed in a future release leading to incompatibilities"
    private val constructorUse = "Experimental API constructor $features.<init>() is invoked in org.xtclang.idea.lsp.XtcClientFeatures.<init>(). " +
        "This constructor can be changed in a future release leading to incompatibilities"
    private val filterUse = "Experimental API method $filter(com.intellij.execution.filters.Filter filter) : com.intellij.build.DefaultBuildDescriptor " +
        "is invoked in org.xtclang.idea.run.EmbeddedBuild.start() : CompletableFuture. This method can be changed in a future release leading to incompatibilities"

    @Test
    fun `accepts uses that an entry covers, a class entry its members, across IDE reports`() {
        report("IU-262", listOf(classUse, memberUse, constructorUse, filterUse))
        report("IU-263", listOf(classUse, filterUse))
        val uses = ExperimentalApiPolicy.verify(reports, policy, name)
        assertEquals(mapOf("IU-262" to 4, "IU-263" to 2), uses.byIde)
        assertEquals(mapOf(filter to mapOf("IU-262" to 1, "IU-263" to 1), features to mapOf("IU-262" to 3, "IU-263" to 1)), uses.byEntry)
    }

    @Test
    fun `a new experimental API fails, named with the top-level class that uses it`() {
        val optimizer =
            "Experimental API method com.intellij.lang.SuspendableImportOptimizer.processFileSuspend(com.intellij.psi.PsiFile arg0, " +
                "kotlin.coroutines.Continuation arg1) : java.lang.Object is overridden in class org.xtclang.idea.lsp.XtcImportOptimizer. " +
                "This method can be changed in a future release leading to incompatibilities"
        val descriptor =
            "Experimental API interface com.intellij.build.progress.BuildProgressDescriptor is referenced in " +
                "org.xtclang.idea.run.EmbeddedBuild.start.progress\$1. This interface can be changed in a future release leading to incompatibilities"
        report("IU-262", listOf(classUse, filterUse, optimizer, descriptor))
        report("IU-263", listOf(classUse, filterUse, optimizer))
        val error = assertThrows(IllegalStateException::class.java) { ExperimentalApiPolicy.verify(reports, policy, name) }
        val message = error.message!!
        assertTrue(
            "com.intellij.lang.SuspendableImportOptimizer.processFileSuspend, used in org.xtclang.idea.lsp.XtcImportOptimizer (IU-262, IU-263)" in message,
            message,
        )
        assertTrue("com.intellij.build.progress.BuildProgressDescriptor, used in org.xtclang.idea.run.EmbeddedBuild (IU-262)" in message, message)
        assertTrue("does not accept" in message && "remove them" !in message, message)
    }

    @Test
    fun `a member entry does not cover the class's other members`() {
        val other = filterUse.replace("withExecutionFilter", "withRestartAction")
        report("IU", listOf(classUse, filterUse, other))
        val error = assertThrows(IllegalStateException::class.java) { ExperimentalApiPolicy.verify(reports, policy, name) }
        assertTrue("com.intellij.build.DefaultBuildDescriptor.withRestartAction, used in org.xtclang.idea.run.EmbeddedBuild" in error.message!!)
    }

    @Test
    fun `an entry that no report uses fails, so that the list shrinks with the uses`() {
        report("IU-262", listOf(classUse))
        report("IU-263", listOf(classUse))
        val error = assertThrows(IllegalStateException::class.java) { ExperimentalApiPolicy.verify(reports, policy, name) }
        assertTrue(error.message!!.contains("Entries of $name that no verifier report uses any more; remove them:\n  $filter"), error.message)
    }

    @Test
    fun `an entry used in one IDE's report only is still used`() {
        report("IU-262", listOf(classUse, filterUse))
        report("IU-263", listOf(classUse))
        assertEquals(mapOf(filter to mapOf("IU-262" to 1), features to mapOf("IU-262" to 1, "IU-263" to 1)), ExperimentalApiPolicy.verify(reports, policy, name).byEntry)
    }

    @Test
    fun `entries need a reason, an exact name, and no other entry covering them`() {
        for (entries in listOf(
            listOf(features),
            listOf("$features = "),
            listOf("com.redhat.devtools.lsp4ij.client.features.* = all of it"),
            listOf("$features.isEnabled(com.intellij.openapi.vfs.VirtualFile) = with parameters"),
            listOf("$features = once", "$features = twice"),
            listOf("$features = the class", "$features.getProject = and its member"),
        )) {
            report("IU", listOf(classUse))
            assertThrows(IllegalArgumentException::class.java) { ExperimentalApiPolicy.verify(reports, entries, name) }
        }
    }

    @Test
    fun `missing, truncated or unfamiliar reports cannot pass`() {
        assertThrows(IllegalStateException::class.java) { ExperimentalApiPolicy.verify(reports, policy, name) }
        val directory = report("IU", listOf(classUse, filterUse), count = 3)
        assertThrows(IllegalStateException::class.java) { ExperimentalApiPolicy.verify(reports, policy, name) }
        Files.delete(directory.resolve("experimental-api-usages.txt"))
        assertThrows(IllegalStateException::class.java) { ExperimentalApiPolicy.verify(reports, policy, name) }
        report("IU", listOf(classUse, "Unrecognized experimental API finding"))
        assertThrows(IllegalStateException::class.java) { ExperimentalApiPolicy.verify(reports, policy, name) }
    }

    @Test
    fun `the summary counts each IDE's uses and each entry's`() {
        report("IU-262", listOf(classUse, filterUse))
        report("IU-263", listOf(classUse, filterUse))
        val summary = ExperimentalApiPolicy.verify(reports, policy, name).summary(name).lines()
        assertEquals(listOf("IU-262 2", "IU-263 2", "", "$filter IU-262:1 IU-263:1", "$features IU-262:1 IU-263:1", ""), summary.drop(1))
    }

    private fun report(
        ide: String,
        usages: List<String>,
        count: Int = usages.size,
    ): Path {
        val directory = Files.createDirectories(reports.resolve("$ide/plugins/org.xtclang.idea/0.5.2-SNAPSHOT"))
        Files.writeString(directory.resolve("verification-verdict.txt"), if (count == 0) "Compatible." else "Compatible. $count usages of experimental API")
        Files.writeString(directory.resolve("experimental-api-usages.txt"), usages.joinToString("\n"))
        return directory
    }
}
