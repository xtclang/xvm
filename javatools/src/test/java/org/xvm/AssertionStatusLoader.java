package org.xvm;

import java.io.File;
import java.io.UncheckedIOException;

import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;

import java.nio.file.Path;

import java.util.Arrays;

/**
 * A class loader of its own over the test's class path, which holds javatools' classes and
 * everything they need, in which every class takes the specified assertion status, whatever the
 * test JVM's options are. A test loads the code under test through two of these, one with
 * assertions and one without, to show that assertions don't change what the code does.
 */
public final class AssertionStatusLoader
        extends URLClassLoader {
    /**
     * Construct a loader whose classes all take the specified assertion status.
     *
     * @param fAssertions  true to enable assertions in every class that this loader loads
     */
    public AssertionStatusLoader(boolean fAssertions) {
        super(classPath(), ClassLoader.getPlatformClassLoader());

        // set before any class loads, since a class takes its assertion status when it loads
        clearAssertionStatus();
        setDefaultAssertionStatus(fAssertions);
    }

    /**
     * @return the test's class path
     */
    private static URL[] classPath() {
        return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(AssertionStatusLoader::toUrl)
                .toArray(URL[]::new);
    }

    private static URL toUrl(String path) {
        try {
            return Path.of(path).toUri().toURL();
        } catch (MalformedURLException e) {
            throw new UncheckedIOException(e);
        }
    }
}
