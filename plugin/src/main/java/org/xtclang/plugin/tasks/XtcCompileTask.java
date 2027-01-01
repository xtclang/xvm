package org.xtclang.plugin.tasks;

import static java.util.stream.Collectors.toUnmodifiableMap;

import static org.xtclang.plugin.XtcPluginConstants.XTC_COMPILER_CLASS_NAME;
import static org.xtclang.plugin.XtcPluginConstants.XTC_SOURCE_FILE_EXTENSION;
import static org.xtclang.plugin.XtcPluginUtils.FileUtils.isValidXtcModuleSafe;
import static org.xtclang.plugin.XtcPluginUtils.failure;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.inject.Inject;

import kotlin.Pair;

import org.gradle.api.Project;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.FileTree;
import org.gradle.api.logging.LogLevel;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.LocalState;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskAction;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.XtcCompilerExtension;
import org.xtclang.plugin.XtcConfigurations;
import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.XtcSourceDirectorySet;
import org.xtclang.plugin.XtcSourceSets;
import org.xtclang.plugin.launchers.AttachedStrategy;
import org.xtclang.plugin.launchers.EmbeddedFallback;
import org.xtclang.plugin.launchers.EmbeddedStrategy;
import org.xtclang.plugin.launchers.ExecutionMode;
import org.xtclang.plugin.launchers.ExecutionStrategy;
import org.xtclang.plugin.runtime.CompilerProcessOptions;
import org.xtclang.plugin.runtime.EmbeddedCompilerSettings;
import org.xtclang.plugin.runtime.EmbeddedRuntimeBuildService;

@CacheableTask
public abstract class XtcCompileTask extends XtcSourceTask implements XtcCompilerExtension {
    private static final String EMBEDDED_RUNTIME_SERVICE_NAME = "xtcEmbeddedRuntime";

    // Default values for inputs and outputs below are inherited from extension, can be reset per task
    protected final Property<@NotNull Boolean> disableWarnings;
    protected final Property<@NotNull Boolean> strict;
    protected final Property<@NotNull Boolean> hasQualifiedOutputName;
    protected final Property<@NotNull Boolean> hasVersionedOutputName;
    protected final Property<@NotNull String> xtcVersion;
    protected final Property<@NotNull String> timestamp;
    protected final Property<@NotNull Boolean> rebuild;
    private final Property<@NotNull Boolean> embeddedKeepBetweenBuilds;
    private final Property<@NotNull String> embeddedMaxHeap;
    private final Property<@NotNull Integer> embeddedMaxKeptProcesses;

    // Per-task configuration properties only.
    private final ListProperty<@NotNull String> outputFilenames;

    // Configuration-time captured data to avoid Project references during execution
    //private final Provider<@NotNull Directory> projectDir;
    private final String sourceSetName;
    private final Provider<@NotNull Directory> resourceDir;
    private final Provider<@NotNull Directory> outputDir;
    private final FileCollection sourceSetDirs;
    private final FileTree embeddableFiles;

    // Source-set-specific module dependencies (avoids circular dependency with own output)
    private final ConfigurableFileCollection compileModuleDependencies;

    // The APIs of the module dependencies, which is what the compile reads from them
    private final ConfigurableFileCollection compileModuleDependencyApis;

    // The build-scoped owner of the runtimes of EMBEDDED compiles, made when the first one asks for it
    private final Provider<EmbeddedRuntimeBuildService> embeddedRuntimeService;

