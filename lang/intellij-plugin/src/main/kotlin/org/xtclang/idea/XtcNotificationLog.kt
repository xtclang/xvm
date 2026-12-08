package org.xtclang.idea

import com.intellij.notification.Notification
import com.intellij.notification.NotificationDisplayType
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import org.xtclang.idea.lsp.XtcFileOperations

/**
 * Logs each notification that the IDE posts, with its group, how that group shows, its type and its title, so that
 * idea.log tells which balloons a session showed and whose they were: IntelliJ keeps no record of them. The plugin's
 * own notifications are logged with their text as well. The IDE posts a project's notifications on that project's
 * message bus alone and the others on the application's, so the plugin listens on both: this class on the
 * application's, [ForProject] on each project's.
 */
internal class XtcNotificationLog : Notifications {
    override fun notify(notification: Notification) = log(notification, null)

    /** The listener on a project's message bus. */
    internal class ForProject(
        private val project: Project,
    ) : Notifications {
        override fun notify(notification: Notification) = log(notification, project.name)
    }

    companion object {
        private val logger = logger<XtcNotificationLog>()

        private fun log(
            notification: Notification,
            project: String?,
        ) {
            val group = notification.groupId
            logger.info(
                describe(
                    group,
                    NotificationGroupManager.getInstance().getNotificationGroup(group)?.displayType,
                    notification.type,
                    project,
                    notification.title,
                    notification.content.takeIf { group == XtcFileOperations.NOTIFICATIONS },
                ),
            )
        }

        /**
         * The log line of a notification of [group], which shows as [display], or is unregistered when that is null.
         * [content] is the text of the plugin's own notifications only, and null for others'.
         */
        fun describe(
            group: String,
            display: NotificationDisplayType?,
            type: NotificationType,
            project: String?,
            title: String,
            content: String?,
        ): String =
            buildString {
                append("Notification")
                project?.let { append(" in project '").append(it).append('\'') }
                append(": group '")
                    .append(group)
                    .append("' (")
                    .append(display ?: "unregistered group")
                    .append("), ")
                append(type).append(", \"").append(plain(title)).append('"')
                content?.let(::plain)?.takeIf { it.isNotEmpty() }?.let { append(": ").append(it) }
            }

        /** [html] as one line of plain text. */
        private fun plain(html: String): String =
            StringUtil
                .unescapeXmlEntities(StringUtil.removeHtmlTags(html.replace("<br>", " ").replace("&nbsp;", " ")))
                .replace(Regex("\\s+"), " ")
                .trim()
    }
}
