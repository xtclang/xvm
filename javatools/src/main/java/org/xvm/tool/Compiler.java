package org.xvm.tool;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;

import java.text.Normalizer;

import java.time.Instant;
import java.time.format.DateTimeParseException;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jetbrains.annotations.NotNull;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Constants;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.FileStructure;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.Version;

import org.xvm.asm.constants.ModuleConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.compiler.Token.Id;

import org.xvm.tool.LauncherOptions.CompilerOptions;
import org.xvm.tool.ModuleInfo.Node;

import org.xvm.util.Severity;

import static org.xvm.asm.ErrorListener.NOWHERE;

import static org.xvm.compiler.Compiler.MODULE_MISSING;
import static org.xvm.tool.ModuleInfo.isExplicitCompiledFile;
import static org.xvm.util.Handy.parentOf;
import static org.xvm.util.Handy.quoted;
import static org.xvm.util.Handy.resolveFile;
import static org.xvm.util.Severity.ERROR;
import static org.xvm.util.Severity.FATAL;
import static org.xvm.util.Severity.INFO;
import static org.xvm.util.Severity.WARNING;

/**
 * This is the command-line Ecstasy compiler.
 *
 * <p>Find the root of the module containing the code in the current directory, and compile it,
 * placing the result in the default location:
 *
 * <p>{@code  xtc build}
 *
 * <p>Compile the specified module, placing the result in the default location:
 *
 * <p>{@code  xtc build ./path/to/module_name.x}
 *
 * <p>Compile the module that the specified file belongs to:
 *
 * <p>{@code  xtc build MyClass.x}
 *
 * <p>Alternatively, either of the following would work:
 *
 * <p>{@code  xtc build MyClass.xtc}
 *
 * <p>{@code  xtc build MyClass}
 *
 * <p>The location for the resulting {@code .xtc} file follows the following rules:
 * <ul>
 * <li>If the "-o" option is specified, then the corresponding location is used for the output;</li>
 * <li>If the module source file is named "MyModule.x", then the output is in the same-named file
 *     with the ".xtc" extension, such as "MyModule.xtc".</li>
 * <li>If the module is in a project directory format, then the resulting ".xtc" file is placed in
 *     the build or target directory of the project. For example, if the module file is located at
 *     "app/src/main/x/app.x", and there is a directory "app/build", then the resulting ".xtc" file
 *     is written to "app/build/app.xtc".</li>
 * </ul>
 *
 * <p>The location of additional resource files and/or directories can be specified by using the
 * {@code -r} option; for example:
 *
 * <p>{@code  xtc build -r ~/dev/prj/otherApp/build/}
 *
 * <p>The location of the resulting {@code .xtc} file can be specified by using the {@code -o}
 * option; for example:
 *
 * <p>{@code  xtc build -o ~/modules/}
 *
 * <p>The version of the resulting module can be specified by using the {@code -version} option;
 * for example:
 *
 * <p>{@code  xtc build --set-version 0.4-alpha}
 *
 * <p>In addition to built-in Ecstasy modules and modules located in the Ecstasy runtime library,
 * it is possible to provide a search path for modules that will be used by the compiler. The search
 * path can contain directories and/or ".xtc" files:
 *
 * <p>{@code  xtc build -L ~/modules/:../build/:Utils.xtc}
 *
 * <p>Other command line options:
 * <ul>
 * <li>{@code --rebuild} - force rebuild, even if the build appears to be up-to-date</li>
 * <li>{@code --qualify} - use fully qualified module names as the basis for output file names</li>
 * <li>{@code --nosrc} - (not implemented) do not include source code in the compiled module</li>
 * <li>{@code --nodbg} - (not implemented) do not include debugging information in the compiled module</li>
 * <li>{@code --nodoc} - (not implemented) do not include documentation in the compiled module</li>
 * <li>{@code --strict} - convert warnings to errors</li>
 * <li>{@code --nowarn} - suppress warnings</li>
 * <li>{@code --diagnostics json} - write the diagnostics as one JSON document on standard output,
 *     and every other message on standard error (see {@link JsonDiagnostics})</li>
 * <li>{@code -v} / {@code --verbose} - provide information about the work being done by the compilation process</li>
 * </ul>
 */
