package org.xtclang.idea

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project

/**
 * The parent of what the plugin registers for a project: the platform disposes it when the project closes and when the
 * plugin is unloaded, which a parent of the project itself would outlive.
 */
@Service(Service.Level.PROJECT)
internal class XtcProjectDisposable : Disposable {
    override fun dispose() {}

    companion object {
        /** The plugin's parent disposable for [project]. */
        fun of(project: Project): Disposable = project.service<XtcProjectDisposable>()
    }
}
