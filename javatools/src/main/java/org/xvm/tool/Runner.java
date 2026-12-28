package org.xvm.tool;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;

import java.util.stream.Collectors;

import org.jetbrains.annotations.NotNull;

import org.xvm.api.Connector;
import org.xvm.api.DebuggerProvider;
import org.xvm.api.InterpreterConnector;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.FileStructure;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.JitConnector;

import org.xvm.tool.LauncherOptions.CompilerOptions;
import org.xvm.tool.LauncherOptions.RunnerOptions;

import org.xvm.util.Handy;

import static java.util.Objects.requireNonNull;

import static org.xvm.tool.ModuleInfo.isExplicitCompiledFile;
import static org.xvm.tool.ModuleInfo.isExplicitEcstasyFile;
import static org.xvm.util.Handy.checkReadable;
import static org.xvm.util.Handy.isPathed;
import static org.xvm.util.Handy.quoted;
import static org.xvm.util.Severity.ERROR;
import static org.xvm.util.Severity.FATAL;
import static org.xvm.util.Severity.INFO;
import static org.xvm.util.Severity.WARNING;

/**
 * The "execute" command:
 *
 * <p>{@code java org.xvm.tool.Runner [-L repo(s)] [-M method_name] app.xtc [argv]}
 *
 * <p>where the default method is "run" with no arguments.
 */
public class Runner extends Launcher<RunnerOptions> {

    /**
     * The option of {@code --debug} that names the jar of the debugger provider.
     */
    private static final String AGENT = "agent=";

    /**
     * The debugging of the program that {@code --debug} asked for, while the program runs.
     */
    private DebuggerProvider.Session m_debug;

    /**
     * Runner constructor for programmatic use.
     *
     * @param options     pre-configured runner options
     * @param console     representation of the terminal within which this command is run, or null
     * @param errs        the ErrorListener to receive errors
     */
    public Runner(RunnerOptions options, Console console, @NotNull ErrorListener errs) {
        super(options, console, errs);
    }

    /**
     * Entry point from the OS. Delegates to Launcher.
     *
     * @param asArg command line arguments
     */
    static void main(String[] asArg) {
        Launcher.main(insertCommand(CMD_RUN, asArg));
    }

