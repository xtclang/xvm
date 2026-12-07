package org.xtclang.idea.lsp

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.redhat.devtools.lsp4ij.LanguageServerItem
import com.redhat.devtools.lsp4ij.LanguageServerManager
import com.redhat.devtools.lsp4ij.LanguageServerManager.StartOptions
import com.redhat.devtools.lsp4ij.client.features.FileUriSupport
import org.eclipse.lsp4j.services.LanguageServer

/**
 * The project's started Ecstasy language servers. Finding one never starts a server, which LSP4IJ's lookup by server
 * id can (LanguageServerManager.getLanguageServer).
 */
@Service(Service.Level.PROJECT)
internal class XtcConnections(
    private val project: Project,
) {
    /** The started servers, which their requests, documents and restarts go through. */
    fun servers(): List<LanguageServerItem> =
        LanguageServerManager.getInstance(project).getStartedLanguageServers(CompilerSettings.SERVER_ID)

    /** Whether [server] is still a started server's: no restart or stop came since a request went to it. */
    fun isStarted(server: LanguageServer?): Boolean = server != null && servers().any { it.server === server }

    /**
     * Restarts the started servers, also one that LSP4IJ disabled after failed starts, as its own restart does;
     * whether there was one to restart.
     */
    fun restart(): Boolean {
        if (servers().isEmpty()) return false
        LanguageServerManager
            .getInstance(project)
            .start(CompilerSettings.SERVER_ID, StartOptions().setForceRestart(true).setWillEnable(true))
        return true
    }

    companion object {
        fun of(project: Project): XtcConnections = project.service()
    }
}

/**
 * Whether this server can take [file], as LSP4IJ's connection answers it: one that has it open, has none open, or
 * serves every project, or a file that exists.
 */
internal fun LanguageServerItem.canOperate(file: VirtualFile): Boolean =
    getOpenedDocument(file) != null || openedDocuments.isEmpty() || file.exists() || serverDefinition.isSingleton

/** The URI by which this server knows [file], as LSP4IJ's connection gives it. */
internal fun LanguageServerItem.uriString(file: VirtualFile): String = checkNotNull(FileUriSupport.toString(file, clientFeatures))
