package org.xtclang.plugin;

import static org.xtclang.plugin.XtcPluginConstants.PLUGIN_BUILD_INFO_FILENAME;
import static org.xtclang.plugin.XtcPluginConstants.PROPERTY_DEFAULT_EXECUTION_MODE;
import static org.xtclang.plugin.XtcPluginConstants.PROPERTY_DEFAULT_REBUILD;
import static org.xtclang.plugin.XtcPluginConstants.PROPERTY_VERBOSE_LOGGING_OVERRIDE;
import static org.xtclang.plugin.XtcPluginConstants.UNSPECIFIED;
import static org.xtclang.plugin.XtcPluginConstants.XTC_EXTENSION_NAME_COMPILER;
import static org.xtclang.plugin.XtcPluginConstants.XTC_EXTENSION_NAME_RUNTIME;
import static org.xtclang.plugin.XtcPluginConstants.XTC_EXTENSION_NAME_TEST;
import static org.xtclang.plugin.XtcPluginConstants.XTC_LANGUAGE_NAME;

import java.net.URL;
import java.util.List;

import org.gradle.StartParameter;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.component.AdhocComponentWithVariants;
import org.gradle.api.logging.Logger;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.tasks.TaskCollection;
import org.gradle.api.tasks.TaskContainer;
import org.gradle.jvm.toolchain.JavaLanguageVersion;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.internal.DefaultXtcCompilerExtension;
import org.xtclang.plugin.internal.DefaultXtcExtension;
import org.xtclang.plugin.internal.DefaultXtcRuntimeExtension;
import org.xtclang.plugin.internal.DefaultXtcTestExtension;
import org.xtclang.plugin.internal.XtcLauncherDefaults;
import org.xtclang.plugin.tasks.XtcCompileTask;

// Plugin TODO: Implement test task with java like semantics tied to life cycle check.
// Plugin TODO: Unify launchers under ServerLoader to get rid of brittle bridge crap.

/**
 * Delegate class for the Gradle XTC Plugin in a project context.
 */
public class XtcProjectDelegate {

    protected final String projectName;
    protected final Logger logger;
    protected final StartParameter startParameter;
    protected final AdhocComponentWithVariants component;
    protected final TaskContainer tasks;
    protected final boolean overrideVerboseLogging;
    private final XtcSourceSets sourceSets;
    private final XtcTasks xtcTasks;
    private final XtcConfigurations configurations;

    // Cached XDK version and semantic version read from plugin-build-info.properties (read once at construction)
    private final String xdkVersion;
    private final String xdkSemanticVersion;

    @SuppressWarnings("unused")
    public XtcProjectDelegate(final Project project) {
        this(project, null);
    }

    public XtcProjectDelegate(final Project project, final AdhocComponentWithVariants component) {
        this.projectName = project.getName();
        this.startParameter = project.getGradle().getStartParameter();
        this.logger = project.getLogger();
        // Even if we add tasks later, this refers to a task container, so it's fine to initialize it here, and it can be final
        this.tasks = project.getTasks();
        this.component = component;
        this.sourceSets = new XtcSourceSets(logger);
        this.xtcTasks = new XtcTasks(project);
        this.configurations = new XtcConfigurations(project, xtcTasks);
        this.overrideVerboseLogging = Boolean.parseBoolean(String.valueOf(project.findProperty(PROPERTY_VERBOSE_LOGGING_OVERRIDE)));

        // Read XDK version once at construction time and compute semantic version
        this.xdkVersion = readXdkVersionFromBuildInfo();
        this.xdkSemanticVersion = "org.xtclang:xdk:" + xdkVersion;

        // TODO: Fix the JavaTools resolution code, which is a bit hacky right now.
        //   Enable calling the Launcher from the plugin to e.g. verify if an .x file defines a module
        //     instead of relying on "top .x file level"-layout for module definitions.
    }

    /**
     * Get the cached XDK version read from plugin-build-info.properties.
     * This is read once at construction time and cached for the lifetime of the delegate.
     *
     * @return the XDK version
     */
    public String getXdkVersion() {
        return xdkVersion;
    }

