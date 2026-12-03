package org.xtclang.idea.lsp

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.redhat.devtools.lsp4ij.LanguageServerItem
import com.redhat.devtools.lsp4ij.LanguageServerWrapper
import com.redhat.devtools.lsp4ij.ServerStatus
import java.util.concurrent.ConcurrentHashMap

/**
 * The project's started Ecstasy language servers, as their client features report them. Finding one never starts a
 * server, which LSP4IJ's public lookup by server id can (LanguageServerManager.getLanguageServer); its own list of
 * started servers is internal API.
 */
@Service(Service.Level.PROJECT)
internal class XtcConnections {
    private val started: MutableSet<XtcClientFeatures> = ConcurrentHashMap.newKeySet()

    /** Record [features]' server as started, or no longer, as its [status] says. */
    fun update(
        features: XtcClientFeatures,
        status: ServerStatus,
    ) {
        if (status == ServerStatus.started) started.add(features) else started.remove(features)
    }

    /** Forget [features], whose connection is disposed. */
    fun remove(features: XtcClientFeatures) {
        started.remove(features)
    }

    /** The started servers' connections, which their requests, documents and restarts go through. */
    fun servers(): List<LanguageServerWrapper> = started.map(XtcClientFeatures::connection)

    companion object {
        fun of(project: Project): XtcConnections = project.service()
    }
}

/** The connection of an Ecstasy language server, whose client features are always [XtcClientFeatures]. */
internal val LanguageServerItem.connection: LanguageServerWrapper
    get() = (clientFeatures as XtcClientFeatures).connection
