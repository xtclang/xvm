package org.xtclang.plugin.runtime;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbeddedRuntimeCleanupTest {
    @Test
    void aClassThatIsNoCompilerClosesTheNewLoader() {
        final var loader = new TrackingLoader(false, false);
        assertThrows(ClassCastException.class, () -> EmbeddedRuntimeBuildService.loadCompileRuntimeEntry(loader, new PrivateCopies()));
        assertTrue(loader.closed);
    }

    @Test
    void linkageFailureClosesTheNewLoaderAndPreservesCloseFailure() {
        final var loader = new TrackingLoader(true, true);
        final var failure = assertThrows(LinkageError.class,
            () -> EmbeddedRuntimeBuildService.loadCompileRuntimeEntry(loader, new PrivateCopies()));
        assertTrue(loader.closed);
        assertEquals(1, failure.getSuppressed().length);
        assertSame(loader.closeFailure, failure.getSuppressed()[0]);
    }

    @Test
    void oneCloseFailureDoesNotPreventOtherLoadersFromClosing() {
        final var first = new TrackingLoader(false, true);
        final var second = new TrackingLoader(false, true);
        final var third = new TrackingLoader(false, false);
        final var entries = List.of(entry(first), entry(second), entry(third));

        final var failure = assertThrows(GradleException.class, () -> EmbeddedRuntimeBuildService.closeEntries(entries));
        assertTrue(first.closed);
        assertTrue(second.closed);
        assertTrue(third.closed);
        assertSame(first.closeFailure, failure.getCause());
        assertEquals(1, failure.getSuppressed().length);
        assertSame(second.closeFailure, failure.getSuppressed()[0].getCause());
    }

    private static EmbeddedRuntimeBuildService.CompileRuntimeEntry entry(final TrackingLoader loader) {
        return new EmbeddedRuntimeBuildService.CompileRuntimeEntry(loader, new IdleCompiler(), new AtomicInteger());
    }

    private static final class IdleCompiler implements EmbeddedCompiler {
        @Override
        public List<String> compile(final EmbeddedCompileRequest request, final Logger logger) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
        }
    }

    private static final class TrackingLoader extends URLClassLoader {
        private final boolean failLoading;
        private final boolean failClosing;
        private final IOException closeFailure = new IOException("close failed");
        private boolean closed;

        private TrackingLoader(final boolean failLoading, final boolean failClosing) {
            super(new URL[0]);
            this.failLoading = failLoading;
            this.failClosing = failClosing;
        }

        @Override
        public Class<?> loadClass(final String name) {
            if (failLoading) {
                throw new LinkageError("compiler linkage failed");
            }
            return String.class; // a loaded class that is no EmbeddedCompiler
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
            if (failClosing) {
                throw closeFailure;
            }
        }
    }
}
