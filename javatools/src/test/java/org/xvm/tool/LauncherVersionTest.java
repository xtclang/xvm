package org.xvm.tool;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.xvm.asm.BuildInfo;

import static org.xvm.asm.ErrorListener.Silence.DISCARD;
import static org.xvm.asm.ErrorListener.silent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test for launcher version display functionality.
 * Tests that the --version output contains expected git and API information.
 */
public class LauncherVersionTest {
    private static final Pattern PATTERN = Pattern.compile("xdk version .+ \\(\\d+\\.\\d+\\).*");

    /**
     * Test console that captures all output lines.
     */
    private static final class CaptureConsole implements Console {
        private final List<String> lines = new ArrayList<>();

        @Override
        public String out(final Object o) {
            if (o != null) {
                lines.add(o.toString());
            }
            return "";
        }

        @SuppressWarnings("unused")
        public List<String> getLines() {
            return lines;
        }

        public String getAllOutput() {
            return String.join("\n", lines);
        }
    }

    @Test
    public void testVersionOutputFormat() {
        // Capture output via console
        final var console = new CaptureConsole();
        final var args = new String[]{"--version"};

        // Run build --version command
        Launcher.launch(Launcher.CMD_BUILD, args, console, silent(DISCARD));

        final var output = console.getAllOutput().trim();
        assertFalse(output.isEmpty(), "Version output should not be empty");

        // Test that output follows expected format: "xdk version X.Y.Z (major.minor) [commit] (status)"
        assertTrue(output.startsWith("xdk version"),
                  "Version output should start with 'xdk version'");

        // Test that XDK version is present
        final var xdkVersion = BuildInfo.getXdkVersion();
        assertTrue(output.contains(xdkVersion),
                  "Version output should contain XDK version: " + xdkVersion);

        // Test that XVM version is present in (major.minor) format
        final var xvmVersion = BuildInfo.getXvmVersionMajor() + "." + BuildInfo.getXvmVersionMinor();
        assertTrue(output.contains("(" + xvmVersion + ")"),
                  "Version output should contain XVM version: (" + xvmVersion + ")");

        // Test git information if available
        final var gitCommit = BuildInfo.getGitCommit();
        final var gitStatus = BuildInfo.getGitStatus();

        if (!gitCommit.isEmpty()) {
            // Expect full commit ID for better traceability
            assertTrue(output.contains("[" + gitCommit + "]"),
                      "Version output should contain full git commit: [" + gitCommit + "]");
        }

        if (!gitStatus.isEmpty()) {
            assertTrue(output.contains("(" + gitStatus + ")"),
                      "Version output should contain git status: (" + gitStatus + ")");
        }

        // Test overall format pattern
        assertTrue(PATTERN.matcher(output).matches(),
                  "Version output should match expected pattern");
    }

    @Test
    public void testXtcVersionOutput() {
        // xtc --version prints the line that its commands' --version print
        final var xtc = new CaptureConsole();
        assertEquals(0, Launcher.launch("--version", new String[0], xtc, silent(DISCARD)));
        final var build = new CaptureConsole();
        Launcher.launch(Launcher.CMD_BUILD, new String[]{"--version"}, build, silent(DISCARD));

        assertEquals(build.getAllOutput().trim(), xtc.getAllOutput().trim());
        assertTrue(PATTERN.matcher(xtc.getAllOutput().trim()).matches());
    }

    @Test
    public void testRunnerVersionOutput() {
        // Test that run --version also works
        final var console = new CaptureConsole();
        final var args = new String[]{"--version"};

        Launcher.launch(Launcher.CMD_RUN, args, console, silent(DISCARD));

        final var output = console.getAllOutput().trim();
        assertFalse(output.isEmpty(), "Runner version output should not be empty");
        assertTrue(output.startsWith("xdk version"),
                  "Runner version output should also start with 'xdk version'");
    }

    @Test
    public void testCompilerVersionOutput() {
        // Test that build --version also works
        final var console = new CaptureConsole();
        final var args = new String[]{"--version"};

        Launcher.launch(Launcher.CMD_BUILD, args, console, silent(DISCARD));

        final var output = console.getAllOutput().trim();
        assertFalse(output.isEmpty(), "Compiler version output should not be empty");
        assertTrue(output.startsWith("xdk version"),
                  "Compiler version output should also start with 'xdk version'");
    }
}
