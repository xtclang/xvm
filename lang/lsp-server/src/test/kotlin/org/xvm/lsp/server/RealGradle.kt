package org.xvm.lsp.server

import org.eclipse.lsp4j.services.LanguageClient
import org.mockito.Mockito.mock
import org.xvm.lsp.protocol.MayRunGradleParams
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.XtcClientProtocol
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Gives the Gradle build in [directory] the Gradle of this repository, whose daemon is not left behind for hours. */
internal fun useRepositoryGradle(directory: Path) {
    val wrapper = Path.of("gradle/wrapper/gradle-wrapper.properties")
    val repository = generateSequence(Path.of("").toAbsolutePath()) { it.parent }.first { it.resolve(wrapper).exists() }
    directory.resolve(wrapper).also { it.parent.createDirectories() }.writeText(repository.resolve(wrapper).readText())
    directory.resolve("gradle.properties").writeText("org.gradle.daemon.idletimeout=10000\n")
}

/** A client that answers whether the build in a directory, a URI, may run as [allowed] does, and shows nothing. */
internal open class GradleClient(
    private val allowed: (String) -> CompletableFuture<Boolean> = { CompletableFuture.completedFuture(true) },
) : XtcClientProtocol,
    LanguageClient by mock(LanguageClient::class.java) {
    override fun mayRunGradle(params: MayRunGradleParams): CompletableFuture<Boolean> = allowed(params.root)

    override fun runOutput(params: RunOutputParams) = Unit

    override fun runExited(params: RunExitedParams) = Unit
}
