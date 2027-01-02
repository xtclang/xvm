package org.xtclang.plugin.runtime;

import static org.xtclang.plugin.XtcPluginUtils.failure;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.jetbrains.annotations.Nullable;

import org.xtclang.plugin.runtime.EmbeddedCompileRequest.Printing;

/**
 * What an EMBEDDED compile prints, for the files that its task names instead of the build's log. As in a forked
 * compile, diagnostics go to the file for standard output, where the command line prints them too. So the file for
 * standard error stays empty.
 */
final class CompileOutput implements CompileLog, AutoCloseable {
    private record Line(Level level, String message, @Nullable Throwable thrown) {
        private String text() {
            final var text = new StringWriter();
            final var writer = new PrintWriter(text);
            writer.println(switch (level) {
                case ERROR -> "Error: " + message;
                case WARN -> "Warning: " + message;
                default -> message;
            });
            if (thrown != null) {
                thrown.printStackTrace(writer);
            }
            return text.toString();
        }
    }

    private final @Nullable File stdout;
    private final CompileLog log;
    private final List<Line> lines = new ArrayList<>();

    /**
     * Makes the files, empty, so that one that cannot be written fails the task before it compiles.
     *
     * @param printing the files, if any
     * @param log      gets what goes to no file: the plugin's own details, and without a file for standard output, all
     */
    CompileOutput(final Printing printing, final CompileLog log) {
        this.stdout = printing.stdout();
        this.log = log;
        create(printing.stderr());
        create(stdout);
    }

    @Override
    public void log(final Level level, final String message, final @Nullable Throwable thrown) {
        if (stdout == null || level.compareTo(Level.LIFECYCLE) > 0) {
            log.log(level, message, thrown);
        } else {
            lines.add(new Line(level, message, thrown));
        }
    }

    /**
     * Writes the file, or logs the lines if it cannot be written.
     */
    @Override
    public void close() {
        if (lines.isEmpty()) {
            return;
        }
        try {
            Files.writeString(stdout.toPath(), lines.stream().map(Line::text).collect(Collectors.joining()));
        } catch (final IOException e) {
            lines.forEach(line -> log.log(line.level(), line.message(), line.thrown()));
            log.log(Level.WARN, "[plugin] The compiler's output is here, as it cannot be written to " + stdout + ": " + e, null);
        }
    }

    private static void create(final @Nullable File file) {
        if (file == null) {
            return;
        }
        final Path path = file.toPath().toAbsolutePath();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, "");
        } catch (final IOException e) {
            throw failure(e, "Cannot write the compiler's output to {}: {}", path, e);
        }
    }
}
