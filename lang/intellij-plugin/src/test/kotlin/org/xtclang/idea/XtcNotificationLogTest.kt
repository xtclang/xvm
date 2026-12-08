package org.xtclang.idea

import com.intellij.notification.NotificationDisplayType
import com.intellij.notification.NotificationType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.xtclang.idea.lsp.XtcFileOperations

/** The line that the log of the IDE's notifications writes for a notification. */
class XtcNotificationLogTest {
    @Test
    fun `the plugin's own notification is logged with its text as one plain line`() {
        // as the server's startup notice writes it
        val content =
            "<small><font color='#8c8c8c'>Version</font>&nbsp;0.4.4&nbsp;&nbsp;·&nbsp;&nbsp;" +
                "<font color='#8c8c8c'>Built</font>&nbsp;a &lt;b&gt; c<br>" +
                "<font color='#8c8c8c'>PID</font>&nbsp;52723</small>"
        assertThat(
            XtcNotificationLog.describe(
                XtcFileOperations.NOTIFICATIONS,
                NotificationDisplayType.BALLOON,
                NotificationType.INFORMATION,
                "xvm",
                "Ecstasy Language Server Started",
                content,
            ),
        ).isEqualTo(
            "Notification in project 'xvm': group 'Ecstasy Language Server' (BALLOON), INFORMATION, " +
                "\"Ecstasy Language Server Started\": Version 0.4.4 · Built a <b> c PID 52723",
        )
    }

    @Test
    fun `another group's notification is logged by its title alone, without a project when the IDE posts it`() {
        assertThat(
            XtcNotificationLog.describe(
                "Plugins updates",
                null,
                NotificationType.IDE_UPDATE,
                null,
                "<b>Restart</b> to apply updates",
                null,
            ),
        ).isEqualTo("Notification: group 'Plugins updates' (unregistered group), IDE_UPDATE, \"Restart to apply updates\"")
    }
}
