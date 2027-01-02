package org.xtclang.plugin.runtime;

import static org.xtclang.plugin.XtcPluginUtils.failure;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jetbrains.annotations.Nullable;

import org.xtclang.plugin.runtime.EmbeddedCompileRequest.Printing;

/**
 * What an EMBEDDED compile prints, for the files that its task names instead of the build's log. They hold what those of a
 * forked compile do: the command line prints its errors to standard output too, so the file for standard error is empty.
 */
final class CompileOutput implements CompileLog, AutoCloseable {
    private final Printing printing;
    private final CompileLog log;
    private final StringBuilder printed = new StringBuilder();

    /**
     * @param printing the files, if any
     * @param log      gets what goes to no file: the plugin's own details, and without a file for standard output, all
     */
    CompileOutput(final Printing printing, final CompileLog log) {
        this.printing = printing;
        this.log = log;
    }

    @Override
    public void log(final Level level, final String message, final @Nullable Throwable thrown) {
        if (printing.stdout() == null || level.compareTo(Level.LIFECYCLE) > 0) {
            log.log(level, message, thrown);
            return;
        }
        printed.append(switch (level) {
            case ERROR -> "Error: ";
            case WARN -> "Warning: ";
            default -> "";
        }).append(message).append(System.lineSeparator());
        if (thrown != null) {
            final var trace = new StringWriter();
            thrown.printStackTrace(new PrintWriter(trace, true));
            printed.append(trace);
        }
    }

    /**
     * Writes the files.
     */
    @Override
    public void close() {
        // standard output's last, as both may be one file
        write(printing.stderr(), "");
        write(printing.stdout(), printed);
    }

    private static void write(final @Nullable File file, final CharSequence text) {
        if (file == null) {
            return;
        }
        final Path path = file.toPath().toAbsolutePath();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, text);
        } catch (final IOException e) {
            throw failure(e, "Cannot write the compiler's output to {}: {}", path, e);
        }
    }
}
