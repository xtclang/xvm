package org.xtclang.idea.lsp

import com.intellij.codeInsight.actions.onSave.FormatOnSaveOptions
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.BalloonImpl
import com.intellij.ui.ColorUtil
import com.intellij.util.ui.JBUI
import com.redhat.devtools.lsp4ij.LanguageServerFactory
import com.redhat.devtools.lsp4ij.client.features.LSPClientFeatures
import com.redhat.devtools.lsp4ij.server.JavaProcessCommandBuilder
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider
import org.eclipse.lsp4j.services.LanguageServer
import org.xtclang.idea.PluginPaths
import org.xtclang.idea.XtcFileType
import org.xvm.lsp.protocol.ServerProperties
import org.xvm.lsp.protocol.XtcServerProtocol
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared build properties loaded once at class initialization time. This avoids concurrent
 * getResourceAsStream() calls which can cause "Inflater wants input" errors in IntelliJ's
 * PluginClassLoader.
 */
private object LspBuildProperties {
    private val logger = logger<LspBuildProperties>()

    val properties: Properties =
        Properties().apply {
            LspBuildProperties::class.java.getResourceAsStream("/lsp-version.properties")?.use {
                load(it)
            } ?: logger.error("lsp-version.properties not found in plugin resources!")
        }

    val version: String
        get() = properties.getProperty("lsp.version", "?")

    val adapter: String
        get() = properties.getProperty("lsp.adapter", "compiler")

    val buildTime: String
        get() = properties.getProperty("lsp.build.time", "?")

    val commit: String
        get() = properties.getProperty("lsp.commit", "?")

    val buildInfo: String
        get() = "v$version built $buildTime from $commit"
}

/** What git and the build say where they cannot name a branch: a detached HEAD, or a tree without a repository. */
private val NO_BRANCH = setOf("HEAD", "detached-head", "unknown", "?")

/**
 * The startup notice's details of the server's build, from its lsp-version.properties: the version, which every snapshot
 * shares, when it was built, in [zone], and the commit and branch it was built from, which tell one snapshot from the next.
 */
internal fun buildDetails(
    properties: Properties,
    zone: ZoneId = ZoneId.systemDefault(),
): List<Pair<String, String>> {
    val time = properties.getProperty("lsp.build.time", "?")
    val built =
        runCatching { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(zone).format(Instant.parse(time)) }
            .getOrDefault(time)
    val commit = properties.getProperty("lsp.commit", "?").take(10)
    val branch = properties.getProperty("lsp.branch", "?")
    return listOf(
        "Version" to properties.getProperty("lsp.version", "?"),
        "Built" to built,
        "Commit" to if (branch in NO_BRANCH) commit else "$commit ($branch)",
    )
}

/**
 * Factory for creating Ecstasy Language Server connections.
 *
 * The server runs OUT-OF-PROCESS as a separate Java process for classloader isolation (avoids lsp4j
 * version conflicts with LSP4IJ) and crash/memory isolation. It uses IntelliJ's own JBR 25 runtime
 * via LSP4IJ's [JavaProcessCommandBuilder].
 */
class XtcLanguageServerFactory : LanguageServerFactory {
    private val logger = logger<XtcLanguageServerFactory>()

    override fun createConnectionProvider(project: Project): XtcLspConnectionProvider =
        XtcLspConnectionProvider(project).also {
            logger.info(
                "Creating Ecstasy LSP connection provider (out-of-process) - ${LspBuildProperties.buildInfo}",
            )
        }

    override fun createLanguageClient(project: Project): XtcLanguageClient = XtcLanguageClient(project)

    override fun createClientFeatures(): LSPClientFeatures = XtcClientFeatures()

    override fun getServerInterface(): Class<out LanguageServer> = XtcServerProtocol::class.java
}

/**
 * Out-of-process LSP server connection using LSP4IJ's [OSProcessStreamConnectionProvider].
 *
 * Uses [JavaProcessCommandBuilder] to resolve IntelliJ's JBR java binary and build the server
 * command line. We use [OSProcessStreamConnectionProvider] (not the simpler
 * [com.redhat.devtools.lsp4ij.server.ProcessStreamConnectionProvider]) because it leverages
 * IntelliJ's [com.intellij.execution.process.OSProcessHandler] for proper process lifecycle
 * management and stderr capture in LSP4IJ's Language Servers panel.
 *
 * The server JAR is in `bin/` (not `lib/`) to avoid classloader conflicts with LSP4IJ's bundled
 * lsp4j.
 */
