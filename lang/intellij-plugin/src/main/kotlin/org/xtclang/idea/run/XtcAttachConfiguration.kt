package org.xtclang.idea.run

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.redhat.devtools.lsp4ij.dap.DebugAdapterManager
import com.redhat.devtools.lsp4ij.dap.configurations.DAPRunConfigurationBase
import com.redhat.devtools.lsp4ij.dap.definitions.DebugAdapterServerDefinition
import org.jdom.Element
import org.xtclang.idea.XtcIconProvider
import org.xtclang.idea.dap.XtcDebugAdapterFactory
import org.xtclang.idea.run.EvaluationLimits.limitRows
import org.xtclang.idea.xtcIcon
import javax.swing.Icon

/**
 * Attaches the debugger to an Ecstasy program that runs outside the IDE under the launcher's `--debug`, as in
 * `xec --debug listen:127.0.0.1:5005,suspend App.x`, whose XDK has the debugger's agent: Debug starts a debug session in
 * the language server, which attaches to the program's debugger agent at [host] and [port] on this machine, with the
 * program's [token] if it was given one, and with [stopOnEntry], stops a program that waits for the debugger at its
 * first line. Stopping the session detaches, and the program runs on. It has no Run.
 */
class XtcAttachConfiguration(
    project: Project,
    factory: ConfigurationFactory,
    name: String,
) : DAPRunConfigurationBase<Any>(project, factory, name) {
    var host: String = DEFAULT_HOST
    var port: Int = DEFAULT_PORT
    var token: String = ""
    var stopOnEntry: Boolean = false // A program that waits for the debugger stops at its first line
    var evaluationTimeLimit: Int = EvaluationLimits.EVALUATION_DEFAULT // How long Evaluate Expression's code may run, in ms
    var lazyValueTimeLimit: Int = EvaluationLimits.LAZY_VALUE_DEFAULT // How long a lazy value's code may run, in ms

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = XtcAttachSettingsEditor()

    override fun checkConfiguration() {
        if (port !in 1..65535) throw RuntimeConfigurationError("The port must be between 1 and 65535")
        EvaluationLimits.check(evaluationTimeLimit, lazyValueTimeLimit)
    }

    override fun canRun(executorId: String): Boolean = executorId == DefaultDebugExecutor.EXECUTOR_ID

    override fun getDebugAdapterServer(): DebugAdapterServerDefinition? =
        DebugAdapterManager.getInstance().getDebugAdapterServerById(XtcDebugAdapterFactory.SERVER_ID)

    /** The arguments of the session's `attach`, as the language server takes them. */
    fun dapParameters(): Map<String, Any> =
        buildMap {
            put("type", "xtc")
            put("request", "attach")
            put("host", host)
            put("port", port)
            token.takeIf { it.isNotEmpty() }?.let { put("token", it) }
            if (stopOnEntry) put("stopOnEntry", true)
            putAll(EvaluationLimits.parameters(evaluationTimeLimit, lazyValueTimeLimit))
        }

    override fun readExternal(element: Element) {
        super.readExternal(element)
        host = element.getAttributeValue("host")?.takeIf { it.isNotBlank() } ?: DEFAULT_HOST
        port = element.getAttributeValue("port")?.toIntOrNull() ?: DEFAULT_PORT
        token = element.getAttributeValue("token").orEmpty()
        stopOnEntry = element.getAttributeValue("stopOnEntry")?.toBoolean() ?: false
        evaluationTimeLimit = EvaluationLimits.read(element, EvaluationLimits.EVALUATION, EvaluationLimits.EVALUATION_DEFAULT)
        lazyValueTimeLimit = EvaluationLimits.read(element, EvaluationLimits.LAZY_VALUE, EvaluationLimits.LAZY_VALUE_DEFAULT)
    }

    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        element.setAttribute("host", host)
        element.setAttribute("port", port.toString())
        element.setAttribute("token", token)
        element.setAttribute("stopOnEntry", stopOnEntry.toString())
        element.setAttribute(EvaluationLimits.EVALUATION, evaluationTimeLimit.toString())
        element.setAttribute(EvaluationLimits.LAZY_VALUE, lazyValueTimeLimit.toString())
    }

    internal companion object {
        const val DEFAULT_HOST = "localhost"
        const val DEFAULT_PORT = 5005

        /**
         * The `--debug` option of `xec` and `xtc run` for a program that waits before its first line for an attach on
         * [port] of this machine.
         */
        fun debugOption(port: Int): String = "--debug listen:127.0.0.1:$port,suspend"
    }
}

