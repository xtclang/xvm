package org.xvm.asm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.File;

import java.net.URL;

import org.junit.jupiter.api.Test;

import org.xvm.AssertionStatusLoader;

/**
 * A {@link FileRepository} loads a module by name and version whether or not the JVM runs with
 * assertions: an assert must never do the work that the code depends on.
 */
class FileRepositoryAssertionStatusTest {
    @Test
    void aFreshRepositoryLoadsAVersionedModuleWithAndWithoutAssertions() throws Exception {
        URL resource = FileRepositoryAssertionStatusTest.class.getResource(
                "/xdk-modules/runnerClient.xtc");
        assertNotNull(resource, "the build puts the compiled XDK modules in the test resources");

        File            file    = new File(resource.toURI());
        ModuleStructure module  = new FileStructure(file).getModule();
        Version         version = module.getVersion();
        assertNotNull(version, "the build stamps the XDK modules with a version");

        String sModule = module.getName();
        assertEquals(sModule, loadModule(file, sModule, version.toString(), true));
        assertEquals(sModule, loadModule(file, sModule, version.toString(), false));
    }

    /**
     * Load the module by name and version from a new FileRepository over the file, in an
     * {@link AssertionStatusLoader} with the specified assertion status.
     *
     * @return the name of the module that the repository loaded, or null if it loaded none
     */
    private static String loadModule(File file, String sModule, String sVersion,
                                     boolean fAssertions) throws Exception {
        try (var loader = new AssertionStatusLoader(fAssertions)) {
            Class<?> clzRepo    = Class.forName(FileRepository.class.getName(), true, loader);
            Class<?> clzVersion = Class.forName(Version.class.getName(), true, loader);
            Class<?> clzErrs    = Class.forName(ErrorListener.class.getName(), true, loader);
            assertEquals(fAssertions, clzRepo.desiredAssertionStatus());

            // the loader's own listener, as the repository it loads takes no other
            Object repo = clzRepo.getConstructor(File.class, boolean.class, clzErrs)
                    .newInstance(file, true, clzErrs.getField("STDERR").get(null));
            Object version = clzVersion.getConstructor(String.class).newInstance(sVersion);
            Object module = clzRepo.getMethod("loadModule", String.class, clzVersion, boolean.class)
                    .invoke(repo, sModule, version, false);
            return module == null
                    ? null
                    : (String) module.getClass().getMethod("getName").invoke(module);
        }
    }
}