    // TODO: Also support process calls with an overriding options object as parameter.
    @Override
    protected int process() {
        // repository setup
        var opts = options();
        var repo = configureLibraryRepo(opts.getModulePath());
        checkErrors("repository setup");

        if (opts.showVersion()) {
            showSystemVersion(repo);
        }

        var optFileSpec = opts.getTarget();
        if (optFileSpec.isEmpty()) {
            if (opts.showVersion()) {
                return 0;
            }
            displayHelp();
            return 1;
        }

        File            fileSpec  = optFileSpec.get();
        String          filePath  = fileSpec.getPath();
        File            fileBin   = null;
        boolean         binExists = false;
        ModuleStructure module    = null;
        String          binLocDesc;

        if (isExplicitCompiledFile(filePath) && fileSpec.exists() &&
                (opts.isCompileDisabled() || isPathed(filePath))) {
            // the caller has explicitly specified the exact .xtc file and/or
            fileBin    = fileSpec;
            binExists  = true;
            binLocDesc = "the specified target " + filePath;
        } else if (!isPathed(filePath) && !isExplicitEcstasyFile(filePath) &&
                (module = repo.loadModule(filePath)) != null) {
            // use the module we found in the repo
            binLocDesc = "the repository";
        } else {
            var        outFile = opts.getOutputFile();
            ModuleInfo info;
            try {
                info = new ModuleInfo(fileSpec, opts.mayDeduceLocations(), outFile.orElse(null));
            } catch (RuntimeException e) {
                log(ERROR, e, "Failed to identify the module for: {}", fileSpec);
                return checkErrors("module identification");
            }
            checkErrors("module identification");

            // a test module in its project's test source directory, as "xtc init" makes one,
            // imports the project's modules: they load from the project's binary directory, and the
            // compiler compiles them with it, as "xtc build" does; when one of them changed, it
            // compiles again
            List<File> modulePath = requireNonNull(info).withProjectBinaries(opts.getModulePath());
            if (!modulePath.equals(opts.getModulePath())) {
                repo = configureLibraryRepo(modulePath);
            }
            boolean fProjectChanged = !opts.isCompileDisabled() && info.isProjectChanged();

            fileBin   = info.getBinaryFile();
            binExists = fileBin != null && fileBin.exists();

            boolean fCompile = fProjectChanged;
            if (!binExists) {
                String qualName = info.getQualifiedModuleName();
                module = repo.loadModule(qualName);
                if (module == null) {
                    File fileSrc = info.getSourceFile();
                    if (fileSrc != null && fileSrc.exists() && !opts.isCompileDisabled()) {
                        log(INFO, "The compiled module {} is missing; attempting to compile it from {} ...",
                                quoted(info.getQualifiedModuleName()), info.getSourceFile());
                        fCompile = true;
                    } else {
                        var possibles = resolvePossibleTargets(qualName, repo);
                        if (possibles.isEmpty()) {
                            log(ERROR, "Failed to locate the module for: {}", fileSpec);
                        } else {
                            var suggestions = possibles.stream()
                                    .map(Handy::quoted)
                                    .collect(Collectors.joining(", "));
                            log(ERROR, "Unable to locate the module for {}; did you mean {}?",
                                    fileSpec, suggestions);
                        }
                    }
                } else {
                    binExists = true;
                }
            }

            if (binExists && !opts.isCompileDisabled() && info.getSourceFile() != null
                    && info.getSourceFile().exists() && !info.isUpToDate()) {
                log(INFO, "The compiled module {} is out-of-date; recompiling ...",
                        quoted(info.getQualifiedModuleName()));
                fCompile = true;
            }
            checkErrors("module location");

            if (fCompile) {
                // Build CompilerOptions programmatically using fluent API
                // TODO: NOTE that we can only forward compiler options from the runner command line, i.e.
                //   options shared by both. This means that we put deduce and verbose in there, but if the
                //   old compile was done with e.g. strict, we have no way to pass that, even though that would
                //   be consistent. This feels a bit brittle.
                var builder = CompilerOptions.builder()
                        .addInputFile(fileSpec)
                        .addModulePath(opts.getModulePath())
                        .enableDeduction(opts.mayDeduceLocations())
                        .enableVerbose(opts.isVerbose());
                outFile.ifPresent(builder::setOutputLocation);

                int exitCode = new Compiler(builder.build(), m_console, m_errors).run();
                if (exitCode != 0) {
                    log(ERROR, "Runner invoked compilation failed with exit code {}", exitCode);
                    return checkErrors("compilation");
                }
                info      = new ModuleInfo(fileSpec, opts.mayDeduceLocations(), outFile.orElse(null));
                fileBin   = info.getBinaryFile();
                binExists = fileBin != null && fileBin.exists();
                repo      = configureLibraryRepo(info.withProjectBinaries(opts.getModulePath()));
                module    = repo.loadModule(info.getQualifiedModuleName());
            }

            binLocDesc = info.getBinaryFile().getPath();
        }

        // check if the compiled module file name was specified
        if (module == null && binExists) {
            if (checkReadable(fileBin)) {
                try {
                    var struct = new FileStructure(fileBin);
                    module = struct.getModule();
                } catch (IOException e) {
                    log(FATAL, e, "I/O exception reading module file: {}", fileBin);
                    return 1;  // Unreachable - log(FATAL) throws
                }
            }
        }

        if (module == null) {
            log(ERROR, "Missing module for {}", fileSpec);
            return checkErrors("module loading");
        }

        try {
            repo.storeModule(module);
        } catch (IOException e) {
            log(FATAL, e, "I/O exception storing module file: {}", fileSpec);
            return 1;  // Unreachable - log(FATAL) throws
        }
        checkErrors("module storage");

        String sName = requireNonNull(module).getName();
        if (sName.equals(module.getSimpleName())) {
            // quote the "simpleName" to visually differentiate it (there is no qualified name)
            sName = quoted(sName);
        }

        log(INFO, "Executing {} from {}", sName, binLocDesc);

        var debug = opts.getDebug();
        return debug.isPresent()
                ? debug(debug.get(), repo, module, sName)
                : execute(repo, module, sName);
    }

