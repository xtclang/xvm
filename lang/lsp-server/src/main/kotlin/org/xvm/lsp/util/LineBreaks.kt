package org.xvm.lsp.util

/** A line break as the protocol's positions count lines: CRLF, CR or LF. The compiler's lexer also ends a line at VT, FF, NEL, LS and PS. */
internal val lineBreaks = Regex("\r\n|\r|\n")

/** The first line break the text has, which the lines an edit adds to it repeat; LF in a text of one line. */
internal fun String.firstLineBreak(): String = lineBreaks.find(this)?.value ?: "\n"

/** The offset at which each of the text's lines starts. */
internal fun String.lineStarts(): List<Int> = listOf(0) + lineBreaks.findAll(this).map { it.range.last + 1 }
