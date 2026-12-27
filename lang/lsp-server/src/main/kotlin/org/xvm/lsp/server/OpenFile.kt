package org.xvm.lsp.server

import java.nio.file.attribute.FileTime

/**
 * A file that the client has open: its [uri], as the client spells it, its [text] there, saved or not, at its [version],
 * and the text that it had as the client opened or last [saved] it, when the file on disk was last [written].
 */
internal data class OpenFile(
    val uri: String,
    val text: String,
    val version: Int,
    val saved: String,
    val written: FileTime?,
)
