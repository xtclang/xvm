package org.xvm.lsp

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import org.slf4j.LoggerFactory
import java.util.concurrent.CopyOnWriteArrayList

/** Runs [body] while [lines] gets each line that the server's loggers log at INFO or above, as it is logged. */
fun <T> logged(
    lines: MutableList<String>,
    body: () -> T,
): T = captured({ lines += it.formattedMessage }, body)

/** The lines that the server's loggers log at INFO or above while [body] runs, each given to [seen] as it is logged. */
fun logged(
    seen: (String) -> Unit = {},
    body: () -> Unit,
): List<String> {
    val lines = CopyOnWriteArrayList<String>()
    val line = { event: ILoggingEvent ->
        lines += event.formattedMessage
        seen(event.formattedMessage)
    }
    captured(line, body)
    return lines
}

/**
 * Runs [body] with the server's loggers at DEBUG, while [lines] gets each line that they log at DEBUG or above, with its
 * level, as it is logged.
 */
fun <T> loggedAtDebug(
    lines: MutableList<Pair<Level, String>>,
    body: () -> T,
): T {
    val logger = LoggerFactory.getLogger("org.xvm.lsp") as Logger
    val level = logger.level
    logger.level = Level.DEBUG
    try {
        return captured({ lines += it.level to it.formattedMessage }, body)
    } finally {
        logger.level = level
    }
}

private fun <T> captured(
    line: (ILoggingEvent) -> Unit,
    body: () -> T,
): T {
    val logger = LoggerFactory.getLogger("org.xvm.lsp") as Logger
    val appender =
        object : AppenderBase<ILoggingEvent>() {
            override fun append(event: ILoggingEvent) = line(event)
        }.apply { start() }
    logger.addAppender(appender)
    try {
        return body()
    } finally {
        logger.detachAppender(appender)
        appender.stop()
    }
}