public class Compiler extends Launcher<CompilerOptions> {

    /**
     * Compiler constructor for programmatic use.
     *
     * @param options     pre-configured compiler options
     * @param console     representation of the terminal within which this command is run, or null
     * @param errs        the ErrorListener to receive errors
     */
    public Compiler(CompilerOptions options, Console console, @NotNull ErrorListener errs) {
        boolean fJson      = options.isJsonDiagnostics();
        Console consoleStd = console == null ? DEFAULT_CONSOLE : console;
        super(options, fJson ? errorStreamOf(consoleStd) : consoleStd, errs);
        jsonDiagnostics = fJson ? new JsonDiagnostics(consoleStd) : null;
    }

    /**
     * @return a console that prints whatever it is asked to print on the error stream of the
     *         specified one, so that standard output carries the JSON document alone
     */
    private static Console errorStreamOf(Console console) {
        return new Console() {
            @Override
            public String out(Object o) {
                return console.err(o);
            }

            @Override
            public String err(Object o) {
                return console.err(o);
            }
        };
    }

    /**
     * Run the build. With {@code --diagnostics json}, catch an abort or a failure, report it as
     * {@code Launcher.launch} would but on the error stream, write the JSON document whatever the
     * outcome, and return the exit code instead of throwing.
     */
    @Override
    public int run() {
        if (jsonDiagnostics == null) {
            return super.run();
        }

        int nResult;
        try {
            nResult = super.run();
        } catch (LauncherException e) {
            if (e.isError()) {
                m_console.log(ERROR, e.getMessage());
            }
            nResult = e.getExitCode();
        } catch (Throwable e) {
            m_console.log(ERROR, e, "Unhandled exception");
            nResult = 1;
        }
        jsonDiagnostics.write(nResult == 0);
        return nResult;
    }

    /**
     * With {@code --diagnostics json}, keep each diagnostic that the text form prints for the JSON
     * document too, formatted now, as the text form is. It is kept before the text form prints it,
     * which aborts the build on a fatal one. One whose message cannot be formatted is not in the
     * document, which {@link #run()} then writes all the same; the error listener still gets it, but
     * the text form, which formats it too, does not print it.
     */
    @Override
    void report(ErrorInfo err) {
        try {
            if (jsonDiagnostics != null && isBadEnoughToPrint(err.getSeverity())) {
                jsonDiagnostics.add(err);
            }
        } finally {
            super.report(err);
        }
    }

    /**
     * Entry point from the OS. Delegates to Launcher.
     *
     * @param args command line arguments
     */
    static void main(String[] args) {
        Launcher.main(insertCommand(CMD_BUILD, args));
    }

    /**
     * Get the input locations (source files) to compile.
     * Subclasses can override to provide dynamic sources.
     *
     * @return list of input source files
     */
    protected List<File> getInputLocations() {
        return options().getInputLocations();
    }

