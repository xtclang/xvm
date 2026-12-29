package org.xvm.api;

import java.io.File;

import java.net.URISyntaxException;
import java.net.URL;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ModuleRepository;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The compiled XDK modules, which the build puts in the test resources ({@code testXtcModules} in
 * javatools/build.gradle.kts), for the tests that compile and run modules.
 */
public final class XdkModules {
    /**
     * The ErrorListener of a test's module repositories, whose module files the build or the test
     * writes: a file that one of them cannot read fails the test. An unusable cache setting, which
     * is the developer's own, does not.
     */
    public static final ErrorListener FAIL_ON_UNREADABLE =
            err -> {
                if (!err.getCode().equals(ModuleRepository.UNUSABLE_CACHE_SETTING)) {
                    fail(err.toString());
                }
            };

    private XdkModules() {
    }

    /**
     * @return the directory of the compiled XDK modules
     */
    public static File directory() {
        URL modules = XdkModules.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
        try {
            return new File(modules.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @return a read-only repository of the compiled XDK modules
     */
    public static ModuleRepository repository() {
        return new DirRepository(directory(), true, FAIL_ON_UNREADABLE);
    }
}