    /**
     * Run the program's method, which the options name, in a new connector.
     *
     * @param repo    the repository of the program's modules
     * @param module  the program's module
     * @param sName   the program's name, for messages
     *
     * @return the program's exit code
     */
    private int execute(ModuleRepository repo, ModuleStructure module, String sName) {
        var       opts      = options();
        Connector connector = createConnector(repo, module);

        ConstantPool pool = connector.getConstantPool();
        try (var _ = ConstantPool.withPool(pool)) {
            var sMethod    = opts.getMethodName();
            var setMethods = connector.findMethods(sMethod);
            if (setMethods.size() != 1) {
                log(ERROR, "{} method {} in module {}",
                        setMethods.isEmpty() ? "Missing" : "Ambiguous", quoted(sMethod), sName);
                return checkErrors("method lookup");
            }

            var args             = opts.getMethodArgs();
            var method           = setMethods.iterator().next();
            var typeStrings      = pool.ensureArrayType(pool.typeString());
            int validationResult = validateMethodArgs(sMethod, method, args, typeStrings);
            if (validationResult != 0) {
                return checkErrors("method argument validation");
            }
            connector.invoke0(method, args);
            return connector.join();
        } catch (InterruptedException e) {
            log(WARNING, e, "Interrupted while waiting for method {}", quoted(sName));
            return 1;
        } catch (LauncherException e) {
            throw e;
        } catch (Exception e) {
            e.printStackTrace(System.err);
            log(FATAL, e, "Unhandled exception");
            return 1;  // Unreachable - log(FATAL) throws
        }
    }

    /**
     * Run the program under a debugger outside it, as {@code --debug} asks, with a debugger
     * provider: the one in the jar that the option's {@code agent=<jar>} names, or else one on the
     * class path, such as javatools' own {@link org.xvm.runtime.debug.DebugAgent}. The debugger is
     * installed in the program's runtime when its connector is made, before the program starts,
     * and the jar is closed once the debugging has ended.
     *
     * @param options  the options of {@code --debug}
     * @param repo     the repository of the program's modules
     * @param module   the program's module
     * @param sName    the program's name, for messages
     *
     * @return the program's exit code, or the errors' if the debugging cannot start
     */
    private int debug(String options, ModuleRepository repo, ModuleStructure module, String sName) {
        if (options().isJit()) {
            return debugFailure("--debug is not supported with --jit");
        }
        var parts = Arrays.stream(options.split(","))
                .collect(Collectors.partitioningBy(part -> part.startsWith(AGENT)));
        var agent = parts.get(true).stream().findFirst().map(part -> new File(part.substring(AGENT.length())));
        if (agent.isPresent() && !agent.get().isFile()) {
            return debugFailure("--debug names an agent {} that is not a file", quoted(agent.get()));
        }

        ClassLoader    classes = getClass().getClassLoader();
        URLClassLoader jar;
        try {
            jar = agent.isPresent() ? new URLClassLoader(new URL[] {agent.get().toURI().toURL()}, classes) : null;
        } catch (MalformedURLException e) {
            return debugFailure("--debug names an agent {} that cannot be loaded: {}", quoted(agent.get()),
                    e.getMessage());
        }
        try {
            Set<String> named;
            try {
                named = jar == null ? Set.of() : providerNames(jar);
            } catch (IOException e) {
                return debugFailure("--debug names an agent {} that cannot be read: {}", quoted(agent.get()),
                        e.getMessage());
            }
            var provider = provider(named, jar == null ? classes : jar);
            if (provider.isEmpty()) {
                return debugFailure("--debug needs a debugger provider; name its jar with agent=<jar>, or put it on" +
                        " the class path");
            }
            DebuggerProvider.Session session;
            try {
                session = provider.get().start(String.join(",", parts.get(false)), repo, module);
            } catch (IOException | IllegalArgumentException e) {
                return debugFailure("The debugger could not start: {}", e.getMessage());
            }
            return execute(session, repo, module, sName);
        } finally {
            if (jar != null) {
                closeAgent(jar, agent.get());
            }
        }
    }

    /**
     * @return the debugger provider to use: the first that the agent jar's own service file names,
     *         as the class path's providers come first, javatools' own among them, or else the
     *         first there is. It is chosen by its name: its class may come from a class loader
     *         above the jar's, so where it was loaded from does not tell
     */
    private static Optional<DebuggerProvider> provider(Set<String> named, ClassLoader loader) {
        var providers = ServiceLoader.load(DebuggerProvider.class, loader).stream().toList();
        return providers.stream().filter(found -> named.contains(found.type().getName()))
                .findFirst().or(() -> providers.stream().findFirst()).map(ServiceLoader.Provider::get);
    }

    /**
     * Run the program with the debugging session's debugger, and end the session with it.
     *
     * @return the program's exit code
     */
    private int execute(DebuggerProvider.Session session, ModuleRepository repo, ModuleStructure module,
                        String sName) {
        try (session) {
            m_debug = session;
            int code = execute(repo, module, sName);
            session.ended(code);
            return code;
        } finally {
            m_debug = null;
        }
    }

    /**
     * Report why the debugging cannot start.
     *
     * @return the errors' exit code
     */
    private int debugFailure(String template, Object... params) {
        log(ERROR, template, params);
        return checkErrors("debugger start");
    }

