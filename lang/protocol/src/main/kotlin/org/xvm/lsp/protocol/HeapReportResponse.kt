package org.xvm.lsp.protocol

/**
 * `xtc/heapReport` result: the report's file, plain text in the server's log directory, which the server also logs,
 * and the report's totals on one line.
 */
data class HeapReportResponse(
    val path: String = "",
    val summary: String = "",
)
