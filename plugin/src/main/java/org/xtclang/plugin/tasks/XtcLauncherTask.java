package org.xtclang.plugin.tasks;

import org.gradle.api.Project;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.FileTree;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.plugins.ExtensionContainer;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.options.Option;
import org.gradle.api.tasks.options.OptionValues;
import org.gradle.jvm.toolchain.JavaToolchainService;
import org.jetbrains.annotations.NotNull;
import org.xtclang.plugin.XtcJavaToolsRuntime;
import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.XtcLauncherTaskExtension;
import org.xtclang.plugin.XtcProjectDelegate;
import org.xtclang.plugin.internal.XtcLauncherDefaults;
import org.xtclang.plugin.launchers.ExecutionMode;
import org.xtclang.plugin.launchers.ModulePathResolver;
import org.xtclang.plugin.runtime.EmbeddedRuntimeBuildService;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.util.Objects.requireNonNull;
import org.gradle.work.DisableCachingByDefault;

import static org.xtclang.plugin.XtcPluginConstants.PROPERTY_VERBOSE_LOGGING_OVERRIDE;
import static org.xtclang.plugin.XtcPluginConstants.XDK_CONFIG_NAME_JAVATOOLS_INCOMING;
import static org.xtclang.plugin.XtcPluginConstants.XTC_MODULE_FILE_EXTENSION;
import static org.xtclang.plugin.XtcPluginUtils.argumentArrayToList;

/**
 * Abstract class that represents and XTC Launcher execution (i.e. Compiler, Runner, Disassembler etc.),
 * anything that goes through the XTC Launcher to spawn or call different processes
 */
@DisableCachingByDefault(because = "Abstract base class; concrete subclasses should declare caching intent")
public abstract class XtcLauncherTask<E extends XtcLauncherTaskExtension> extends XtcDefaultTask implements XtcLauncherTaskExtension {
    public static final int EXIT_CODE_ERROR = 1;
    private static final String EMBEDDED_RUNTIME_SERVICE_NAME = "xtcEmbeddedRuntime";

    // All inherited from launcher task extension and turned into input
    final ConfigurableFileCollection modulePath;
    final Property<@NotNull String> stdoutPath;
    final Property<@NotNull String> stderrPath;
    final ListProperty<@NotNull String> jvmArgs;
    final Property<@NotNull Boolean> enableAssertions;
    final Property<@NotNull Boolean> verbose;
    final Property<@NotNull Boolean> showVersion;
    final Property<@NotNull ExecutionMode> executionMode;

    final E ext;

    // Captured at configuration time for configuration cache compatibility
    final Provider<@NotNull Directory> projectDirectory;
    final Provider<@NotNull Directory> buildDirectory;
    final Provider<@NotNull Directory> xdkContentsDir;
    final Provider<@NotNull FileTree> xdkFileTree;
    final Map<String, Provider<@NotNull Directory>> sourceSetOutputDirs;
    final List<String> sourceSetNames;
    final Provider<@NotNull FileCollection> javaToolsConfig;
    final Provider<@NotNull FileCollection> xtcModuleDependencies;

    // Resolved launcher configuration as Providers for lazy evaluation.
    // Using Provider ensures values are resolved at execution time, allowing configuration
    // via tasks.configureEach {} to work correctly. Configuration cache compatible.
    protected final Provider<@NotNull String> toolchainExecutable;
    protected final Provider<@NotNull Integer> toolchainJavaVersion;
    protected final Provider<@NotNull String> projectVersion;
    protected final Provider<EmbeddedRuntimeBuildService> embeddedRuntimeService;

    // Captured at configuration time to support xtcPluginOverrideVerboseLogging property
    private final boolean overrideVerboseLogging;