    @Override
    protected int process() {
        CompilerOptions opts = options();

        if (opts.showVersion()) {
            showSystemVersion(ensureLibraryRepo());
        }

        log(INFO, "Selecting compilation targets");

        List<File>       resDirs   = opts.getResourceLocations();
        File             outputLoc = opts.getOutputLocation().orElse(null);
        List<ModuleInfo> targets   = withProjectModules(selectTargets(opts.getInputLocations(),
                resDirs, outputLoc), outputLoc);

        prevModules = targets;
        // a test module's project modules link from the project's binary directory when up to date
        var path = Stream.concat(
                targets.stream().flatMap(info -> info.withProjectBinaries(List.of()).stream()),
                opts.getModulePath().stream()).distinct().toList();
        if (!path.equals(opts.getModulePath())) {
            libraryPath = path;
            repoLib     = null;
        }

        int cTargets = targets.size();
        if (cTargets == 0) {
            if (opts.showVersion()) {
                return 0;
            }
            displayHelp();
            return 1;
        }

        if (outputLoc != null) {
            outputLoc = resolveFile(outputLoc);
        }

        var infoByName = new LinkedHashMap<String, ModuleInfo>();
        // the target that each output file is for: two source files of one name in two
        // directories get one file, unless the files are named after the modules; and two names
        // that differ only in case, or in how Unicode composes a letter, are one file where the
        // file system ignores that, as macOS's and Windows' ignore case by default and macOS's
        // composition too, so they are refused on every file system
        var infoByBinary = new HashMap<String, ModuleInfo>();
        for (int i = 0; i < cTargets; ++i) {
            ModuleInfo info    = targets.get(i);
            String     sModule = info.getQualifiedModuleName();
            File       srcFile = info.getSourceFile();
            File       binFile = info.getBinaryFile();

            log(srcFile == null ? ERROR : INFO, "  [{}]={}", i,
                    srcFile == null ? "<unknown>" : srcFile.getPath());

            if (i == 1 && outputLoc != null && !outputLoc.isDirectory() &&
                    isExplicitCompiledFile(outputLoc.getName())) {
                log(ERROR, "Multiple modules are being compiled, but only one output "
                        + "module file name ({}) was specified; specify a target directory instead",
                        outputLoc);
            }
            if (srcFile == null || !srcFile.exists()) {
                log(ERROR, "Could not locate the source for the module {}", info.getFileSpec());
            }
            // TODO: Consider log(ERROR, ...) -> error(...)
            if (sModule == null) {
                log(ERROR, "Could not determine the module name for {}", info.getFileSpec());
            } else {
                infoByName.put(sModule, info);
            }
            if (binFile == null) {
                log(ERROR, "Could not determine the target location for {}; the module "
                        + "project may be missing a \"build\" or \"target\" directory",
                        info.getFileSpec());
            } else {
                ModuleInfo other   = infoByBinary.putIfAbsent(fileKey(binFile), info);
                File       srcPrev = other == null ? null : other.getSourceFile();
                File       binPrev = other == null ? null : other.getBinaryFile();
                if (srcPrev != null && srcFile != null &&
                        !srcPrev.getAbsoluteFile().equals(srcFile.getAbsoluteFile())) {
                    String target = binPrev.getName().equals(binFile.getName())
                            ? binFile.getPath()
                            : binPrev + " and " + binFile + ", which a file system may take for one file";
                    log(ERROR, "The modules of {} and {} would both be written to {}; {}compile " +
                            "them to different directories", srcPrev, srcFile, target,
                            options().isOutputFilenameQualified()
                                    ? ""
                                    : "use --qualify to name each file after its module, or ");
                }
                parentOf(binFile)
                        .filter(dir -> !dir.isDirectory() && dir.exists())
                        .ifPresent(_ -> log(ERROR,
                                "The output file {} cannot be written because its parent"
                                        + " directory cannot be created because a file already "
                                        + "exists with the same name",
                                binFile));
            }
        }
        try {
            opts.getTimestamp();
        } catch (DateTimeParseException e) {
            log(ERROR, "The --timestamp {} is neither \"now\" nor an ISO-8601 instant, such as "
                    + "2026-01-01T00:00:00Z", quoted(e.getParsedString()));
        }
        checkErrors("target selection");

        // a test module compiles again with a project module that changed, which it imports
        boolean fRebuild = opts.isForcedRebuild() || targets.stream().anyMatch(ModuleInfo::isProjectChanged);
        var     verStamp = opts.getVersion();
        log(INFO, "Output-path={}, force-rebuild={}", outputLoc, fRebuild);

        var mapTargets     = new LinkedHashMap<File, Node>();
        int cSystemModules = 0;
        for (ModuleInfo moduleInfo : targets) {
            log(INFO, "Loading and parsing sources for module: {}",
                    moduleInfo.getQualifiedModuleName());
            Node node = moduleInfo.getSourceTree(this);
            // short-circuit the compilation of any up-to-date modules
            if (fRebuild || !moduleInfo.isUpToDate()) {
                mapTargets.put(moduleInfo.getSourceFile(), node);
                if (moduleInfo.isSystemModule()) {
                    ++cSystemModules;
                }
            } else if (verStamp.isPresent() && !verStamp.get().equals(moduleInfo.getModuleVersion())) {
                // recompile is not required, but the version stamp needs to be added
                log(INFO, "Stamping version {} onto module: {}", verStamp.get(),
                        moduleInfo.getQualifiedModuleName());
                addVersion(moduleInfo, verStamp.get());
            }
        }
        checkErrors("source loading");

        if (mapTargets.isEmpty()) {
            log(INFO, "All modules are up to date; terminating compiler");
            return 0;
        }

        var allNodes = List.copyOf(mapTargets.values());
        flushAndCheckErrors(allNodes);

        // repository setup
        ensureLibraryRepo();
        checkErrors("repository setup");

        if (cSystemModules == 0) {
            log(INFO, "Pre-loading and linking system libraries");
            prelinkSystemLibraries(repoLib);
        }
        prevLibs = repoLib;
        checkErrors("system library linking");

        ModuleInfoRepository repoOutput = new ModuleInfoRepository(infoByName, false, this);
        prevOutput = repoOutput;
        checkErrors("output repository setup");

        // prepare a compiler for each parsed module before running the shared compilation phases
        log(INFO, "Creating empty modules and populating namespaces");
        var mapCompilers = resolveCompilers(allNodes, repoLib);
        log(INFO, "Resolved compilers: {}", mapCompilers);
        flushAndCheckErrors(allNodes);

        log(INFO, "Resolving names and dependencies");
        var compilers = List.copyOf(mapCompilers.values());
        int result    = compile(compilers, repoLib);
        if (result != 0) {
            return result;
        }

        if (allNodes.size() == 1) {
            log(INFO, "Storing results of compilation: {}",
                    allNodes.getFirst().moduleInfo().getBinaryFile());
        } else {
            log(INFO, "Storing results of compilation:");
            for (Node node : allNodes) {
                ModuleInfo info = node.moduleInfo();
                log(INFO, "  {} -> {}", info.getQualifiedModuleName(), info.getBinaryFile());
            }
        }
        emitModules(allNodes, repoOutput);
        flushAndCheckErrors(allNodes);

        log(INFO, "Finished; terminating compiler");
        return hasSeriousErrors() ? 1 : 0;
    }

