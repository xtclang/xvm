package org.xtclang.plugin.runtime.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Lines that the compiler prints itself reach the log of the compile that printed them, and of no other.
 */
class CompilePrintsTest {
    @Test
    void eachCompileGetsWhatItsThreadsPrint() throws InterruptedException {
        final var others = new ByteArrayOutputStream();
        final var prints = CompilePrints.stream(new PrintStream(others, true, StandardCharsets.UTF_8));
        final var first = new ArrayList<String>();
        final var second = new ArrayList<String>();
        try (var _ = CompilePrints.to((_, message, _) -> first.add(message))) {
            prints.print("one ");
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
        assertEquals(List.of("one line", "no end"), first);
        assertEquals(List.of("två"), second);
        assertEquals("none", others.toString(StandardCharsets.UTF_8));
    }
}