    /**
     * Create an XTC Compile task. This goes through the Gradle build script, and task creation through
     * the project ObjectFactory.
     * <p>
     * The reason we need the @Inject is that the Kotlin compiler adds a secret parameter to the generated
     * constructor, if the class uses variables from the build script. That parameter is a reference to the
     * enclosing build script. As a result, the task needs to have the @Inject annotation in the constructor
     * so that Gradle will correctly instantiate the task with build script reference (which is what happens
     * when you instantiate it from the ObjectFactory in a project):
     */
    // this-escape is safe: usesService() is Gradle's own, and doesn't depend on subclass state
    @SuppressWarnings({"ConstructorNotProtectedInAbstractClass", "this-escape"})
    @Inject
    public XtcCompileTask(final ObjectFactory objects, final Project project, final SourceSet sourceSet) {
        // the compile task name should be determined by its source set
        // a runtime task can by default depend on all source sets, it's fine. even a test task.
        super(objects, project);

        // The outputFilenames property only exists in the compile task, not in the compile configuration.
        this.outputFilenames = objects.listProperty(String.class).value(new ArrayList<>());

        // Capture all necessary data at configuration time to avoid Project references during execution
        // this.projectDir = objects.directoryProperty().value(project.getLayout().getProjectDirectory());

        // Capture source set data at configuration time to avoid Project references during execution
        this.sourceSetName = sourceSet.getName();
        this.resourceDir = XtcSourceSets.getXtcResourceOutputDirectory(project, sourceSet);
        this.outputDir = XtcSourceSets.getXtcSourceSetOutputDirectory(project, sourceSet);
        // Retain the lazy file collection: build scripts can add source roots after task creation.
        this.sourceSetDirs = sourceSet.getAllSource().getSourceDirectories();
        this.embeddableFiles = sourceSet.getExtensions().getByType(XtcSourceDirectorySet.class).getSourceDirectories()
            .getAsFileTree().matching(files -> files.exclude("**/*." + XTC_SOURCE_FILE_EXTENSION));

        // Build source-set-specific module dependencies for compilation
        // Main compile: only xtcModule (external deps)
        // Other source sets: xtcModule + their own incoming module configuration.
        // Their configurations also include main output.
        // This avoids the circular dependency where a task's output is also its input
        this.compileModuleDependencies = objects.fileCollection();
        this.compileModuleDependencyApis = objects.fileCollection();
        final var configurations = project.getConfigurations();
        final var mainConfig = configurations.findByName(XtcConfigurations.incomingXtcModuleDependencies(SourceSet.MAIN_SOURCE_SET_NAME));
        if (mainConfig != null) {
            compileModuleDependencies.from(mainConfig);
            compileModuleDependencyApis.from(XtcConfigurations.moduleApis(mainConfig));
        }
        if (!SourceSet.MAIN_SOURCE_SET_NAME.equals(sourceSet.getName())) {
            final var sourceConfig = configurations.findByName(XtcConfigurations.incomingXtcModuleDependencies(sourceSet));
            if (sourceConfig != null) {
                compileModuleDependencies.from(sourceConfig);
                compileModuleDependencyApis.from(XtcConfigurations.moduleApis(sourceConfig));
            }
        }

        this.embeddedRuntimeService = project.getGradle().getSharedServices()
            .registerIfAbsent(EMBEDDED_RUNTIME_SERVICE_NAME, EmbeddedRuntimeBuildService.class, _ -> {});
        // so that Gradle closes it only once no task needs it
        usesService(embeddedRuntimeService);

        // Conventions inherited from extension; can be reset on a per-task basis, of course.
        this.disableWarnings = objects.property(Boolean.class).convention(ext.getDisableWarnings());
        this.strict = objects.property(Boolean.class).convention(ext.getStrict());
        this.hasQualifiedOutputName = objects.property(Boolean.class).convention(ext.getQualifiedOutputName());
        this.hasVersionedOutputName = objects.property(Boolean.class).convention(ext.getVersionedOutputName());
        this.rebuild = objects.property(Boolean.class).convention(ext.getRebuild());
        this.xtcVersion = objects.property(String.class).convention(ext.getXtcVersion());
        this.timestamp = objects.property(String.class).convention(ext.getTimestamp());
        this.embeddedKeepBetweenBuilds = objects.property(Boolean.class).convention(ext.getEmbeddedKeepBetweenBuilds());
        this.embeddedMaxHeap = objects.property(String.class).convention(ext.getEmbeddedMaxHeap());
        this.embeddedMaxKeptProcesses = objects.property(Integer.class).convention(ext.getEmbeddedMaxKeptProcesses());

        getOutputs().upToDateWhen(task -> ((XtcCompileTask) task).mayReuseOutputs());
        getOutputs().doNotCacheIf("The Java launcher reads settings outside the task's inputs",
            task -> ((XtcCompileTask) task).hasUntrackedDiagnostics());
    }

    @Internal
    public String getCompileSourceSetName() {
        return sourceSetName;
    }

    /**
     * Override to return source-set-specific dependencies for compilation.
     * This avoids the circular dependency where a compile task's own output
     * appears in its inputs (via xtcModuleDependencies from all source sets).
     * <p>
     * Main compile: only external dependencies from xtcModule
     * Test compile: xtcModule + xtcModuleTest (includes main output)
     */
    @Override
    @Internal("What the compile reads from these is in getXtcModuleDependencyApis()")
    public FileCollection getXtcModuleDependencies() {
        return compileModuleDependencies;
    }

