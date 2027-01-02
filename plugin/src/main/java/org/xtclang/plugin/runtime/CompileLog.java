package org.xtclang.plugin.runtime;

import java.util.Arrays;

import org.jetbrains.annotations.Nullable;

/**
 * Where an EMBEDDED compile logs. In the daemon that is the task's logger. A compiler process has no Gradle classes, and
 * sends its lines to the daemon, which gives them to that logger.
 */
@FunctionalInterface
public interface CompileLog {
    /**
     * The levels, named as Gradle's, and {@code STDERR}: what the compiler prints to standard error itself, which a build
     * logs as an error, as it does a forked compile's.
     */
    enum Level {
        ERROR, WARN, STDERR, LIFECYCLE, INFO, DEBUG
    }

    /**
     * @param level   the line's level
     * @param message the line
     * @param thrown  what to log with it, with its stack trace; null for nothing
     */
    void log(Level level, String message, @Nullable Throwable thrown);

    /**
     * Logs a line at the info level.
     *
     * @param template  the line, with a {} for each argument
     * @param arguments the arguments, and after them, if there is one, an exception to log with the line
     */
    default void info(final String template, final Object... arguments) {
        log(Level.INFO, template, arguments);
    }

    /**
     * Logs a line at the debug level, as {@link #info} does.
     */
    default void debug(final String template, final Object... arguments) {
        log(Level.DEBUG, template, arguments);
    }

    private void log(final Level level, final String template, final Object[] arguments) {
        final var line = new StringBuilder();
        int from = 0;
        int next = 0;
        for (int at = template.indexOf("{}"); at >= 0 && next < arguments.length; at = template.indexOf("{}", from)) {
            line.append(template, from, at).append(arguments[next++]);
            from = at + 2;
        }
        line.append(template, from, template.length());
        final var thrown = Arrays.stream(arguments, next, arguments.length)
            .filter(Throwable.class::isInstance).map(Throwable.class::cast)
            .findFirst().orElse(null);
        log(level, line.toString(), thrown);
    }
}
