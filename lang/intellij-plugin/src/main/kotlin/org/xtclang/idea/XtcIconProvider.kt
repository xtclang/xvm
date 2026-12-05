package org.xtclang.idea

import com.intellij.ide.IconProvider
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import javax.swing.Icon

/** Provides custom icons for Ecstasy files (.x extension). */
class XtcIconProvider : IconProvider() {
    override fun getIcon(
        element: PsiElement,
        flags: Int,
    ): Icon? = xtcIcon.takeIf { element is PsiFile && element.name.endsWith(".x") }

    companion object {
        val xtcIcon: Icon? by lazy {
            runCatching { IconLoader.getIcon("/icons/xtc.svg", XtcIconProvider::class.java) }
                .getOrNull()
        }
    }
}