    /**
     * Get the cached semantic version for this project.
     * Format: org.xtclang:&lt;projectName&gt;:&lt;xdkVersion&gt;
     * This is computed once at construction time and cached for the lifetime of the delegate.
     *
     * @return the semantic version string
     */
    public String getXdkSemanticVersion() {
        return xdkSemanticVersion;
    }

    public boolean hasVerboseLogging() {
        return switch (startParameter.getLogLevel()) {
            case DEBUG, INFO -> true;
            default -> overrideVerboseLogging;
        };
    }

    /**
     * Read the XDK version from the plugin's build-info.properties resource.
     * This is called once at construction time - use getXdkVersion() to access the cached value.
     *
     * @return the XDK version
     * @throws GradleException if the version cannot be read
     */
    private String readXdkVersionFromBuildInfo() {
        final var version = XtcBuildInfo.readXdkVersion();
        logger.info("[plugin] Read XDK version from {}: {}", PLUGIN_BUILD_INFO_FILENAME, version);
        return version;
    }

    protected static <E> E ensureExtension(final Project project, final String name, final Class<E> clazz) {
        final var exts = project.getExtensions();
        if (exts.findByType(clazz) == null) {
            return exts.create(name, clazz);
        }
        return exts.getByType(clazz);
    }

    /**
     * The javatools jar's build information, which also records the commit and branch it was built from.
     */
    private static final String JAVATOOLS_BUILD_INFO = "build-info.properties";

    private void applyJavaPlugin(final TaskContainer tasks, final Project project) {
        final var pluginManager = project.getPluginManager();
        pluginManager.apply(JavaPlugin.class);

        // Configure Java toolchain to match the JDK version from plugin-build-info.properties
        final var jdkVersion = XtcBuildInfo.readJdkVersion();
        final var javaExtension = XtcSourceSets.getJavaExtensionContainer(project);
        javaExtension.getToolchain().getLanguageVersion().set(JavaLanguageVersion.of(jdkVersion));
        logger.info("[plugin] Configured Java toolchain to JDK {} (from plugin build-info)", jdkVersion);

        // At the moment we piggyback on the extended build LifeCycle provided
        // by the JavaPlugin, as well as the source sets, and other things that
        // should really be language independent in Gradle, but arent (yet).
        // However, tasks like "jar" and similar Java specific tasks, should
        // be invisible to the user, as possible, in order to create less
        // confusion. This is by no means a rare pattern in Gradle plugins,
        // but we still don't have to like it.
        //
        // TODO: Given enough spare cycles, we will probably create our own
        //   our own, fully XTC native, life cycle, with source set, and minimal
        //   changes to semantics where applicable (for example, Java resources
        //   are not compiled into the class file, and are taken from the build
        //   director/processResources task outputs. Changing this little piece
        //   to semantically conform to what XTC does should not be hard, but we
        //   haven't had the cycles to figure out why the changed build graph
        //   from doing that isn't 100% compatible with our builds.
        xtcTasks.hideAndDisableInternalTasks();
        if (hasVerboseLogging()) {
            logger.info("[plugin] XTC plugin executing from location: '{}'", getPluginUrl());
        }
        logDefaults(project);
    }

    /**
     * Log the defaults that the build gives the project's launcher tasks.
     */
    private void logDefaults(final Project project) {
        logger.info("[plugin] Launcher JVM options: {}, assertions enabled by default: {}",
            XtcLauncherDefaults.jvmOptions(), XtcLauncherDefaults.enableAssertions());
        List.of(PROPERTY_DEFAULT_EXECUTION_MODE, PROPERTY_DEFAULT_REBUILD).forEach(property -> {
            final String value = project.getProviders().gradleProperty(property).getOrNull();
            if (value != null) {
                logger.info("[plugin] Default overridden by Gradle property '{}={}'", property, value);
            }
        });
    }

    /**
     * Register a SoftwareComponent for XTC projects. We will use this like
     * components["java"] is currently used for publishing Java artifacts.
     */
    private void createXtcComponents(final Project project) {
        project.getComponents().add(component);
    }

