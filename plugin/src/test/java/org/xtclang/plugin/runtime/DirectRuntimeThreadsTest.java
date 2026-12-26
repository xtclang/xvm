package org.xtclang.plugin.runtime;

import static java.util.concurrent.TimeUnit.SECONDS;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.services.BuildServiceParameters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xtclang.plugin.XtcLauncherRuntime;

/**
 * A DIRECT run's runtime ends with the run, its worker threads and its timer's thread with it, so that no thread keeps
 * the loader, and everything its runs loaded, in the Gradle daemon.
 *
 * <p>The test compiles and runs a module through the build service, as DIRECT tasks do, in an isolated loader over the
 * javatools jar of this build. It tells the threads of its run from any other by their context class loader: a marker
 * that the test thread has while it compiles and runs, and that the threads the run starts inherit. It waits for those
 * threads to end, with a limit for the case that they don't; it never waits for the garbage collector.
 */
class DirectRuntimeThreadsTest {
    private static final long LIMIT_SECONDS = 30;
    private static final Logger LOGGER = Logging.getLogger(DirectRuntimeThreadsTest.class);
    private static final String WORKER = "XvmWorker@";
    private static final String TIMER = "ecstasy:LocalClock";

    @Test
    void aRunsWorkerAndTimerThreadsEndWithTheRun(@TempDir final Path dir) throws Exception {
        final var javatools = resourceFiles("direct-runtime/javatools");
        final var modules = resourceFiles("direct-runtime/modules");
        final var output = Files.createDirectories(dir.resolve("build")).toFile();
        // it also fails unless its injection arrives whole
        final var source = Files.writeString(dir.resolve("Threads.x"), """
            module Threads {
                void run() {
                    @Inject String greeting;
                    assert greeting == "hi=there";
                }
            }
            """).toFile();
        final var runtime = new XtcLauncherRuntime("this build's javatools", javatools.getFirst(), javatools);
        final var modulePath = new ArrayList<>(modules);
        modulePath.add(output);

        final var service = new Service();
        final var marker = new URLClassLoader("direct-run-marker", new URL[0], getClass().getClassLoader());
        final var thread = Thread.currentThread();
        final var previous = thread.getContextClassLoader();
        thread.setContextClassLoader(marker);
        try {
            assertEquals(0, service.executeCompile(runtime, new DirectCompileRequest(dir.toFile(), output, null,
                modules, List.of(source), true, false, false, false, false, false, null, null), LOGGER));
            assertEquals(0, service.executeRun(runtime, new DirectRunRequest(dir.toFile(), modulePath, false, false,
                false, "Threads", "run", List.of(), List.of("greeting=hi=there")), LOGGER));
        } finally {
            thread.setContextClassLoader(previous);
        }

        awaitNoThreads(WORKER, marker, "the run's worker threads outlived the run");
        awaitNoThreads(TIMER, marker, "the run's timer thread outlived the run");
        service.close();
    }

    private static List<File> resourceFiles(final String name) throws URISyntaxException, IOException {
        final URL url = DirectRuntimeThreadsTest.class.getResource('/' + name);
        assertNotNull(url, () -> "the build puts " + name + " in the test resources");
        try (Stream<Path> files = Files.list(Path.of(url.toURI()))) {
            final var list = files.sorted().map(Path::toFile).toList();
            assertFalse(list.isEmpty(), () -> name + " is empty");
            return list;
        }
    }

    private static List<Thread> threads(final String namePrefix, final ClassLoader marker) {
        return Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.getName().startsWith(namePrefix) && thread.getContextClassLoader() == marker)
            .toList();
    }

    private static void awaitNoThreads(final String namePrefix, final ClassLoader marker, final String message)
            throws InterruptedException {
        final long deadline = System.nanoTime() + SECONDS.toNanos(LIMIT_SECONDS);
        for (var left = threads(namePrefix, marker); !left.isEmpty(); left = threads(namePrefix, marker)) {
            assertTrue(System.nanoTime() < deadline, () -> message + ": " + names(namePrefix, marker));
            left.getFirst().join(100);
        }
    }

    private static List<String> names(final String namePrefix, final ClassLoader marker) {
        return threads(namePrefix, marker).stream().map(Thread::getName).toList();
    }

    private static final class Service extends DirectRuntimeBuildService {
        @Override
        public BuildServiceParameters.None getParameters() {
            return null;
        }
    }
}
