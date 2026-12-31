package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The lines that {@link CompileLog} makes of its templates, which are the ones that Gradle's logger makes of them.
 */
class CompileLogTest {
    private final List<String> lines = new ArrayList<>();
    private final CompileLog log = (level, message, thrown) -> lines.add(level + " " + message + " " + thrown);

    @Test
    void argumentsTakeTheirPlacesAndAnExceptionAfterThemIsLoggedWithTheLine() {
        final var e = new IOException("why");
        log.info("{} of {}", 1, "a {}");
        log.debug("Cannot read {}", "file", e);
        log.info("It is {}", e);
        log.info("{} and {}", "one");
        log.info("plain");
        assertEquals(List.of("INFO 1 of a {} null", "DEBUG Cannot read file " + e, "INFO It is " + e + " null",
            "INFO one and {} null", "INFO plain null"), lines);
    }
}
