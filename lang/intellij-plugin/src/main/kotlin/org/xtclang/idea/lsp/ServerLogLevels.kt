package org.xtclang.idea.lsp

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.util.EnvironmentUtil
import com.intellij.util.concurrency.AppExecutorUtil
import org.eclipse.lsp4j.DidChangeConfigurationParams
import org.xtclang.idea.XtcProjectAction
import org.xvm.lsp.protocol.ServerLogLevel
import org.xvm.lsp.protocol.ServerProperties
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The level of the Ecstasy language servers' own loggers: the Log level of the Server Runtime and Logs page, which
 * [CycleServerLogLevelAction] and [SelectServerLogLevelAction] change too. Running servers take a change at once, as
 * they ask for the level again ([XtcLanguageClient.findSettings]), unless the IDE's `-Dxtc.logLevel` or `XTC_LOG_LEVEL`
 * keeps them at the level it sets ([override]).
 */
internal object ServerLogLevels {
    /** The notifications that say which level is in effect, each in place of the one before. */
    const val NOTIFICATIONS: String = "Ecstasy Server Log Level"

    /** How long such a notification shows. */
    private const val SHOWN_SECONDS = 4L

    /** What the servers are told of a change, after which they ask for the level, `xtc.server.logLevel`. */
    private val CHANGED = mapOf("xtc" to mapOf("server" to emptyMap<String, Any>()))

    /**
     * The latest notification that said which level is in effect, which the next one replaces: its group is not logged,
     * so the IDE's own list of notifications does not have it.
     */
    private val shown = AtomicReference<Notification?>()

    /** The saved level. */
    fun saved(): ServerLogLevel = ServerRuntimeSettings.getInstance().state.logLevel

    /**
     * What keeps the IDE's servers at a level of their own: the IDE's `-Dxtc.logLevel`, which it starts them with, else
     * the `XTC_LOG_LEVEL` of the environment it starts them in; none without either.
     */
    fun override(): ServerLogLevel.Override? =
        ServerLogLevel.override(System.getProperty(ServerProperties.LOG_LEVEL), EnvironmentUtil.getValue(ServerLogLevel.VARIABLE))

    /** Saves [level], tells the running servers of it, and says in [project] which level is in effect. */
    fun select(
        project: Project,
        level: ServerLogLevel,
    ) {
        ServerRuntimeSettings.getInstance().selectLogLevel(level)
        changed()
        show(project, level)
    }

    /** Tells each running Ecstasy server of every open project that the level changed, so that it asks for it again. */
    fun changed() =
        ProjectManager.getInstance().openProjects.filterNot(Project::isDisposed).forEach { project ->
            XtcConnections.of(project).servers().forEach { item ->
                item.initializedServer.thenAccept { server ->
                    server.workspaceService.didChangeConfiguration(DidChangeConfigurationParams(CHANGED))
                }
            }
        }

    /** What the notification says of the saved [level]: the level in effect, which [override] sets where it is set. */
    fun message(
        level: ServerLogLevel,
        override: ServerLogLevel.Override?,
    ): String =
        if (override == null) {
            "Ecstasy server log level: $level"
        } else {
            "Ecstasy servers log at $override, which overrides the setting. The setting is now $level, which applies " +
                "once ${override.source} is unset."
        }

    /** Says in [project] which level is in effect, in place of what it said before, for a few seconds. */
    private fun show(
        project: Project,
        level: ServerLogLevel,
    ) {
        val notification = Notification(NOTIFICATIONS, message(level, override()), NotificationType.INFORMATION)
        shown.getAndSet(notification)?.expire()
        notification.notify(project)
        AppExecutorUtil.getAppScheduledExecutorService().schedule(
            { ApplicationManager.getApplication().invokeLater(notification::expire, ModalityState.any()) },
            SHOWN_SECONDS,
            TimeUnit.SECONDS,
        )
    }
}

/** Moves the servers' log level to the next, which logs more, and from TRACE, which logs the most, to ERROR. */
class CycleServerLogLevelAction : XtcProjectAction() {
    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        ServerLogLevels.select(project, ServerLogLevels.saved().next())
    }
}

/** Chooses the servers' log level from a popup, with the saved level selected. */
class SelectServerLogLevelAction : XtcProjectAction() {
    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        JBPopupFactory
            .getInstance()
            .createPopupChooserBuilder(ServerLogLevel.entries)
            .setTitle("Ecstasy Server Log Level")
            .setSelectedValue(ServerLogLevels.saved(), true)
            .setItemChosenCallback { level -> if (!project.isDisposed) ServerLogLevels.select(project, level) }
            .createPopup()
            .showInBestPositionFor(event.dataContext)
    }
}
