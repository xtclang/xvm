package org.xvm.lsp.heap

/**
 * One root of a heap report: the objects that one cache of the server holds, for one module of one workspace folder,
 * or for a part of the server that no module owns, whose [folder] is then a name in brackets, such as `[bundled XDK]`.
 * A [Class] among the [objects] stands for its static fields, as a Kotlin object keeps its state in them.
 */
class HeapRoot(
    val folder: String,
    val module: String,
    val cache: String,
    val objects: List<Any?>,
) {
    companion object {
        /** The libraries that the server bundles, which every module compiles against. */
        const val BUNDLED: String = "[bundled XDK]"

        /** The binary libraries that the host gives the workspace, outside the bundle. */
        const val BINARIES: String = "[binary dependencies]"

        /** The modules and files that no workspace folder holds. */
        const val NO_FOLDER: String = "[no folder]"

        /** What the adapter keeps for the whole graph rather than for one module. */
        const val ADAPTER: String = "[adapter]"

        /** The editors' documents and what the server keeps of its answers about them. */
        const val DOCUMENTS: String = "[documents]"

        /** What the server's services hold beside the caches above: the rest of what they reach. */
        const val REMAINDER: String = "[remainder]"
    }
}
