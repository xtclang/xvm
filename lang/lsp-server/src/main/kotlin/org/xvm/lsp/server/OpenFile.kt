package org.xvm.lsp.server

/** A file that the client has open: its [uri], as the client spells it, and its [text] there, saved or not, at its [version]. */
internal data class OpenFile(
    val uri: String,
    val text: String,
    val version: Int,
)