    @SuppressWarnings("this-escape") // Safe: usesService() is Gradle's own, and doesn't depend on subclass state
    protected XtcLauncherTask(final ObjectFactory objects, final Project project, final E ext) {
        super(objects);

        this.ext = ext;
        this.overrideVerboseLogging = Boolean.parseBoolean(String.valueOf(project.findProperty(PROPERTY_VERBOSE_LOGGING_OVERRIDE)));

        // Capture at configuration time
        this.projectDirectory = objects.directoryProperty().value(project.getLayout().getProjectDirectory());
        this.buildDirectory = objects.directoryProperty().value(project.getLayout().getBuildDirectory());
        this.xdkContentsDir = XtcProjectDelegate.getXdkContentsDir(project);
        this.xdkFileTree = xdkContentsDir.map(dir -> objects.fileTree().setDir(dir));

        final var sourceSets = XtcProjectDelegate.getSourceSets(project);
        this.sourceSetNames = new ArrayList<>();
        this.sourceSetOutputDirs = new LinkedHashMap<>();
        // Source sets may be added after this task is realized. Retain only their names
        // and directory providers for execution, not the source-set model objects.
        sourceSets.all(sourceSet -> {
            sourceSetNames.add(sourceSet.getName());
            sourceSetOutputDirs.put(sourceSet.getName(),
                XtcProjectDelegate.getXtcSourceSetOutputDirectory(project, sourceSet));
        });

        this.stdoutPath = objects.property(String.class).convention(ext.getStdoutPath());
        this.stderrPath = objects.property(String.class).convention(ext.getStderrPath());

        this.modulePath = objects.fileCollection().from(ext.getModulePath());

        this.verbose = objects.property(Boolean.class).convention(ext.getVerbose());
        this.showVersion = objects.property(Boolean.class).convention(ext.getShowVersion());
        // the extension's, as the value, so that the task's jvmArgs(...) adds to them and its setJvmArgs replaces them
        this.jvmArgs = objects.listProperty(String.class).value(ext.getJvmArgs());
        this.enableAssertions = objects.property(Boolean.class).convention(ext.getEnableAssertions());
        this.executionMode = objects.property(ExecutionMode.class).convention(ext.getExecutionMode());

        // Assert that required configurations exist - they should always be created by this plugin
        final var configurations = project.getConfigurations();
        assert configurations.findByName(XDK_CONFIG_NAME_JAVATOOLS_INCOMING) != null :
            "Configuration '" + XDK_CONFIG_NAME_JAVATOOLS_INCOMING + "' must exist - it should be created by XTC plugin during project configuration";

        this.javaToolsConfig = project.provider(() -> objects.fileCollection().from(configurations.getByName(XDK_CONFIG_NAME_JAVATOOLS_INCOMING)));

        // Build XTC module dependencies from all source sets - assert they exist too
        this.xtcModuleDependencies = project.provider(() -> {
            final var result = objects.fileCollection();
            sourceSetNames.stream()
                .map(sourceSetName -> {
                    final String configName = XtcProjectDelegate.incomingXtcModuleDependencies(sourceSetName);
                    requireNonNull(configName, "Incoming configuration not found: " + configName + " (source set: " + sourceSetName + ")");
                    return configurations.getByName(configName);
                })
                .forEach(result::from);
            return result;
        });

        // Capture JavaExecLauncher configuration at configuration time
        this.toolchainExecutable = project.provider(() -> {
            final var exts = project.getExtensions();
            final var javaExtension = exts.findByType(JavaPluginExtension.class);
            if (javaExtension != null) {
                final var toolchains = exts.getByType(JavaToolchainService.class);
                final var launcher = toolchains.launcherFor(javaExtension.getToolchain());
                return launcher.get().getExecutablePath().toString();
            }
            return null;
        });
        this.toolchainJavaVersion = project.provider(() -> {
            final ExtensionContainer exts = project.getExtensions();
            final JavaPluginExtension javaExtension = exts.findByType(JavaPluginExtension.class);
            if (javaExtension != null) {
                final JavaToolchainService toolchains = exts.getByType(JavaToolchainService.class);
                return toolchains.launcherFor(javaExtension.getToolchain()).get().getMetadata().getLanguageVersion().asInt();
            }
            return null;
        });
        this.projectVersion = project.provider(() -> project.getVersion().toString());
        // An EMBEDDED compile needs a build-scoped runtime owner, not daemon-global static state.
        // Registering the shared service here keeps it available to launcher tasks without
        // forcing any particular execution mode to use it until execution time.
        this.embeddedRuntimeService = project.getGradle().getSharedServices()
            .registerIfAbsent(EMBEDDED_RUNTIME_SERVICE_NAME, EmbeddedRuntimeBuildService.class, spec -> {
            });
        // so that Gradle closes it only once no task needs it
        usesService(embeddedRuntimeService);
    }

