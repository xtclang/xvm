package org.xvm.tool;

import java.io.File;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import org.xvm.api.Connector;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.tool.LauncherOptions.RunnerOptions;
import org.xvm.tool.LauncherOptions.TestRunnerOptions;

/**
 * The "xtc test" command - runs tests in an Ecstasy module using the xunit engine.
 *
 * <p>Usage:
 * <pre>
 *   xtc test [-L repo(s)] module.xtc
 * </pre>
 *
 * <p>The TestRunner extends Runner but loads the xunit_engine module and injects the
 * test module information, allowing the xunit framework to discover and run tests.
 */
public class TestRunner extends Runner {

    /**
     * The XUnit engine module name.
     */
    public static final String XUNIT_MODULE = "xunit_engine.xtclang.org";

    /**
     * The name of the XUnit injectable key used to specify the test module name.
     */
    public static final String XUNIT_MODULE_ARG = "xvm.xunit.testModule";

    /**
     * The name of the XUnit injectable key used to specify the test module version.
     */
    public static final String XUNIT_MODULE_VERSION_ARG = "xvm.xunit.testModuleVersion";

    /**
     * The name of the XUnit injectable key used to specify specific test classes to run.
     */
    public static final String XUNIT_TEST_CLASSES_ARG = "xvm.xunit.discovery.testClass";

    /**
     * The name of the XUnit injectable key used to specify specific test groups to run.
     */
    public static final String XUNIT_TEST_GROUPS_ARG = "xvm.xunit.discovery.testGroup";

    /**
     * The name of the XUnit injectable key used to specify specific test packages to run.
     */
    public static final String XUNIT_TEST_PACKAGES_ARG = "xvm.xunit.discovery.testPackage";

    /**
     * The name of the XUnit injectable key used to specify specific test methods to run.
     */
    public static final String XUNIT_TEST_METHODS_ARG = "xvm.xunit.discovery.test";

    /**
     * The name of the XUnit injectable key used to specify the XUnit output directory.
     */
    public static final String XUNIT_TEST_OUTPUT_DIR = "xvm.xunit.outputDir";

    /**
     * Entry point from the OS.
     *
     * @param args command line arguments
     */
    static void main(final String[] args) {
        Launcher.main(insertCommand(CMD_TEST, args));
    }

    /**
     * TestRunner constructor for programmatic invocation.
     *
     * @param options     the runner options (RunnerOptions or TestRunnerOptions)
     * @param console     representation of the terminal within which this command is run
     * @param errs        the ErrorListener to receive errors
     */
    public TestRunner(final TestRunnerOptions options, final Console console, final @NotNull ErrorListener errs) {
        super(options, console, errs);
    }

    @Override
    protected Connector createConnector(final ModuleRepository repo, final ModuleStructure module) {
        // Create connector with optional JIT
        final RunnerOptions options = options();
        final Connector connector = createBaseConnector(repo, options.isJit());

        // Load the xunit engine module (it will load the test module as a dependency)
        connector.loadModule(XUNIT_MODULE);

        final var injections = new LinkedHashMap<>(options.getInjections());

        // the XUnit build and output directory must be relative paths to the current directory
        Path wd = new File("").getAbsoluteFile().toPath();
        options.optionValue(LauncherOptions.OPTION_XUNIT_OUT).map(File::new).ifPresent(dir -> {
                    injections.put(XUNIT_TEST_OUTPUT_DIR,
                            List.of(wd.relativize(dir.getAbsoluteFile().toPath()).toString()));
                });

        // Inject the test module information so xunit can discover and run tests
        connector.start(injections(module, injections));
        return connector;
    }

    /**
     * Create the injections of a run of xunit's engine.
     *
     * @param module      the module whose tests to run
     * @param injections  the run's own injections, by name
     *
     * @return an immutable map of the run's own injections and those that name the module
     */
    public static Map<String, List<String>> injections(final ModuleStructure module, final Map<String, List<String>> injections) {
        final var all     = new LinkedHashMap<>(injections);
        final var version = module.getVersionString();
        all.put(XUNIT_MODULE_ARG, List.of(module.getName()));
        all.put(XUNIT_MODULE_VERSION_ARG, version == null ? List.of() : List.of(version));
        return Map.copyOf(all);
    }

    @Override
    public String desc() {
        return """
            Ecstasy test runner:

                Executes the tests in an Ecstasy module using the xunit framework,
                compiling the module first if necessary.

                Also supports:
                    <filename>, <filename>.x, or <filename>.xtc""";
    }
}