class XtcLspConnectionProvider(
    private val project: Project,
) : OSProcessStreamConnectionProvider() {
    private val logger = logger<XtcLspConnectionProvider>()
    private val support = project.getService(ServerSupportLogs::class.java)
    private val launch = support.begin("Resolving the bundled Ecstasy server and Java runtime.\n")
    private val adapter = LanguageAdapter.fromSetting(LanguageServiceSettings.validated(project).adapter)
    private val adapterName = if (adapter == LanguageAdapter.DEFAULT) LspBuildProperties.adapter else adapter.setting

    /** Whether the server was told to stop, so that its end is no crash. */
    @Volatile
    private var stopping = false

    companion object {
        internal const val LSP_SERVER_JAR = "xtc-lsp-server.jar"
        private const val LANGUAGE_SERVER_ID = "xtcLanguageServer"

        /** Ensures the "started" notification shows once per IDE session, and again only at a restart that a user asks for. */
        private val startNotificationShown = AtomicBoolean(false)

        /**
         * How a user adds the modules of other folders that use the project's, which the server names when a rename or
         * safe delete changes what modules outside the project may use.
         */
        internal val ADD_CONSUMERS =
            mapOf("xtcAddConsumers" to "use Add consumers from folders in Settings | Languages & Frameworks | Ecstasy | Compiler")

        /** The initialization option of a first compiler configuration, in the shape of the `xtc.compiler` section. */
        internal const val INITIAL_COMPILER = "xtcCompiler"

        /**
         * Resolve the LSP server JAR from a plugin directory. Returns the path to
         * `bin/xtc-lsp-server.jar` if it exists, or null otherwise.
         */
        internal fun resolveServerJar(pluginDir: Path): Path? = PluginPaths.resolveInBin(pluginDir, LSP_SERVER_JAR)
    }

    init {
        addLogErrorHandler { support.append(launch, it) }
        // LSP4IJ runs these only for a process that ends without its stop
        addUnexpectedServerStopHandler { XtcGotItTooltips.serverStopped(project) }
        try {
            configureCommand()
        } catch (failure: Exception) {
            support.append(launch, "Startup failed: ${failure.message}\n")
            throw failure
        }
    }

    private fun configureCommand() {
        val serverJar = findServerJar()

        // JavaProcessCommandBuilder resolves IntelliJ's JBR java binary automatically
        // and handles debug port configuration from LSP4IJ's per-server settings.
        val commands =
            JavaProcessCommandBuilder(project, LANGUAGE_SERVER_ID)
                .setJar(serverJar.toString())
                .create()

        // Insert JVM args before -jar (JavaProcessCommandBuilder doesn't support custom VM args)
        val jarIndex = commands.indexOf("-jar")
        commands.addAll(
            jarIndex,
            buildList {
                addAll(ServerRuntimeSettings.getInstance().launchArguments())
                addAll(adapter.launchArguments())
                add("-Dapple.awt.UIElement=true") // macOS: no dock icon
                add("-Djava.awt.headless=true") // No GUI components
                // the server's own properties that the IDE runs with, as runIde and the playbooks set them: the log level,
                // which then overrides the Log level setting, the trace and log settings, semantic tokens, and
                // xtc.lsp.test.holdReferences, a test seam that only the IntelliJ playbook's X145 sets; the server reads its
                // XTC_* environment variables itself, as it inherits them
                listOf(
                    ServerProperties.LOG_LEVEL,
                    ServerProperties.SEMANTIC_TOKENS,
                    ServerProperties.TRACE_DIRECTORY,
                    "xtc.trace.level",
                    "xtc.trace.totalSizeMb",
                    ServerProperties.LOGS_DIRECTORY,
                    ServerProperties.STDERR_LEVEL,
                    ServerProperties.HOLD_REFERENCES,
                ).mapNotNullTo(this) { key ->
                    System.getProperty(key)?.let { "-D$key=$it" }
                }
            },
        )

        // Convert to GeneralCommandLine for OSProcessStreamConnectionProvider.
        // OSProcessStreamConnectionProvider uses IntelliJ's OSProcessHandler which
        // captures stderr and feeds it to LSP4IJ's Language Servers panel log tab.
        val commandLine =
            GeneralCommandLine(commands).apply {
                project.basePath?.let { withWorkDirectory(it) }
            }
        setCommandLine(commandLine)
        support.append(launch, "Command: ${commandLine.commandLineString}\n")

        logger.info(
            "Ecstasy LSP command configured (v${LspBuildProperties.version}, " +
                "adapter=$adapterName): ${commandLine.commandLineString}",
        )
    }

    override fun getInitializationOptions(rootUri: VirtualFile?): Any =
        LanguageServiceSettings
            .validated(project)
            .initializationOptions(
                // native Actions on Save owns formatting while it reformats Ecstasy files
                FormatOnSaveOptions.getInstance(project).let { it.isRunOnSaveEnabled && it.isFileTypeSelected(XtcFileType) },
                ServerRuntimeSettings.getInstance().state.serverOptions(),
            ) + ADD_CONSUMERS +
            // a first compiler configuration of the project's exclusions alone, so that the server's first walk, which
            // comes before it asks for the compiler's section, leaves them out
            mapOf(INITIAL_COMPILER to ProjectExclusions.read(project).fields())

    override fun start() {
        logger.info("Starting Ecstasy LSP Server (out-of-process via JBR)")
        // taken before anything can fail, so that a restart that fails to start leaves no notice to a later start's
        val restarted = XtcConnections.of(project).restartRequested()
        // LSP4IJ starts on a pooled thread, so the project can be disposed first; a stopped provider refuses to start
        if (project.isDisposed) super.stop()
        try {
            super.start()
            pid?.let { support.process(launch, it) }
        } catch (failure: Exception) {
            support.append(launch, "Startup failed: ${failure.message}\n")
            throw failure
        }

        logger.info(
            "Ecstasy LSP Server process started (v${LspBuildProperties.version}, adapter=$adapterName, pid=$pid)",
        )
        if (adapterName == LanguageAdapter.TREE_SITTER.setting) XtcGotItTooltips.treeSitterStarted(project)

        // not at a restart that LSP4IJ makes, as after a crash, nor at one that a change of settings makes
        if (startNotificationShown.compareAndSet(false, true) || restarted) {
            val labelColor = ColorUtil.toHtmlColor(JBUI.CurrentTheme.ContextHelp.FOREGROUND)

            // one line of label and value pairs, which never breaks within one
            fun line(details: List<Pair<String, String>>) =
                details.joinToString(separator = "&nbsp;&nbsp;·&nbsp;&nbsp;") { (label, value) ->
                    "<font color='$labelColor'>$label</font>&nbsp;${StringUtil.escapeXmlEntities(value)}"
                }
            showNotification(
                title = "Ecstasy Language Server Started",
                content =
                    "<small>" + line(buildDetails(LspBuildProperties.properties)) + "<br>" +
                        line(listOf("Adapter" to adapterName, "PID" to pid.toString())) + "</small>",
                type = NotificationType.INFORMATION,
            )
        }
    }

    override fun addUnexpectedServerStopHandler(handler: Runnable) = super.addUnexpectedServerStopHandler { if (!stopping) handler.run() }

    /**
     * Ends the server's own process first, as LSP4IJ's stop ends it with every process under it: one of them is Gradle's
     * daemon, when the server's Gradle run started it, in which a terminal or another window may be building. The server's
     * workers end by themselves once their input does.
     */
    override fun stop() {
        logger.info("Stopping Ecstasy LSP Server")
        stopping = true
        try {
            processHandler?.process?.destroyForcibly()?.waitFor()
        } finally {
            super.stop()
        }
        support.append(launch, "\nConnection stopped.\n")
        logger.info("Ecstasy LSP Server stopped")
    }

    private fun findServerJar(): Path = PluginPaths.findServerJar(LSP_SERVER_JAR)

    private fun showNotification(
        title: String,
        content: String,
        type: NotificationType,
    ) {
        object : Notification("Ecstasy Language Server", title, content, type) {
            override fun setBalloon(balloon: Balloon) {
                super.setBalloon(balloon)
                // The IDE timer pauses during interaction and hides only the balloon, keeping
                // the startup details in Notifications and the log for later inspection.
                (balloon as? BalloonImpl)?.apply {
                    startSmartFadeoutTimer(8_000)
                    // Smart fadeout alone waits for input before starting its clock. Also
                    // schedule it now so an untouched startup balloon disappears.
                    startFadeoutTimer(8_000)
                }
            }
        }.notify(project)
    }
}
