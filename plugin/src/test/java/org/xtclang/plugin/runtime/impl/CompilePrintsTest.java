package org.xtclang.plugin.runtime.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.xtclang.plugin.runtime.CompileLog.Level;

/**
 * Lines that the compiler prints itself reach the log of the compile that printed them, and of no other.
 */
class CompilePrintsTest {
    @Test
    void eachCompileGetsWhatItsThreadsPrint() throws InterruptedException {
        final var others = new ByteArrayOutputStream();
        final var process = new PrintStream(others, true, StandardCharsets.UTF_8);
        final var prints = CompilePrints.stream(Level.LIFECYCLE, process);
        final var errors = CompilePrints.stream(Level.STDERR, process);
        final var first = new ArrayList<String>();
        final var second = new ArrayList<String>();
        try (var _ = CompilePrints.to((level, message, _) -> first.add(level + " " + message))) {
            prints.print("one ");
            errors.println("apart");
            final var other = new Thread(() -> {
                try (var _ = CompilePrints.to((_, message, _) -> second.add(message))) {
                    prints.println("två");
                }
            });
            other.start();
            other.join();
            final var started = new Thread(() -> prints.println("line"));
            started.start();
            started.join();
            prints.print("no end");
        }
        prints.print("none");
        assertEquals(List.of("STDERR apart", "LIFECYCLE one line", "LIFECYCLE no end"), first);
        assertEquals(List.of("två"), second);
        assertEquals("none", others.toString(StandardCharsets.UTF_8));
    }
}
