package org.xvm.lsp.protocol

/**
 * `xtc/heapReport` parameters. With [dump], the server also dumps its heap and has the dump analyzed in a JVM of its
 * own, which takes a full collection, a dump of every live object and its parse: heavy, and so only when asked for. The
 * dump is deleted once analyzed, unless [keepDump].
 */
data class HeapReportParams(
    val dump: Boolean? = null,
    val keepDump: Boolean? = null,
)

/**
 * `xtc/heapReport` result: the report's file, plain text in the server's log directory, which the server also logs,
 * and the report's totals on one line.
 */
data class HeapReportResponse(
    val path: String = "",
    val summary: String = "",
    /** With a dump: what it took, a full collection, the dump and its parse, and whether the dump was kept. */
    val dump: String? = null,
    /** The dump's file, when the request kept it. */
    val dumpPath: String? = null,
)
