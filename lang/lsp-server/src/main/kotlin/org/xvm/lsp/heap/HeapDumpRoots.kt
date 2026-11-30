package org.xvm.lsp.heap

/**
 * A heap report's roots ([HeapRoot]) as a heap dump holds them for its analysis ([HprofAnalyzer]): by index, each root's
 * folder, module, cache and objects, and the services that own the caches, which the analysis enters only where a root
 * names one. The server holds one while it dumps its heap. The analysis finds it by its class's name and reads its fields
 * by theirs, so these change together with [HprofAnalyzer].
 */
class HeapDumpRoots(
    roots: List<HeapRoot>,
    boundaries: List<Any>,
) {
    val folders: Array<String> = roots.map { it.folder }.toTypedArray()
    val modules: Array<String> = roots.map { it.module }.toTypedArray()
    val caches: Array<String> = roots.map { it.cache }.toTypedArray()
    val entries: Array<Array<Any?>> = roots.map { it.objects.toTypedArray() }.toTypedArray()
    val boundaries: Array<Any> = boundaries.toTypedArray()
}