    /**
     * Complete compilation after the module compilers and library repository have been prepared.
     *
     * @param compilers  a compiler for each module
     * @param repoLib    the library repository, with the build repository at the front
     *
     * @return 0 for success, non-zero for failure
     */
    protected int compile(List<org.xvm.compiler.Compiler> compilers, ModuleRepository repoLib) {
        resolveDeclarations(compilers, repoLib);

        log(INFO, "Validating expressions");
        validateExpressions(compilers);
        flushAndCheckErrors(compilers, "expression validation");

        log(INFO, "Generating code");
        generateCode(compilers);
        flushAndCheckErrors(compilers, "code generation");

        return hasSeriousErrors() ? 1 : 0;
    }

    /**
     * Run the normal declaration phases without validating bodies or generating code.
     * Embedding hosts may stop here, but must not treat the resulting structures as artifacts.
     *
     * @param compilers  the fresh module compilers
     * @param repoLib    the linked library repository
     */
    protected void resolveDeclarations(List<org.xvm.compiler.Compiler> compilers,
                                       ModuleRepository repoLib) {
        linkModules(compilers, repoLib);
        flushAndCheckErrors(compilers, "module linking");

        resolveNames(compilers);
        flushAndCheckErrors(compilers, "name resolution");

        injectNativeTurtle(repoLib);
        checkErrors("native turtle injection");
    }

    /**
     * Flush errors from the module compilers and then check for errors globally.
     *
     * @param compilers  the module compilers whose listeners may contain deferred errors
     * @param context    the compilation phase being checked
     *
     * @return 0 if no serious errors, 1 if serious errors exist but do not require an abort
     */
    protected int flushAndCheckErrors(List<org.xvm.compiler.Compiler> compilers, String context) {
        for (org.xvm.compiler.Compiler compiler : compilers) {
            ErrorListener errs = compiler.getErrorListener();
            if (errs instanceof ErrorList list) {
                list.logTo(this);
                list.clear();
            }
        }
        return checkErrors(context);
    }

