package org.xvm.lsp.adapter.xdk

/** Where a module that the server reads compiled comes from. */
internal enum class XdkModuleOrigin {
    /** The compile of the workspace module's sources as they are now, saved or not. */
    SOURCES,

    /** The XDK library that the server bundles. */
    BUNDLED,

    /** A binary module that the workspace's modules depend on. */
    DEPENDENCY,
}
