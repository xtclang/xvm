package org.xtclang.idea.run

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import org.xtclang.idea.XtcIconProvider
import org.xtclang.idea.xtcIcon
import javax.swing.Icon

/**
 * Run configuration type for Ecstasy applications.
 *
 * `getId()` and `XtcConfigurationFactory.getId()` are internal identifiers persisted in
 * workspace.xml across sessions — they MUST remain stable ("XtcRunConfiguration",
 * "XtcConfigurationFactory") even though everything user-facing now reads "Ecstasy".
 *
 * It is dumb aware, so that IntelliJ shows, and starts, its configurations' Run and Debug while it indexes: what a run
 * or debug session does is the language server's, Gradle's or `xtc`'s, and none of it reads an index.
 */
class XtcRunConfigurationType :
    ConfigurationType,
    DumbAware {
    override fun getDisplayName(): String = "Ecstasy Application"

    override fun getConfigurationTypeDescription(): String = "Run an Ecstasy application"

    override fun getIcon(): Icon = xtcIcon ?: com.intellij.icons.AllIcons.FileTypes.Any_type

    override fun getId(): String = "XtcRunConfiguration"

    override fun getConfigurationFactories(): Array<ConfigurationFactory> = arrayOf(XtcConfigurationFactory(this))
}

/**
 * The registered type. RunManager lists a type's configurations by the type's identity, so a configuration
 * made from another instance's factory is not among them, and a producer never finds it again.
 */
internal val xtcRunConfigurationType: XtcRunConfigurationType
    get() = ConfigurationTypeUtil.findConfigurationType(XtcRunConfigurationType::class.java)

/** Factory for creating Ecstasy run configurations. */
class XtcConfigurationFactory(
    type: ConfigurationType,
) : ConfigurationFactory(type) {
    override fun getId(): String = "XtcConfigurationFactory"

    override fun getName(): String = "Ecstasy Application"

    override fun createTemplateConfiguration(project: Project): RunConfiguration = XtcRunConfiguration(project, this, "Ecstasy Application")
}