    /**
     * The compiler depends on the NakedRef type from the prototype module being available to each
     * ConstantPool in the modules being compiled. This method injects that turtle: the one being
     * compiled, if it is among the modules, and otherwise the library's.
     *
     * @param repoLib  the library repository being used for compilation
     */
    protected void injectNativeTurtle(ModuleRepository repoLib) {
        ModuleRepository repoBuild    = extractBuildRepo(repoLib);
        ModuleStructure  moduleTurtle = repoBuild.loadModule(Constants.TURTLE_MODULE);
        if (moduleTurtle == null) {
            // no module imports the turtle, so linking the modules did not bring it in
            linkSystemLibrary(repoLib, Constants.TURTLE_MODULE);
            moduleTurtle = repoBuild.loadModule(Constants.TURTLE_MODULE);
        }

        try (var _ = ConstantPool.withPool(moduleTurtle.getConstantPool())) {
            ClassStructure clzNakedRef  = (ClassStructure) moduleTurtle.getChild("NakedRef");
            TypeConstant   typeNakedRef = clzNakedRef.getFormalType();

            for (String sModule : repoBuild.getModuleNames()) {
                ModuleStructure module = repoBuild.loadModule(sModule);
                module.getConstantPool().setNakedRefType(typeNakedRef);
            }
        }
    }

    /**
     * Add the modules of the projects that test modules among the targets import, as
     * {@link ModuleInfo#getProjectModuleFiles()} names them, unless they are targets already: a
     * test module in its project's test source directory compiles with them, whether "xtc build",
     * "xtc run" or "xtc test" compiles it.
     *
     * @param targets    the selected targets
     * @param outputLoc  the output location, if one was specified
     *
     * @return the targets, with the project modules after them
     */
    protected List<ModuleInfo> withProjectModules(List<ModuleInfo> targets, File outputLoc) {
        var sources = targets.stream().map(ModuleInfo::getSourceFile).collect(Collectors.toSet());
        var added   = targets.stream()
                .flatMap(info -> info.getProjectModuleFiles().stream())
                .distinct()
                .filter(file -> !sources.contains(file))
                .toList();
        return added.isEmpty()
                ? targets
                : Stream.concat(targets.stream(), selectTargets(added, List.of(), outputLoc).stream()).toList();
    }

    /**
     * Link all the AST objects for each module into a single parse tree, and create the outline
     * of the finished FileStructure.
     *
     * @param allNodes  the list of module sources being compiled
     * @param repo      the library repository (with the build repository at the front)
     *
     * @return a map from module name to compiler, one for each module being compiled
     */
    protected Map<String, org.xvm.compiler.Compiler> resolveCompilers(List<Node>       allNodes,
                                                                      ModuleRepository repo) {
        var mapCompilers = new LinkedHashMap<String, org.xvm.compiler.Compiler>();
        var repoBuild    = extractBuildRepo(repo);
        for (Node node : allNodes) {
            // Create a module/package/class structure for each dir/file node in the "module tree"
            if (node.type().getCategory().getId() != Id.MODULE) {
                log(ERROR, "File {} doesn't contain a module statement", quoted(node));
                continue;
            }
            org.xvm.compiler.Compiler compiler =
                    new org.xvm.compiler.Compiler(node.type(), node.errs());
            FileStructure struct = compiler.generateInitialFileStructure();
            if (struct == null) {
                continue;
            }

            String name = struct.getModuleId().getName();
            if (mapCompilers.containsKey(name)) {
                log(ERROR, "Duplicate module name: {}", quoted(name));
                continue;
            }
            // Hold on to the module compiler
            mapCompilers.put(name, compiler);
            // Hold on to the resulting module structure (it will be in the build repository)
            assert repoBuild.loadModule(name) == null;
            try {
                repo.storeModule(struct.getModule());
                assert repoBuild.loadModule(name) != null;
            } catch (IOException e) {
                log(FATAL, e, "I/O exception storing module: {}", name);
                // Error accumulates in m_sevWorst, flushAndCheckErrors() will abort if needed
            }
        }
        return mapCompilers;
    }

    /**
     * Lazily configure the library repository.
     *
     * @return the library repository
     */
    protected ModuleRepository ensureLibraryRepo() {
        if (repoLib == null) {
            log(INFO, "Creating and pre-populating library and build repositories");
            repoLib = configureLibraryRepo(libraryPath == null ? options().getModulePath() : libraryPath);
        }
        return repoLib;
    }

