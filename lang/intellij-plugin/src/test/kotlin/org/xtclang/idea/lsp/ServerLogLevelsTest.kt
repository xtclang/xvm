package org.xtclang.idea.lsp

import com.google.gson.Gson
import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.keymap.KeymapManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.util.ui.UIUtil
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.ConfigurationItem
import org.eclipse.lsp4j.ConfigurationParams
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.xtclang.idea.LightEditor
import org.xtclang.idea.StubLanguageServer
import org.xvm.lsp.protocol.ConfigurationSections
import org.xvm.lsp.protocol.ServerLogLevel
import org.xvm.testing.awaited
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.KeyStroke

/**
 * The servers' log level: the Server Runtime and Logs page's Log level, which Cycle Ecstasy Server Log Level (Ctrl+Alt+X,
 * then V) moves to the next level and Select Ecstasy Server Log Level (Ctrl+Alt+X, then Shift+V) chooses. Each change goes
 * to the running server, which the plugin's client answers with the saved level, and a notification says which level is
 * in effect, in place of the one before. The server is the stub, and the client the plugin's own.
 */
class ServerLogLevelsTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor(StubLanguageServer(client = ::XtcLanguageClient))

    @TempDir
    lateinit var directory: Path

    /** The level that the plugin's client answers the server's `workspace/configuration` request for it with, as JSON. */
    private fun answered(): String =
        Gson().toJson(
            editor.server.languageClient
                .configuration(ConfigurationParams(listOf(ConfigurationItem().apply { section = ConfigurationSections.LOG_LEVEL })))
                .awaited(),
        )

    /** Runs [test] with the saved runtime settings restored after it, as the application's settings outlive a test. */
    private fun withSavedSettings(test: (ServerRuntimeSettings) -> Unit) {
        val settings = ServerRuntimeSettings.getInstance()
        val before = settings.state
        try {
            test(settings)
        } finally {
            settings.install(settings.state, before)
        }
    }

    @Test
    fun `each press moves the level on, from TRACE back to ERROR, tells the server, and says the level in its place`() {
        withSavedSettings { settings ->
            settings.selectLogLevel(ServerLogLevel.INFO)
            val project = editor.fixture.project
            val shown = CopyOnWriteArrayList<Notification>()
            project.messageBus.connect(editor.fixture.testRootDisposable).subscribe(
                Notifications.TOPIC,
                object : Notifications {
                    override fun notify(notification: Notification) {
                        if (notification.groupId == ServerLogLevels.NOTIFICATIONS) shown += notification
                    }
                },
            )
            editor.openConnected(editor.file(directory, "App.x", "module App {}\n"))
            assertThat(answered()).isEqualTo("[\"INFO\"]")

            val action = ActionManager.getInstance().getAction("xtc.cycleServerLogLevel")
            val levels =
                (1..4).map {
                    val changes = editor.server.configurationChanges.size
                    runInEdtAndWait {
                        val event = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(project))
                        assertThat(ActionUtil.performAction(action, event).isPerformed).isTrue()
                    }
                    editor.await("the server is told of the change") { editor.server.configurationChanges.size > changes }
                    assertThat(editor.server.configurationChanges.last()).isEqualTo("""{"xtc":{"server":{}}}""")
                    settings.state.logLevel.also { assertThat(answered()).isEqualTo("[\"$it\"]") }
                }
            assertThat(levels).containsExactly(ServerLogLevel.DEBUG, ServerLogLevel.TRACE, ServerLogLevel.ERROR, ServerLogLevel.WARN)

            editor.await("a notification for each press") { shown.size == levels.size }
            val override = ServerLogLevels.override()
            assertThat(shown.map { it.content }).containsExactlyElementsOf(levels.map { ServerLogLevels.message(it, override) })
            // each in place of the one before
            assertThat(shown.dropLast(1)).allMatch(Notification::isExpired)
        }
    }

    @Test
    fun `the notification names the level in effect, which an override keeps whatever the setting says`() {
        assertThat(ServerLogLevels.message(ServerLogLevel.DEBUG, null)).isEqualTo("Ecstasy server log level: DEBUG")
        assertThat(ServerLogLevels.message(ServerLogLevel.DEBUG, ServerLogLevel.Override("XTC_LOG_LEVEL", "TRACE")))
            .startsWith("Ecstasy servers log at XTC_LOG_LEVEL=TRACE, which overrides the setting.")
            .contains("The setting is now DEBUG", "once XTC_LOG_LEVEL is unset")
    }

    @Test
    fun `the page's log level is applied at once, and the actions have their keys`() {
        withSavedSettings { settings ->
            settings.selectLogLevel(ServerLogLevel.INFO)
            editor.openConnected(editor.file(directory, "Page.x", "module Page {}\n"))
            val changes = editor.server.configurationChanges.size
            runInEdtAndWait {
                val page = ServerRuntimeConfigurable()
                val combo =
                    UIUtil.findComponentsOfType(page.createComponent(), ComboBox::class.java).single {
                        it.name ==
                            "xtc.server.logLevel"
                    }
                assertThat(combo.selectedItem).isEqualTo(ServerLogLevel.INFO)
                combo.selectedItem = ServerLogLevel.TRACE
                assertThat(page.isModified).isTrue()
                page.apply()
                assertThat(page.isModified).isFalse()
            }
            assertThat(settings.state.logLevel).isEqualTo(ServerLogLevel.TRACE)
            editor.await("the server is told of the change") { editor.server.configurationChanges.size > changes }
            assertThat(answered()).isEqualTo("[\"TRACE\"]")
        }
        val keymap = KeymapManager.getInstance().activeKeymap
        val chord = KeyStroke.getKeyStroke("ctrl alt X")
        assertThat(keymap.getShortcuts("xtc.cycleServerLogLevel")).contains(KeyboardShortcut(chord, KeyStroke.getKeyStroke("V")))
        assertThat(keymap.getShortcuts("xtc.selectServerLogLevel")).contains(KeyboardShortcut(chord, KeyStroke.getKeyStroke("shift V")))
    }
}
