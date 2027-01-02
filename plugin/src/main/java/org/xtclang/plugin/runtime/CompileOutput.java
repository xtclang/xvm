package org.xtclang.plugin.runtime;

import static org.xtclang.plugin.XtcPluginUtils.failure;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.jetbrains.annotations.Nullable;

import org.xtclang.plugin.runtime.EmbeddedCompileRequest.Printing;

/**
 * What an EMBEDDED compile prints, for the files that its task names instead of the build's log. As in a forked
 * compile, diagnostics go to the file for standard output, where the command line prints them too. The file for
 * standard error gets only what the compiler prints there itself.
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
    private final @Nullable File stderr;
    private final CompileLog log;
    // what each file gets
    private final Map<File, List<Line>> lines = new LinkedHashMap<>();

    /**
     * Makes the files, empty, so that one that cannot be written fails the task before it compiles.
     *
     * @param printing the files, if any
     * @param log      gets what goes to no file: the plugin's own details, and without a file for standard output, all
     */
    CompileOutput(final Printing printing, final CompileLog log) {
        this.log = log;
        final File errors = create(printing.stderr());
        this.stdout = create(printing.stdout());
        this.stderr = isSame(errors, stdout) ? stdout : errors;
    }

    @Override
    public void log(final Level level, final String message, final @Nullable Throwable thrown) {
        final File file = switch (level) {
            case ERROR, WARN, LIFECYCLE -> stdout;
            case STDERR -> stderr;
            case INFO, DEBUG -> null;
        };
        if (file == null) {
            log.log(level, message, thrown);
        } else {
            lines.computeIfAbsent(file, _ -> new ArrayList<>()).add(new Line(level, message, thrown));
        }
    }

    /**
     * Writes the files, or logs the lines of one that cannot be written.
     */
    @Override
    public void close() {
        lines.forEach((file, printed) -> {
            try {
                Files.writeString(file.toPath(), printed.stream().map(Line::text).collect(Collectors.joining()));
            } catch (final IOException e) {
                printed.forEach(line -> log.log(line.level(), line.message(), line.thrown()));
                log.log(Level.WARN, "[plugin] The compiler's output is here, as it cannot be written to " + file + ": " + e, null);
            }
        });
    }

    // one file may have two names
    private static boolean isSame(final @Nullable File file, final @Nullable File other) {
        try {
            return file != null && other != null && Files.isSameFile(file.toPath(), other.toPath());
        } catch (final IOException e) {
            throw failure(e, "Cannot write the compiler's output to {}: {}", file, e);
        }
    }

    private static @Nullable File create(final @Nullable File file) {
        if (file == null) {
            return null;
        }
        final Path path = file.toPath().toAbsolutePath();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, "");
            // where a link leads now, also if it leads elsewhere once this is written
            return path.toRealPath().toFile();
        } catch (final IOException e) {
            throw failure(e, "Cannot write the compiler's output to {}: {}", path, e);
        }
    }
}