    /**
     * Link the modules together based on their declared dependencies.
     *
     * @param compilers  a module compiler for each module
     */
    protected void linkModules(List<org.xvm.compiler.Compiler> compilers, ModuleRepository repo) {
        for (var compiler : compilers) {
            ModuleConstant idMissing = compiler.linkModules(repo);
            if (idMissing != null) {
                compiler.getErrorListener().fatal(MODULE_MISSING, NOWHERE, idMissing.getName());
                return;
            }
        }
    }

    /**
     * Resolve dependencies, including among multiple modules that are being compiled at the same
     * time.
     *
     * @param compilers  a module compiler for each module
     */
    protected static void resolveNames(List<org.xvm.compiler.Compiler> compilers) {
        runCompilerPhase(compilers, org.xvm.compiler.Compiler::resolveNames);
    }

    /**
     * Validation phase, before code generation.
     *
     * @param compilers  a module compiler for each module
     */
    protected static void validateExpressions(List<org.xvm.compiler.Compiler> compilers) {
        runCompilerPhase(compilers, org.xvm.compiler.Compiler::validateExpressions);
    }

    /**
     * Functional interface for compiler phases that take an isLastAttempt flag and return isDone.
     */
    @FunctionalInterface
    private interface CompilerPhase {
        boolean run(org.xvm.compiler.Compiler compiler, boolean isLastAttempt);
    }

    /**
     * Run a compiler phase that may require multiple iterations to complete.
     *
     * @param compilers  the list of compilers to process
     * @param phase      the phase function to run on each compiler (takes compiler and
     *                   isLastAttempt, returns isDone)
     */
    private static void runCompilerPhase(List<org.xvm.compiler.Compiler> compilers,
                                         CompilerPhase                   phase) {
        int cTriesLeft = 0x3F;
        do {
            boolean fDone = true;
            for (org.xvm.compiler.Compiler compiler : compilers) {
                fDone &= phase.run(compiler, cTriesLeft == 1);
                if (compiler.isAbortDesired()) {
                    return;
                }
            }
            if (fDone) {
                return;
            }
        } while (--cTriesLeft > 0);

        // something couldn't get resolved; must be a bug in the compiler
        for (org.xvm.compiler.Compiler compiler : compilers) {
            compiler.logRemainingDeferredAsErrors();
        }
    }

    /**
     * After names/dependencies are resolved, generate the actual code.
     *
     * @param compilers  a module compiler for each module
     */
    protected void generateCode(List<org.xvm.compiler.Compiler> compilers) {
        int cTriesLeft = 0x3F;
        do {
            boolean fDone = true;
            for (org.xvm.compiler.Compiler compiler : compilers) {
                try {
                    fDone &= compiler.generateCode(cTriesLeft == 1);
                    if (compiler.isAbortDesired()) {
                        return;
                    }
                } catch (Throwable e) {
                    // a bug in the compiler: to the ErrorListener, as an embedded compile's console
                    // shows nothing, and with the stack trace, which nothing else keeps
                    var trace = new StringWriter();
                    e.printStackTrace(new PrintWriter(trace, true));
                    error(org.xvm.compiler.Compiler.FATAL_ERROR, NOWHERE,
                            "Failed to generate code for " + compiler + ": " + trace);
                }
            }
            if (fDone) {
                return;
            }
        } while (--cTriesLeft > 0);

        // something couldn't get resolved; must be a bug in the compiler
        for (org.xvm.compiler.Compiler compiler : compilers) {
            compiler.logRemainingDeferredAsErrors();
        }
    }

    @SuppressWarnings("UnusedReturnValue")
    private boolean addVersion(ModuleInfo info, Version ver) {
        File fileBin = info.getBinaryFile();
        try {
            FileStructure struct = new FileStructure(fileBin);
            struct.getModule().setVersion(ver);
            struct.writeTo(fileBin);
            return true;
        } catch (IOException e) {
            log(ERROR, "Failed to stamp version {} onto file {}", ver, fileBin);
            return false;
        }
    }