    /**
     * A compile sees the output of its own source set and of the main one, not of any other: the main source set does
     * not depend on the tests, whose modules may be left from an earlier build.
     */
    @Override
    protected Map<String, Provider<@NotNull Directory>> getModulePathOutputDirs() {
        return sourceSetOutputDirs.entrySet().stream()
            .filter(entry -> entry.getKey().equals(SourceSet.MAIN_SOURCE_SET_NAME) || entry.getKey().equals(sourceSetName))
            .collect(toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /**
     * The APIs of the module dependencies ({@link org.xtclang.plugin.XtcModuleApiTransform}): the compile reads
     * nothing else from the modules it compiles against, so a change to one of them that leaves its API the same,
     * such as one inside a method body, leaves this task up to date.
     */
    @Optional
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public FileCollection getXtcModuleDependencyApis() {
        return compileModuleDependencyApis;
    }

    // TODO Why do we even have these internals?
    @Internal
    public Directory getOutputDirectoryInternal() {
        return outputDir.get();
    }

    @Internal
    public Directory getResourceDirectoryInternal() {
        return resourceDir.get();
    }

    public String resolveXtcVersion() {
        if (getXtcVersion().isPresent()) {
            return getXtcVersion().get();
        }
        throw failure("resolveXtcVersion returned null, no XTC version configured.");
    }

    public static String semanticVersion(final String version) {
        return version.endsWith("-SNAPSHOT") ? version.replace("-SNAPSHOT", "+SNAPSHOT") : version;
    }

    public Set<File> resolveXtcSourceFiles() {
        final var resolvedSources = getModuleSources().getFiles();
        logger.info("[plugin] Resolved top level sources (should be module definitions, or XTC will fail later): {}", resolvedSources);
        return resolvedSources;
    }

    @Internal
    public FileCollection getModuleSources() {
        return getSource().filter(this::isTopLevelXtcSourceFile);
    }

    /**
     * Module boundaries are inputs too: adding a nested source root can turn an existing source file
     * into a module without changing the files in the complete source tree, and the compiler finds the
     * rest of a module beside its source, whichever source root that is in. The paths are relative to
     * the project, so that a module compiled in another checkout can be reused.
     */
    @Input
    public List<String> getModuleSourcePaths() {
        final var project = getProjectDirectory().get().getAsFile().toPath();
        return getModuleSources().getFiles().stream().map(File::toPath)
            // a source on another drive has no relative path
            .map(file -> Objects.equals(file.getRoot(), project.getRoot()) ? project.relativize(file) : file)
            .map(file -> file.toString().replace(File.separatorChar, '/')).sorted().toList();
    }

    @Internal
    @Override
    public final String getJavaLauncherClassName() {
        return XTC_COMPILER_CLASS_NAME;
    }

    /**
     * Add an output Filename mapping.
     */
    @SuppressWarnings("unused") // No, IntelliJ. It's not.
    public void outputFilename(final String from, final String to) {
        outputFilenames.add(from);
        outputFilenames.add(to);
    }

    @SuppressWarnings("unused") // No, IntelliJ. It's not.
    public void outputFilename(final Pair<String, String> pair) {
        outputFilenames.add(pair.getFirst());
        outputFilenames.add(pair.getSecond());
    }

    @SuppressWarnings("unused") // No, IntelliJ. It's not.
    public void outputFilename(final Provider<@NotNull String> from, final Provider<@NotNull String> to) {
        outputFilenames.add(from);
        outputFilenames.add(to);
    }

    @Input
    ListProperty<@NotNull String> getOutputFilenames() {
        return outputFilenames;
    }

    @Input
    @Override
    public Property<@NotNull Boolean> getQualifiedOutputName() {
        return hasQualifiedOutputName;
    }

    @Input
    @Override
    public Property<@NotNull Boolean> getVersionedOutputName() {
        return hasVersionedOutputName;
    }

    @Optional
    @Input
    @Override
    public Property<@NotNull String> getXtcVersion() {
        return xtcVersion;
    }

    @Optional
    @Input
    @Override
    public Property<@NotNull String> getTimestamp() {
        return timestamp;
    }

    @Input
    @Override
    public Property<@NotNull Boolean> getStrict() {
        return strict;
    }

    @Internal
    @Override
    public Property<@NotNull Boolean> getRebuild() {
        return rebuild;
    }

    private boolean mayReuseOutputs() {
        // A lower retention limit must also take effect when the compile action will be skipped.
        if (getExecutionMode().get() == ExecutionMode.EMBEDDED) {
            embeddedRuntimeService.get().configureRetention(EmbeddedCompilerSettings.from(this));
        }
        return !hasUntrackedDiagnostics() && !publicationIncomplete();
    }

    // No JVM option changes the modules that a compile writes, but one can make it warn, which fails a strict compile.
    // What an argument file or an agent holds is no input of the task
    private boolean hasUntrackedDiagnostics() {
        return tracksDiagnostics() && CompilerProcessOptions.readsFiles(getAllJvmArgs().get());
    }

    // An ATTACHED compile is as up to date as its declared inputs, whatever the environment holds
    private boolean tracksDiagnostics() {
        return getStrict().get() && getExecutionMode().get() == ExecutionMode.EMBEDDED;
    }

    /**
     * Validate before Gradle can skip the action. Strict compiles also depend on repository warnings, and only a
     * forked compile honors rebuild=false. Ordinary rebuilds can share their byte-identical outputs across modes.
     *
     * @return the settings, sorted: Gradle compares a map in its iteration order, which {@link Map#of} makes another in
     *         each daemon
     */
    @Input
    public SortedMap<String, String> getCompileBehavior() {
        final ExecutionMode mode = getExecutionMode().get();
        if (mode == ExecutionMode.DETACHED) {
            throw new UnsupportedOperationException("DETACHED mode not supported for compile tasks");
        }
        final boolean embedded = mode == ExecutionMode.EMBEDDED;
        final boolean keep = embedded && getEmbeddedKeepBetweenBuilds().get();
        final boolean daemon = embedded && !keep;
        final boolean tracked = tracksDiagnostics();
        final String path = daemon ? "daemon" : keep ? "kept" : "attached";
        return new TreeMap<>(Map.of(
            "mode", getStrict().get() || !getRebuild().get() ? path : "rebuild",
            "rebuild", getRebuild().get().toString(),
            "cacheEnvironment", tracked ? Objects.toString(System.getenv("XTC_CACHE_DIR"), "") : "",
            "cacheProperty", tracked && daemon ? System.getProperty("xtc.cache.directory", "") : "",
            "javaEnvironment", tracked ? CompilerProcessOptions.environmentDigest() : ""));
    }

    @Internal
    @Override
    public Property<@NotNull ExecutionMode> getExecutionMode() {
        return super.getExecutionMode();
    }

    @Internal
    @Override
    public Property<@NotNull Boolean> getEmbeddedKeepBetweenBuilds() {
        return embeddedKeepBetweenBuilds;
    }

    @Internal
    @Override
    public Property<@NotNull Integer> getEmbeddedMaxKeptProcesses() {
        return embeddedMaxKeptProcesses;
    }

    @Internal
    @Override
    public Property<@NotNull String> getEmbeddedMaxHeap() {
        return embeddedMaxHeap;
    }

    @Override
    @Optional
    @Classpath
    public FileCollection getInputXtcJavaToolsConfig() {
        return shouldTrackLauncherRuntimeInputs()
            ? super.getInputXtcJavaToolsConfig()
            : objects.fileCollection();
    }

    @Override
    @Optional
    @Classpath
    public FileCollection getInputLauncherRuntimeCandidates() {
        return shouldTrackLauncherRuntimeInputs()
            ? super.getInputLauncherRuntimeCandidates()
            : objects.fileCollection();
    }

    private boolean shouldTrackLauncherRuntimeInputs() {
        // another compiler makes other modules
        return compilesEveryModule();
    }

    private boolean compilesEveryModule() {
        // EMBEDDED does whatever rebuild says
        return getRebuild().get() || getExecutionMode().get() == ExecutionMode.EMBEDDED;
    }

    @Input
    @Override
    public Property<@NotNull Boolean> getDisableWarnings() {
        return disableWarnings;
    }

    /**
     * Processed resources from {@code processXtcResources}, which this task depends on.
     * Use InputFiles so source sets without resources need not create an empty directory.
     */
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public Provider<@NotNull Directory> getResourceDirectory() {
        return resourceDir;
    }

    @OutputDirectory
    public Provider<@NotNull Directory> getOutputDirectory() {
        return outputDir;
    }

    /**
     * Returns all XTC source files (including subdirectory files) for incremental build tracking.
     * This ensures Gradle detects changes in subdirectory .x files that are part of the module
     * compilation unit, even though only top-level module files are passed to the XTC compiler.
     * <p>
     * This method fixes the incremental build issue where changes to subdirectory .x files
     * (like xenia/BundlePool.x) were not triggering recompilation of the parent module.
     */
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public FileTree getAllXtcSourceFiles() {
        return getSource(); // All .x files in the source tree for dependency tracking
    }

    /**
     * A failed compile may have replaced only part of the module set. Keep the marker outside the
     * module path and the cached output, including while final output names are being assigned.
     */
    @LocalState
    public File getIncompletePublication() {
        return getOutputDirectoryInternal().getAsFile().toPath().resolveSibling(".xtc-incomplete").toFile();
    }

    private boolean publicationIncomplete() {
        return getIncompletePublication().exists() || !abandonedStaging().isEmpty();
    }

    // ModuleSetBuild stages inside the output directory. Even an earlier compiler without a marker can
    // leave such a directory on the next compile's recursive module path.
    private List<Path> abandonedStaging() {
        final var output = getOutputDirectoryInternal().getAsFile().toPath();
        if (!Files.isDirectory(output)) {
            return List.of();
        }
        try (var entries = Files.newDirectoryStream(output, ".xtc-*")) {
            final var abandoned = new ArrayList<Path>();
            for (final Path path : entries) {
                if (path.getFileName().toString().matches("\\.xtc-[0-9]+") &&
                        Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    abandoned.add(path);
                }
            }
            return abandoned;
        } catch (final IOException e) {
            throw failure(e, "Cannot check for interrupted publication in {}", output);
        }
    }

    private static void discardModules(final Path directory) throws IOException {
        try (var files = Files.newDirectoryStream(directory, "*.xtc")) {
            for (final Path file : files) {
                if (!Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    Files.delete(file);
                }
            }
        }
    }

    // with whatever else is in it, such as a file browser's own files: the name says that it is a compile's
    private static void discardStaging(final Path staging) {
        try (var files = Files.walk(staging)) {
            for (final Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        } catch (final IOException | UncheckedIOException e) {
            throw failure(e, "Cannot delete {}, which an interrupted compile left. Delete it by hand", staging);
        }
    }

    /**
     * The other files in the source directories. A literal such as {@code $./template.txt} makes the
     * compiler embed a file from beside the source, so a change to any of them can change a module.
     */
    @InputFiles
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public FileTree getEmbeddableFiles() {
        return embeddableFiles;
    }

    @TaskAction
    @Override
    public void executeTask() {
        // refused in every execution mode, as the command line refuses --strict with --nowarn: strict makes warnings
        // errors, which disableWarnings drops
        if (getStrict().get() && getDisableWarnings().get()) {
            throw failure("strict and disableWarnings cannot both be set: strict makes warnings errors, and " +
                "disableWarnings drops them, as the command line's --strict and --nowarn");
        }

        final var strategy = createCompileStrategy();
        final var marker = getIncompletePublication().toPath();
        final List<Path> abandoned = abandonedStaging();
        try {
            final var output = getOutputDirectoryInternal().getAsFile().toPath();
            if (Files.exists(marker) || !abandoned.isEmpty()) {
                logger.info("[plugin] Rebuilding after interrupted module publication in {}", output);
                discardModules(output);
                for (final Path staging : abandoned) {
                    discardStaging(staging);
                }
                Files.deleteIfExists(marker);
            } else if (compilesEveryModule()) {
                // or a module whose source is gone, or whose file name changed, as with qualifiedOutputName, would
                // stay on the module path, and go into the build cache with the new ones
                discardModules(output);
            }
            final int exitCode = strategy.execute(this);
            if (exitCode != 0) {
                throw failure("Compilation failed with exit code: {}", exitCode);
            }
            finalizeOutputs();
            if (strategy.getMode() == ExecutionMode.EMBEDDED) {
                Files.deleteIfExists(marker);
            }
        } catch (final IOException e) {
            throw failure(e, "Cannot recover or finalize module outputs for {}", getPath());
        }
    }

    private ExecutionStrategy createCompileStrategy() {
        final ExecutionMode mode = getExecutionMode().get();
        return switch (mode) {
            case ATTACHED -> new AttachedStrategy<>(logger, resolveJavaExecutable());
            case DETACHED -> throw new UnsupportedOperationException("DETACHED mode not supported for compile tasks");
            case EMBEDDED -> createEmbeddedStrategy();
        };
    }

    /**
     * EMBEDDED, or ATTACHED where the daemon or the compiler process cannot run the compile ({@link EmbeddedFallback});
     * the build says once why, and once each setting of a task for a forked compile that an EMBEDDED compile does not take.
     * Fails where no EMBEDDED compile can use the XDK's javatools jar ({@link EmbeddedFallback#unusable}).
     */
    private ExecutionStrategy createEmbeddedStrategy() {
        final EmbeddedRuntimeBuildService service = embeddedRuntimeService.get();
        final XtcLauncherRuntime runtime = resolveLauncherRuntime();
        final var unusable = EmbeddedFallback.unusable(runtime.launcherJar());
        if (unusable.isPresent()) {
            throw failure("{}", unusable.get());
        }
        final var settings = EmbeddedCompilerSettings.from(this);
        final boolean keep = settings.keepBetweenBuilds();
        service.configureRetention(settings);
        final var reason = keep
            ? EmbeddedFallback.processReason(getAllJvmArgs().get())
            : EmbeddedFallback.reason(runtime.launcherJar(), EmbeddedFallback.Daemon.current(),
                toolchainJavaVersion.getOrElse(0));
        final String java = resolveJavaExecutable();
        final var forked = new AttachedStrategy<>(logger, java);
        if (reason.isPresent()) {
            service.logFallback(reason.get(), logger);
            return forked;
        }
        // without the arguments, which may hold secrets, such as a password in a system property
        if (!keep && !getJvmArgs().get().isEmpty()) {
            service.logOnce("EMBEDDED compiles run in the daemon, which does not take a task's jvmArgs: " +
                "they configure a forked compile's JVM", logger);
        }
        if (!getRebuild().get()) {
            service.logIgnored("EMBEDDED compiles every module of a task that runs: rebuild = false applies to" +
                " forked compiles only", LogLevel.LIFECYCLE, logger);
        }
        if (getShowVersion().get() || getVerbose().get()) {
            service.logIgnored("EMBEDDED compiles print neither the compiler's version nor its progress: " +
                "showVersion and verbose apply to forked compiles only", LogLevel.LIFECYCLE, logger);
        }
        if (hasOutputRedirects()) {
            // the files that the build asks for are not written
            service.logIgnored("EMBEDDED compiles log to the build's own output: stdoutPath and stderrPath apply to" +
                " forked compiles only", LogLevel.WARN, logger);
        }
        return new EmbeddedStrategy(logger, service, runtime, getEnableAssertions().get(), settings.process(java), forked);
    }

    private String resolveJavaExecutable() {
        final String executable = toolchainExecutable.getOrNull();
        if (executable == null) {
            throw failure("Java toolchain not configured - cannot resolve java executable for forked compilation");
        }
        return executable;
    }

    /**
     * Rename all valid XTC modules in the compile output to their final names, if such names are specified
     * in the DSL for the compile task (the outputFilenames property with its value pairs).
     */
    private void finalizeOutputs() {
        objects.fileTree().from(getOutputDirectory()).filter(f -> isValidXtcModuleSafe(f, logger)).getFiles().forEach(this::renameOutput);
    }

    private void renameOutput(final File oldFile) {
        final String oldName = oldFile.getName();
        final String newName = resolveOutputFilename(oldName);
        if (oldName.equals(newName)) {
            logger.info("[plugin] Finalizing compiler output XTC binary filename: '{}'", oldName);
            return;
        }
        final File path = oldFile.getParentFile();
        final var newFile = new File(path, newName);
        if ((!newFile.exists() || newFile.delete()) && oldFile.renameTo(newFile)) {
            logger.info("[plugin] Renamed and finalized compiler output XTC filename: '{}' to '{}' (path: '{}')", oldName, newName, path.getAbsolutePath());
            return;
        }
        throw failure("Failed to rename '{}' to '{}'. Output file already exists and could not be deleted: '{}'", oldFile, newFile, newFile.getAbsoluteFile());
    }

    private boolean isTopLevelXtcSourceFile(final File file) {
        return !file.isDirectory() && isXtcSourceFile(file) && isTopLevelSource(file);
    }

    private boolean isTopLevelSource(final File file) {
        assert file.isFile();
        final var dir = file.getParentFile();
        assert dir != null && dir.isDirectory();
        return getSourceDirectoriesInternal().contains(dir) || "mack.x".equalsIgnoreCase(file.getName());
    }

    private Set<File> getSourceDirectoriesInternal() {
        return Set.copyOf(sourceSetDirs.getFiles());
    }

    private String resolveOutputFilename(final String from) {
        final List<String> list = outputFilenames.get();
        for (int i = 0; i < list.size(); i += 2) {
            final String key = list.get(i);
            final String value = list.get(i + 1);
            if (key.equals(from)) {
                return value;
            }
        }
        return from;
    }

}