    /**
     * Compare the javatools jar without the commit and branch that its build-info.properties records
     * for {@code xtc --version}. They change with every commit and branch switch, while nothing that
     * compiles or runs modules reads them: tracked, they made every XTC task out of date and every
     * build cache entry unusable after a commit that changed no source. The tasks declare the jar as
     * a classpath, which this runtime classpath normalization applies to.
     */
    private static void ignoreJavaToolsCommit(final Project project) {
        project.getNormalization().getRuntimeClasspath().properties(JAVATOOLS_BUILD_INFO, properties -> {
            properties.ignoreProperty("git.commit");
            properties.ignoreProperty("git.status");
        });
    }

    /**
     * This method, "apply", is a delegate target call for an XTC project delegating plugin
     */
    public void apply(final Project project) {
        applyJavaPlugin(tasks, project);
        ignoreJavaToolsCommit(project);
        createXtcComponents(project);

        // Add xtc extension.
        resolveXtcExtension(project);

        // Ensure extensions for configuring the compiler and the runner exist.
        resolveXtcCompileExtension(project);
        resolveXtcRuntimeExtension(project);
        resolveXtcTestExtension(project);

        // Warn if a project isn't versioned, so that we are sure no skew/version conflicts exist for inter-module
        // dependencies and cross publication. The check waits for the project's evaluation, which reads a version
        // that the build script sets after applying the plugin. Gradle never evaluates the project it creates to
        // generate the accessors of a precompiled script plugin that applies this plugin, so that project, which
        // has no version, gets no warning.
        checkProjectIsVersionedWhenEvaluated(project);
        sourceSets.createDefaultSourceSets(project);
        configurations.createXtcDependencyConfigs(project);
        configurations.registerModuleApiTransform(project);

        xtcTasks.createDefaultRunTask(project);
        xtcTasks.createDefaultTestTask(project);

        // Configure task dependencies
        final TaskCollection<@NotNull XtcCompileTask> compileTasks = tasks.withType(XtcCompileTask.class);
        xtcTasks.configureRunTaskDependencies(compileTasks);
        xtcTasks.configureCompileTaskResourceDependencies(compileTasks);

        configurations.createResolutionStrategy();
        createVersioningTasks();
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + " (plugin: " + getPluginUrl() + ')';
    }

    public URL getPluginUrl() {
        return getClass().getProtectionDomain().getCodeSource().getLocation();
    }

    @SuppressWarnings("UnusedReturnValue")
    public XtcExtension resolveXtcExtension(final Project project) {
        return ensureExtension(project, XTC_LANGUAGE_NAME, DefaultXtcExtension.class);
    }

    public static XtcCompilerExtension resolveXtcCompileExtension(final Project project) {
        // TODO: Separate extensions for separate tasks, or just a global xtcRun applied to all?
        //  Decide later if we are per-sourceSet. It's not necessarily better or something we need.
        return ensureExtension(project, XTC_EXTENSION_NAME_COMPILER, DefaultXtcCompilerExtension.class);
    }

    public static XtcRuntimeExtension resolveXtcRuntimeExtension(final Project project) {
        // TODO: Separate extensions for separate tasks, or just a global xtcRun applied to all?
        //  Decide later if we are per-sourceSet. It's not necessarily better or something we need.
        return ensureExtension(project, XTC_EXTENSION_NAME_RUNTIME, DefaultXtcRuntimeExtension.class);
    }

    public static XtcTestExtension resolveXtcTestExtension(final Project project) {
        return ensureExtension(project, XTC_EXTENSION_NAME_TEST, DefaultXtcTestExtension.class);
    }

    @SuppressWarnings({ "SameParameterValue", "unused" })
    static String locationFor(final Class<?> clazz) {
        return clazz.getProtectionDomain().getCodeSource().getLocation().toString();
    }

    private void createVersioningTasks() {
        XtcTasks.registerVersionTask(tasks, getXdkVersion(), getXdkSemanticVersion(), hasVerboseLogging());
    }

    private void checkProjectIsVersionedWhenEvaluated(final Project project) {
        if (project.getState().getExecuted()) {
            checkProjectIsVersioned(project);
        } else {
            project.afterEvaluate(this::checkProjectIsVersioned);
        }
    }

    private void checkProjectIsVersioned(final Project project) {
        if (UNSPECIFIED.equalsIgnoreCase(project.getVersion().toString())) {
            logger.warn("[plugin] WARNING: Project '{}' has unspecified version.", projectName);
        }
    }
}