/**
 * The type of [XtcAttachConfiguration]. `getId()` and the factory's are persisted in workspace.xml, so they must stay
 * as they are.
 */
class XtcAttachConfigurationType : ConfigurationType {
    override fun getDisplayName(): String = "Ecstasy Attach"

    override fun getConfigurationTypeDescription(): String = "Attach the debugger to an Ecstasy program run with --debug"

    override fun getIcon(): Icon = xtcIcon ?: com.intellij.icons.AllIcons.FileTypes.Any_type

    override fun getId(): String = "XtcAttachConfiguration"

    override fun getConfigurationFactories(): Array<ConfigurationFactory> = arrayOf(XtcAttachConfigurationFactory(this))
}

class XtcAttachConfigurationFactory(
    type: ConfigurationType,
) : ConfigurationFactory(type) {
    override fun getId(): String = "XtcAttachConfigurationFactory"

    override fun getName(): String = "Ecstasy Attach"

    override fun createTemplateConfiguration(project: Project): RunConfiguration = XtcAttachConfiguration(project, this, "Ecstasy Attach")
}

/** The settings of an [XtcAttachConfiguration], with the option to run the program with. */
class XtcAttachSettingsEditor : SettingsEditor<XtcAttachConfiguration>() {
    private var host = XtcAttachConfiguration.DEFAULT_HOST
    private var port = XtcAttachConfiguration.DEFAULT_PORT
    private var token = ""
    private var stopOnEntry = false
    private var evaluationTimeLimit = EvaluationLimits.EVALUATION_DEFAULT
    private var lazyValueTimeLimit = EvaluationLimits.LAZY_VALUE_DEFAULT

    private val editorPanel by lazy {
        panel {
            row("Host:") {
                textField()
                    .bindText(::host)
                    .comment("This machine's name or loopback address, where the program listens")
            }
            row("Port:") {
                intTextField(1..65535)
                    .bindIntText(::port)
                    .comment("Run the program with ${XtcAttachConfiguration.debugOption(XtcAttachConfiguration.DEFAULT_PORT)}")
            }
            row("Token:") {
                textField()
                    .bindText(::token)
                    .comment("The token the program's --debug option gives, if it gives one")
            }
            row {
                checkBox("Stop at the program's first line")
                    .bindSelected(::stopOnEntry)
                    .comment("For a program that waits for the debugger, as the option's suspend has it")
            }
            limitRows(::evaluationTimeLimit, ::lazyValueTimeLimit)
        }
    }

    override fun createEditor(): DialogPanel = editorPanel

    override fun applyEditorTo(config: XtcAttachConfiguration) {
        editorPanel.apply()
        config.host = host
        config.port = port
        config.token = token
        config.stopOnEntry = stopOnEntry
        config.evaluationTimeLimit = evaluationTimeLimit
        config.lazyValueTimeLimit = lazyValueTimeLimit
    }

    override fun resetEditorFrom(config: XtcAttachConfiguration) {
        host = config.host
        port = config.port
        token = config.token
        stopOnEntry = config.stopOnEntry
        evaluationTimeLimit = config.evaluationTimeLimit
        lazyValueTimeLimit = config.lazyValueTimeLimit
        editorPanel.reset()
    }
}