    /**
     * Close the agent's jar once the debugging has ended; a failure to close it is only a warning.
     */
    private void closeAgent(URLClassLoader jar, File agent) {
        try {
            jar.close();
        } catch (IOException e) {
            log(WARNING, e, "The agent {} could not be closed", quoted(agent));
        }
    }

    /**
     * @return the debugger providers that the agent jar's own service file names, read as
     *         {@code ServiceLoader} reads it: a class name on each line, after which {@code #}
     *         starts a comment
     */
    private static Set<String> providerNames(URLClassLoader jar) throws IOException {
        var names = new LinkedHashSet<String>();
        var files = jar.findResources("META-INF/services/" + DebuggerProvider.class.getName());
        while (files.hasMoreElements()) {
            var connection = files.nextElement().openConnection();
            // the shared cache would keep the jar open after its loader is closed
            connection.setUseCaches(false);
            try (var in = connection.getInputStream()) {
                new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                        .map(line -> line.replaceFirst("#.*", "").strip())
                        .filter(name -> !name.isEmpty())
                        .forEach(names::add);
            }
        }
        return names;
    }

    /**
     * Validate that the method arguments are compatible with the method signature.
     *
     * @return 0 if validation passed, 1 if errors were logged
     */
    private int validateMethodArgs(String          sMethod,
                                   MethodStructure method,
                                   List<String>    asArg,
                                   TypeConstant    typeStrings) {
        int requiredCount = method.getRequiredParamCount();
        int totalCount    = method.getParamCount();

        // Only methods with 0 or 1 required parameters are supported
        if (requiredCount > 1) {
            log(ERROR, "Unsupported method arguments {}",
                    quoted(method.getIdentityConstant().getSignature().getValueString()));
            return 1;
        }

        // Warn if args provided but method takes no parameters
        if (!asArg.isEmpty() && totalCount == 0) {
            log(WARNING, "Method {} does not take any parameters; ignoring the specified arguments",
                    quoted(sMethod));
        }

        // Validate parameter type when args will be passed:
        // - required param exists (requiredCount == 1), or
        // - args provided and method can accept them
        boolean willPassArgs = requiredCount > 0 || (!asArg.isEmpty() && totalCount > 0);
        if (willPassArgs) {
            var typeArg = method.getParam(0).getType();
            if (!typeStrings.isA(typeArg)) {
                log(ERROR, "Unsupported argument type {} for method {}",
                        quoted(typeArg.getValueString()), quoted(sMethod));
                return 1;
            }
        }
        return 0;
    }

    /**
     * Find module names that could match an unqualified name.
     * For example, if the user types "MyApp", this finds "MyApp.example.com", "MyApp.other", etc.
     */
    private static Set<String> resolvePossibleTargets(String qualName, ModuleRepository repo) {
        if (qualName.indexOf('.') >= 0) {
            return Set.of();
        }
        return repo.getModuleNames().stream()
                .filter(name -> name.startsWith(qualName + '.'))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    public String desc() {
        return """
            Ecstasy runner:

                Executes an Ecstasy module, compiling it first if necessary.

                Also supports:
                    <filename>, <filename>.x, or <filename>.xtc""";
    }

    // ----- connector creation --------------------------------------------------------------------

    /**
     * Create the {@link Connector} to use to execute the module.
     * Subclasses (like TestRunner) can override to customize connector setup.
     *
     * @param repo   the module repository
     * @param module the module to execute
     * @return the configured Connector ready for method invocation
     */
    protected Connector createConnector(ModuleRepository repo, ModuleStructure module) {
        RunnerOptions opts = options();

        Connector connector = createBaseConnector(repo, opts.isJit());
        connector.loadModule(module.getName());
        connector.start(opts.getInjections());
        return connector;
    }

    /**
     * Create the base Connector instance (with or without JIT).
     * Helper method for subclasses that need to customize connector setup. An interpreted one
     * gets the debugger that {@code --debug} started, before the program starts.
     *
     * @param repo  the module repository
     * @param isJit true to use JIT connector, false for interpreted
     * @return a new Connector (not yet started)
     */
    protected Connector createBaseConnector(ModuleRepository repo, boolean isJit) {
        if (isJit) {
            return new JitConnector(repo);
        }
        var connector = new InterpreterConnector(repo);
        var debug     = m_debug;
        if (debug != null) {
            connector.setDebugger(debug.debugger());
        }
        return connector;
    }

    @Override
    protected void validateOptions() {
        // Validate the -L path of file(s)/dir(s)
        validateModulePath();
    }
}