    protected abstract void executeTask();

    /**
     * Check if verbose logging is enabled for launcher tasks.
     * Checks (in order):
     * <ol>
     *   <li>Gradle --info/--debug flags (logger level)</li>
     *   <li>Project property: xtcPluginOverrideVerboseLogging=true</li>
     *   <li>Task/extension configuration: verbose = true</li>
     * </ol>
     */
    public boolean hasVerboseLogging() {
        // Gradle log levels take precedence
        if (logger.isInfoEnabled() || logger.isDebugEnabled()) {
            return true;
        }
        // Check global override property (captured at configuration time)
        if (overrideVerboseLogging) {
            return true;
        }
        // Check task-specific verbose setting
        return verbose.get();
    }

    @Internal
    protected E getExtension() {
        return ext;
    }

    /**
     * The javatools jar, as a classpath: Gradle then compares its contents through the project's
     * runtime classpath normalization, which ignores the commit and branch it records for
     * {@code xtc --version} (see {@link XtcProjectDelegate}).
     */
    @Classpath
    public FileCollection getInputXtcJavaToolsConfig() {
        return javaToolsConfig.get();
    }

    @Classpath
    public FileCollection getInputLauncherRuntimeCandidates() {
        return objects.fileCollection()
            .from(javaToolsConfig.get())
            .from(xdkFileTree.get().matching(pattern -> pattern.include("**/*.jar")));
    }

    public boolean hasStdoutRedirect() {
        return stdoutPath.isPresent();
    }

    public boolean hasStderrRedirect() {
        return stderrPath.isPresent();
    }

    public boolean hasOutputRedirects() {
        return hasStdoutRedirect() || hasStderrRedirect();
    }

    @Input
    @Optional
    public Property<@NotNull String> getStdoutPath() {
        return stdoutPath;
    }

    @Input
    @Optional
    public Property<@NotNull String> getStderrPath() {
        return stderrPath;
    }

    @Override
    public void jvmArg(final Provider<? extends @NotNull String> arg) {
        jvmArgs(objects.listProperty(String.class).value(arg.map(Collections::singletonList)));
    }

    @Override
    public void jvmArgs(final String... args) {
        jvmArgs.addAll(argumentArrayToList(args));
    }

    @Override
    public void jvmArgs(final Iterable<? extends String> args) {
        jvmArgs.addAll(args);
    }

    @Override
    public void jvmArgs(final Provider<? extends @NotNull Iterable<? extends String>> provider) {
        jvmArgs.addAll(provider);
    }

    @Override
    public void setJvmArgs(final Iterable<? extends String> elements) {
        jvmArgs.set(elements);
    }

    @Override
    public void setJvmArgs(final Provider<? extends @NotNull Iterable<? extends String>> provider) {
        jvmArgs.set(provider);
    }

    @Input
    public Property<@NotNull Boolean> getVerbose() {
        return verbose;
    }

    /**
     * Enable verbose output from command line.
     * Example: ./gradlew runXtc --verbose
     */
    @SuppressWarnings("unused")
    @Option(option = "verbose", description = "Enable verbose output")
    public void setVerboseOption(final boolean verbose) {
        this.verbose.set(verbose);
    }

    @Input
    public Property<@NotNull Boolean> getShowVersion() {
        return showVersion;
    }

    /**
     * Show XTC version before execution from command line.
     * Example: ./gradlew runXtc --show-version
     */
    @Option(option = "show-version", description = "Show XTC version before execution")
    public void setShowVersionOption(final boolean showVersion) {
        this.showVersion.set(showVersion);
    }

    @Input
    @Override
    public Property<@NotNull ExecutionMode> getExecutionMode() {
        return executionMode;
    }