    /**
     * Emit the results of compilation.
     *
     * @return 0 for success, non-zero exit code for failure
     */
    @SuppressWarnings("UnusedReturnValue")
    protected int emitModules(List<Node> allNodes, ModuleRepository repoOutput) {
        CompilerOptions   opts      = options();
        var               version   = opts.getVersion();
        Optional<Instant> timestamp = opts.getTimestamp();
        for (Node nodeModule : allNodes) {
            ModuleStructure module = (ModuleStructure) nodeModule.type().getComponent();

            assert !module.isFingerprint();
            version.ifPresent(module::setVersion);
            timestamp.ifPresent(time -> module.setTimestamp(module.getConstantPool().ensureTimeConstant(time)));

            if (repoOutput != null) {
                try {
                    repoOutput.storeModule(module);
                } catch (IOException e) {
                    log(FATAL, e, "I/O exception storing module: {}", module.getName());
                }
                int exitCode = checkErrors("module storage");
                if (exitCode != 0) {
                    return exitCode;
                }
            } else {
                // figure out where to put the resulting module
                File file = nodeModule.file().getParentFile();
                if (file == null) {
                    log(ERROR, "Unable to determine output location for module {} from file: {}",
                            quoted(nodeModule.name()), nodeModule.file());
                    return checkErrors("output location resolution");
                }

                // at this point, we either have a directory or a file to put it in; resolve that to
                // an actual compiled module file name
                if (file.isDirectory()) {
                    String sName = nodeModule.name();
                    if (!opts.isOutputFilenameQualified()) {
                        int ofDot = sName.indexOf('.');
                        if (ofDot > 0) {
                            sName = sName.substring(0, ofDot);
                        }
                    }
                    file = new File(file, sName + ".xtc");
                }

                FileStructure struct = module.getFileStructure();
                try {
                    struct.writeTo(file);
                } catch (IOException e) {
                    log(FATAL, e, "Exception occurred while attempting to write module file {}",
                            quoted(file.getAbsolutePath()));
                    return 1;  // Unreachable - log(FATAL) throws
                }
            }
        }
        return 0;
    }

    // ----- text output and error handling --------------------------------------------------------

    @Override
    protected void log(ErrorList errs) {
        var listErrs = errs.getErrors();
        int cErrs    = listErrs.size();

        if (cErrs > 0) {
            // if there are any COMPILER errors, suppress all VERIFY errors except the first three
            boolean fSuppressVerify = listErrs.stream().
                    anyMatch(err -> err.getCode().startsWith("COMPILER"));

            int cVerify = 0;
            for (ErrorInfo err : listErrs) {
                if (fSuppressVerify && err.getCode().startsWith("VERIFY") && ++cVerify > 3) {
                    continue;
                }
                log(err.getSeverity(), err.toString());
            }
        }
    }

    @Override
    public String desc() {
        return """
            Ecstasy compiler:

                Converts ".x" files into a compiled ".xtc" Ecstasy module.""";
    }

    @Override
    protected boolean isBadEnoughToPrint(Severity sev) {
        if (options().isVerbose()) {
            return true;
        }
        return switch (strictLevel) {
            case None, Suppressed -> sev.isAtLeast(ERROR);
            case Normal, Stickler -> sev.isAtLeast(WARNING);
        };
    }

    @Override
    protected boolean isBadEnoughToAbort(Severity sev) {
        return sev.compareTo(strictLevel == Strictness.Stickler ? WARNING : ERROR) >= 0;
    }

    @Override
    public boolean isAbortDesired() {
        // Check BOTH Console (tool errors) AND ErrorListener delegate (compiler errors)
        // Use Compiler's strictness-aware abort threshold
        // no sentinel comparison: a silent listener answers false to isAbortDesired anyway, so
        // the guard could never change the answer - and there is now more than one silent listener
        return isBadEnoughToAbort(m_sevWorst) || errs.isAbortDesired();
    }

