package org.xtclang.idea.style

import com.intellij.psi.codeStyle.CodeStyleSettings
import com.intellij.psi.codeStyle.CustomCodeStyleSettings

/**
 * Ecstasy-specific code style settings that extend IntelliJ's standard settings.
 *
 * These settings appear under Settings > Editor > Code Style > Ecstasy and control Ecstasy-specific
 * formatting options beyond what [com.intellij.psi.codeStyle.CommonCodeStyleSettings] provides. The
 * LSP server reads these values when no project-level `xtc-format.toml` is present.
 */
class XtcCodeStyleSettings(
    container: CodeStyleSettings,
) : CustomCodeStyleSettings("XtcCodeStyleSettings", container) {
    /**
     * Continuation indent for `extends`, `implements`, `incorporates`, `delegates` lines. Ecstasy
     * convention: double the normal indent (8 spaces by default).
     */
    @JvmField
    @Suppress("ktlint:standard:property-naming") // IntelliJ settings serialization convention.
    var CONTINUATION_INDENT_SIZE: Int = 8
}