    /**
     * Set execution mode from command line.
     * Example: ./gradlew runXtc --mode=detached
     */
    @Option(option = "mode", description = "Execution mode: attached, detached, or embedded (compiles only)")
    public void setExecutionModeOption(final ExecutionMode mode) {
        this.executionMode.set(mode);
    }

    /**
     * Lists available execution modes for command line help.
     */
    @SuppressWarnings("unused")
    @OptionValues("mode")
    public List<ExecutionMode> getAvailableExecutionModes() {
        return List.of(ExecutionMode.values());
    }

    @Optional
    @Input
    public ListProperty<@NotNull String> getJvmArgs() {
        return jvmArgs;
    }

    @Input
    public Property<@NotNull Boolean> getEnableAssertions() {
        return enableAssertions;
    }

    /**
     * Every JVM argument of the launched JVM, as Gradle's {@code allJvmArgs}: {@code -ea} if
     * {@link #getEnableAssertions}, the plugin's own options, then {@link #getJvmArgs}.
     *
     * @return the JVM arguments that the launched JVM gets
     */
    @Internal
    public Provider<@NotNull List<String>> getAllJvmArgs() {
        return enableAssertions.zip(jvmArgs, XtcLauncherDefaults::allJvmArgs);
    }

    /**
     * Returns the source set names captured at configuration time.
     * This is an input because changes to source sets affect the module path.
     */
    @Input
    public List<String> getSourceSetNames() {
        return sourceSetNames.stream().sorted().toList();
    }

    @Internal
    public abstract String getJavaLauncherClassName();

    @Internal
    public Provider<@NotNull Directory> getProjectDirectory() {
        return projectDirectory;
    }

    @Internal
    public Provider<@NotNull Directory> getBuildDirectory() {
        return buildDirectory;
    }

    public File resolveJavaTools() {
        // NOTE: To our utmost satisfaction we note that when building the XDK we bootstrap using the
        // "javatools-<semanticversion>.jar" artifact in the javatools outputs as javatools jar.
        // When we are running manualTests, which have an "xdk" dependency, we correctly grab it
        // from the distribution instead, e.g.: $HOME/src/xvm/manualTests/build/xtc/xdk/lib/javatools.jar
        return XtcJavaToolsRuntime.resolveJavaTools(
                getProjectVersion(),
                getJavaToolsConfiguration(),
                getXdkFileTree(),
                logger
        );
    }

    public XtcLauncherRuntime resolveLauncherRuntime() {
        return XtcJavaToolsRuntime.resolveRuntime(
            getProjectVersion(),
            getJavaToolsConfiguration(),
            getXdkFileTree(),
            logger
        );
    }

    public List<File> resolveFullModulePath() {
        return new ModulePathResolver(
                logger,
                objects,
                xdkContentsDir,
                getModulePathOutputDirs(),
                modulePath,
                getXtcModuleDependencies()
        ).resolveFullModulePath();
    }

    /**
     * @return the output directories on the task's module path, by the name of their source set
     */
    @Internal
    protected Map<String, Provider<@NotNull Directory>> getModulePathOutputDirs() {
        return sourceSetOutputDirs;
    }

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public FileTree getInputXdkContents() {
        return xdkFileTree.get().matching(pattern -> pattern.include("**/*." + XTC_MODULE_FILE_EXTENSION));
    }

    @Optional
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public FileCollection getXtcModuleDependencies() {
        return xtcModuleDependencies.get();
    }

    @Internal
    protected Provider<@NotNull String> getProjectVersion() {
        return projectVersion;
    }

    @Internal
    protected Provider<EmbeddedRuntimeBuildService> getEmbeddedRuntimeService() {
        return embeddedRuntimeService;
    }

    @Internal
    protected Provider<@NotNull FileCollection> getJavaToolsConfiguration() {
        return javaToolsConfig;
    }

    @Internal
    protected Provider<@NotNull FileTree> getXdkFileTree() {
        return xdkFileTree;
    }

    @Optional
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    @Override
    public ConfigurableFileCollection getModulePath() {
        return modulePath;
    }

}
