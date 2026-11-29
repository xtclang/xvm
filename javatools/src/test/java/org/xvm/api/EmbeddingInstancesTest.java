package org.xvm.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;

import java.net.URISyntaxException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;

import org.xvm.testing.Await;

/**
 * Two EmbeddingSupport instances in one JVM, each over its own copy of the built libraries, one of
 * the copies changed, compile at the same time without seeing each other: each compiles what its
 * own libraries allow, refuses what only the other's allow, and compiles to the same bytes as it
 * does alone. The change replaces {@code json.xtclang.org} in one copy with a module of that name
 * that has another API.
 */
class EmbeddingInstancesTest {
    private static final String CHANGED_JSON = """
            module json.xtclang.org {
                String marker() = "changed";
            }
            """;

    /**
     * Compiles against the built json, and not against the changed one, which has no Printer.
     */
    private static final String PRINTS = """
            module Prints {
                package json import json.xtclang.org;

                String run() = json.Printer.DEFAULT.render("text");
            }
            """;

    /**
     * Compiles against the changed json, and not against the built one, which has no marker.
     */
    private static final String MARKS = """
            module Marks {
                package json import json.xtclang.org;

                String run() = json.marker();
            }
            """;

    private static final int ROUNDS = 6;

    @TempDir
    Path work;

    @Test
    void instancesWithDifferentCoreRepositoriesCompileAtTheSameTimeWithoutInterfering() throws Exception {
        var built    = modules();
        var original = copy(built, work.resolve("original"));
        var changed  = copy(built, work.resolve("changed"));
        try (var builder = new EmbeddingSupport(new DirRepository(built, true))) {
            var errs = new ErrorList(25);
            var json = builder.compile(CHANGED_JSON, null, errs);
            assertNotNull(json, errs::toString);
            json.getFileStructure().writeTo(changed.resolve("json.xtc").toFile());
        }

        try (var first  = new EmbeddingSupport(new DirRepository(original.toFile(), true));
             var second = new EmbeddingSupport(new DirRepository(changed.toFile(), true))) {
            // alone: each instance compiles what its own libraries allow, and refuses the other's
            byte[] prints = compiled(first, "Prints", PRINTS);
            byte[] marks  = compiled(second, "Marks", MARKS);
            assertFalse(compiles(first, "Marks", MARKS));
            assertFalse(compiles(second, "Prints", PRINTS));

            // together: the same, round after round, each round started on both threads at once
            var start = new CyclicBarrier(2);
            try (var threads = Executors.newFixedThreadPool(2)) {
                var tasks = List.<Callable<Void>>of(
                        () -> rounds(start, first, "Prints", PRINTS, prints, "Marks", MARKS),
                        () -> rounds(start, second, "Marks", MARKS, marks, "Prints", PRINTS));
                var futures = new ArrayList<Future<Void>>();
                tasks.forEach(task -> futures.add(threads.submit(task)));
                for (var future : futures) {
                    Await.get(future, "an instance's compiles");
                }
            }
        }
    }

    /**
     * Compile, round after round, a module that the instance's libraries allow, which must give the
     * same bytes as alone, and one that only the other instance's allow, which must fail.
     */
    private static Void rounds(CyclicBarrier start, EmbeddingSupport support, String name, String source,
                        byte[] expected, String otherName, String otherSource) throws Exception {
        for (int round = 0; round < ROUNDS; ++round) {
            Await.await(start, "the other instance's round");
            assertArrayEquals(expected, compiled(support, name, source), name + " in round " + round);
            assertFalse(compiles(support, otherName, otherSource), otherName + " in round " + round);
        }
        return null;
    }

    private static byte[] compiled(EmbeddingSupport support, String name, String source) throws IOException {
        var errs   = new ErrorList(25);
        var module = support.compile(source, null, errs);
        assertNotNull(module, () -> name + ": " + errs);
        var out = new ByteArrayOutputStream();
        module.getFileStructure().writeTo(out);
        return out.toByteArray();
    }

    private static boolean compiles(EmbeddingSupport support, String name, String source) {
        var errs   = new ErrorList(25);
        var module = support.compile(source, null, errs);
        assertEquals(module != null, !errs.hasSeriousErrors(), () -> name + ": " + errs);
        return module != null;
    }

    @Test
    void aClosedInstanceRefusesToCompileAndTheDefaultCannotBeClosed() throws URISyntaxException {
        var support = new EmbeddingSupport(new DirRepository(modules(), true));
        support.close();
        support.close();
        assertTrue(support.isClosed());
        assertThrows(IllegalStateException.class, () -> support.compile(PRINTS, null, new ErrorList(25)));
        assertThrows(IllegalStateException.class, support::ensureConnector);
        assertThrows(UnsupportedOperationException.class, () -> EmbeddingSupport.instance().close());
    }

    @Test
    void anInstanceForAModulePathCompilesAsOneForItsRepository() throws URISyntaxException, IOException {
        try (var forPath = EmbeddingSupport.forModulePath(List.of(modules()))) {
            assertTrue(compiled(forPath, "Prints", PRINTS).length > 0);
            assertThrows(IllegalStateException.class, () -> forPath.configure(new DirRepository(work.toFile(), true), null));
        }
        assertThrows(IllegalArgumentException.class, () -> EmbeddingSupport.forModulePath(List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> EmbeddingSupport.forModulePath(List.of(new File(modules(), "missing"))));
    }

    private static File modules() throws URISyntaxException {
        var modules = EmbeddingInstancesTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
        return new File(modules.toURI());
    }

    private static Path copy(File from, Path to) throws IOException {
        Files.createDirectories(to);
        try (Stream<Path> files = Files.list(from.toPath())) {
            files.forEach(file -> {
                try {
                    Files.copy(file, to.resolve(file.getFileName()));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
        return to;
    }
}
