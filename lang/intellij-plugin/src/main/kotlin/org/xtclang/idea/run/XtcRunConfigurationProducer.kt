package org.xtclang.idea.run

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile

/**
 * Produces Ecstasy run configurations automatically when the user invokes Run (Ctrl+Shift+R) from a .x
 * file context.
 *
 * This allows users to run Ecstasy modules without manually creating run configurations.
 *
 * It reads only the file's name, text and path, no index, so it is dumb aware: IntelliJ asks it while it indexes too.
 */
class XtcRunConfigurationProducer :
    LazyRunConfigurationProducer<XtcRunConfiguration>(),
    DumbAware {
    override fun getConfigurationFactory(): ConfigurationFactory = xtcRunConfigurationType.configurationFactories.first()

    override fun setupConfigurationFromContext(
        configuration: XtcRunConfiguration,
        context: ConfigurationContext,
        sourceElement: Ref<PsiElement>,
    ): Boolean {
        val file = context.location?.psiElement?.containingFile ?: return false

        // Only handle .x files
        if (!file.name.endsWith(".x")) {
            return false
        }

        // Extract module name from the file (filename without extension)
        val moduleName = extractModuleName(file)
        if (moduleName != null) {
            configuration.moduleName = moduleName
            configuration.moduleUri = sourceUri(file).orEmpty()
            configuration.name = "Run $moduleName"
            configuration.runWith = XtcRunMode.PROJECT
            sourceElement.set(file)
            return true
        }

        return false
    }

    override fun isConfigurationFromContext(
        configuration: XtcRunConfiguration,
        context: ConfigurationContext,
    ): Boolean {
        val file = context.location?.psiElement?.containingFile ?: return false

        if (!file.name.endsWith(".x")) {
            return false
        }

        val moduleName = extractModuleName(file)
        return moduleName != null && configuration.moduleName == moduleName
    }

    private fun sourceUri(file: PsiFile): String? =
        file.virtualFile
            ?.takeIf { it.isInLocalFileSystem }
            ?.toNioPath()
            ?.toUri()
            ?.toString()

    /**
     * Extract the module name from an Ecstasy source file. Looks for "module <name>" declaration in the
     * file content.
     */
    private fun extractModuleName(file: PsiFile): String? {
        val text = file.text
        // Simple regex to find module declaration: module <name> {
        val modulePattern = Regex("""^\s*module\s+(\w+)""", RegexOption.MULTILINE)
        val match = modulePattern.find(text)
        return match?.groupValues?.get(1)
    }
}
