package org.xtclang.idea.playbook

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.Project

/** Drives adapter selection and language-service settings through the IDE-side probe. */
@Remote(
    "org.xtclang.idea.playbook.probe.LanguageServicePage",
    plugin = "org.xtclang.playbook.probe",
)
interface LanguageServicePage {
    fun exercise(project: Project)

    fun content(project: Project): String?

    fun expandedContent(project: Project): String?

    fun restore(
        project: Project,
        content: String?,
    )

    fun inlayHints(
        project: Project,
        enabled: Boolean,
    )

    fun referenceCodeLens(
        project: Project,
        enabled: Boolean,
    )

    fun transport(
        project: Project,
        value: String,
    )

    fun adapter(
        project: Project,
        value: String,
    )

    fun saveOwner(
        project: Project,
        value: String,
    )

    fun saveFormatting(
        project: Project,
        enabled: Boolean,
    ): Boolean

    fun indent(
        project: Project,
        value: Int,
    ): Int

    fun formatterTags(
        project: Project,
        enabled: Boolean,
    ): Boolean

    fun wrapComments(
        project: Project,
        enabled: Boolean,
    ): Boolean

    fun editorConfig(
        project: Project,
        enabled: Boolean,
    ): Boolean
}
