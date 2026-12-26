package org.xvm.lsp.adapter.xdk

import org.xvm.asm.FileStructure
import org.xvm.asm.MethodStructure
import org.xvm.lsp.model.Diagnostic

/** Where a module that the server reads compiled comes from. */
internal enum class XdkModuleOrigin {
    /** The compile of the workspace module's sources as they are now, saved or not. */
    SOURCES,

    /** The XDK library that the server bundles. */
    BUNDLED,

    /** A binary module that the workspace's modules depend on. */
    DEPENDENCY,
}

/** A module's compiled code, as [XdkAdapter.compiledCodeAsync] answers it: text, which holds no compiler object. */
internal sealed interface XdkCompiledCode {
    /** The compiled code of the module's methods that were asked for, in the order its file holds them. */
    data class Methods(
        val origin: XdkModuleOrigin,
        val methods: List<XdkCompiledMethod>,
    ) : XdkCompiledCode

    /** A workspace module that does not compile now, with the problems that its compile reports. */
    data class NotCompiled(
        val diagnostics: List<Diagnostic>,
    ) : XdkCompiledCode

    /**
     * A module whose code the server does not show, and why: a workspace module built with another XDK, which the server
     * does not compile for a build, or a module that imports one that is missing.
     */
    data class Unavailable(
        val reason: String,
    ) : XdkCompiledCode

    companion object {
        /** The code of [file]'s methods named [method], or of all of them. */
        fun of(
            file: FileStructure,
            method: String?,
            origin: XdkModuleOrigin,
        ): Methods =
            Methods(
                origin,
                buildList { file.visitChildren({ (it as? MethodStructure)?.let(::add) }, false, true) }
                    .filter { method == null || it.name == method }
                    .map(XdkCompiledMethod::of),
            )
    }
}

/**
 * A method's identity, as `run()` or `Point.sum()`, its name, and its ops as the `xtc disass` command prints them, or
 * null for a method with no code, as an abstract or native one.
 */
internal data class XdkCompiledMethod(
    val identity: String,
    val name: String,
    val code: String?,
) {
    companion object {
        fun of(method: MethodStructure): XdkCompiledMethod =
            XdkCompiledMethod(
                method.identityConstant.pathString,
                method.name,
                method
                    .takeIf { it.hasCode() && !it.isNative }
                    ?.ensureCode()
                    ?.toString()
                    ?.trimEnd(),
            )
    }
}