    /**
     * @return a key that two output files share if a file system may take them for one: the
     *         directory as the file system names it, where two that exist are never confused, and
     *         the file's name without its case, through upper case, as "\u00DF" is "SS" there, and
     *         from lower case, as "\u1E9E" is "\u00DF" only there; and without how its letters are
     *         composed
     */
    private static String fileKey(File file) {
        File   dir = file.getAbsoluteFile().getParentFile();
        String path;
        try {
            path = dir.getCanonicalPath();
        } catch (IOException _) {
            path = dir.getPath();
        }
        String name = Normalizer.normalize(file.getName(), Normalizer.Form.NFC);
        return path + File.separator + Normalizer.normalize(
                name.toLowerCase(Locale.ROOT).toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
    }

    // ----- accessors -----------------------------------------------------------------------------

    @SuppressWarnings("unused")
    public List<ModuleInfo> getModuleInfos() {
        return prevModules;
    }

    public ModuleRepository getLibraryRepo() {
        return prevLibs == null ? configureLibraryRepo(options().getModulePath()) : prevLibs;
    }

    @SuppressWarnings("unused")
    public ModuleRepository getOutputRepo() {
        return prevOutput == null ? getLibraryRepo() : prevOutput;
    }

    // ----- options -------------------------------------------------------------------------------

    @Override
    protected void validateOptions() {
        CompilerOptions opts = options();
        // Set strictness level based on options
        //   NOTE: --strict and --nowarn are mutually exclusive (enforced by OptionGroup in
        //   LauncherOptions), so we do not need to check if nowarn and strict are both set and
        //   conflicting.
        assert !(opts.isStrict() && opts.isNoWarn()) :
                "Incompatible option groups should be checked already.";
        if (opts.isStrict()) {
            strictLevel = Strictness.Stickler;
        } else if (opts.isNoWarn()) {
            strictLevel = Strictness.Suppressed;
        }

        opts.optionValue("diagnostics")
            .filter(sFormat -> !sFormat.equals("text") && !sFormat.equals("json"))
            .ifPresent(sFormat -> log(ERROR, "The --diagnostics {} is neither \"text\" nor \"json\"",
                    quoted(sFormat)));

        // Validate the -L path of file(s)/dir(s)
        validateModulePath();

        // Validate the trailing file(s)/dir(s)
        var listInputs = opts.getInputLocations();
        for (int i = 0, c = listInputs.size(); i < c; ++i) {
            File fileOld = listInputs.get(i);
            File fileNew = validateSourceInput(fileOld);
            if (fileNew != fileOld) {
                listInputs.set(i, fileNew);
            }
        }

        // Validate the -o file/dir
        validateModuleOutput(listInputs.size());
    }

    /**
     * Validate that the output location can be used as a destination for .xtc file(s).
     * Uses the output location from options and the number of input modules to determine validity.
     *
     * @param numModules  the number of modules that will be written
     */
    private void validateModuleOutput(final int numModules) {
        options().getOutputLocation().ifPresent(file -> {
            boolean fSingle = isExplicitCompiledFile(file.getName());
            if (fSingle && numModules > 1) {
                log(ERROR, "The single file {} is specified, but multiple modules are expected", file);
                return;
            }

            var optDir = fSingle ? parentOf(file) : Optional.of(file);

            // Check if parent path exists as a file (can't create directory)
            if (fSingle) {
                optDir.filter(File::exists)
                      .filter(dir -> !dir.isDirectory())
                      .ifPresent(_ -> log(ERROR,
                          "The output file is {} but the parent directory cannot be created"
                                  + " because a file already exists with the same name", file));
            }

            // Create directory if it doesn't exist
            optDir.filter(dir -> !dir.exists()).ifPresent(dir -> {
                log(INFO, "Creating directory {}", dir);
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            });

            if (file.exists() && !file.isDirectory()) {
                if (!fSingle) {
                    log(WARNING, "File {} does not have the \".xtc\" extension", file);
                }
                if (!file.canWrite()) {
                    log(ERROR, "File {} can not be written to", file);
                }
            } else {
                optDir.filter(dir -> !dir.exists()).ifPresent(dir ->
                    log(ERROR, "Directory {} is missing", dir));
            }
        });
    }

    protected enum Strictness {
        None,
        Suppressed,
        Normal,
        Stickler
    }

    protected Strictness strictLevel = Strictness.Normal;

    protected ModuleRepository repoLib;
    /**
     * The module path of the library repository: the options' module path, behind the binary
     * directories of the projects whose test modules compile here; null until targets are known.
     */
    protected List<File>       libraryPath;
    protected List<ModuleInfo> prevModules;
    protected ModuleRepository prevLibs;
    protected ModuleRepository prevOutput;

    /**
     * With {@code --diagnostics json}, the diagnostics of the JSON document, which goes to the
     * console that the compiler was given; null otherwise.
     */
    private final JsonDiagnostics jsonDiagnostics;
}
