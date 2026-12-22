package org.xtclang.idea.lsp

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.Disposer
import org.xtclang.idea.XtcProjectDisposable
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/** Keep CLI control with the project, so a failed language-server process can still be restarted. */
class ServerControlStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (project.isDefault || project.isDisposed || project.basePath == null) return
        try {
            val control =
                ServerControlEndpoint(
                    ServerControlEndpoint.directory { ignored ->
                        logger<ServerControlStartup>().warn(
                            "${ServerControlEndpoint.DIRECTORY_VARIABLE}=\"$ignored\" is not an absolute path, " +
                                "so CLI control uses its default",
                        )
                    },
                    { listOf(Path.of(requireNotNull(project.basePath)).toRealPath().toString()) },
                ) {
                    check(!project.isDisposed) { "Project is closing" }
                    val connections = XtcConnections.of(project)
                    val servers = connections.servers()
                    check(servers.isNotEmpty()) { "Open an Ecstasy file in this project before restarting its server" }
                    connections.restart()
                    CompletableFuture.allOf(*servers.map { it.initializedServer }.toTypedArray())
                }
            Disposer.register(XtcProjectDisposable.of(project)) { control.close() }
        } catch (failure: Exception) {
            logger<ServerControlStartup>().warn("Ecstasy CLI control unavailable", failure)
        }
    }
}
