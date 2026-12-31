package org.xtclang.plugin;

import static org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE;
import static org.gradle.api.attributes.Category.LIBRARY;
import static org.gradle.api.attributes.LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE;
import static org.gradle.api.tasks.SourceSet.MAIN_SOURCE_SET_NAME;

import static org.xtclang.plugin.XtcPluginConstants.PLUGIN_BUILD_INFO_FILENAME;
import static org.xtclang.plugin.XtcPluginConstants.PROPERTY_DEFAULT_EXECUTION_MODE;
import static org.xtclang.plugin.XtcPluginConstants.PROPERTY_DEFAULT_REBUILD;
import static org.xtclang.plugin.XtcPluginConstants.PROPERTY_VERBOSE_LOGGING_OVERRIDE;
import static org.xtclang.plugin.XtcPluginConstants.UNSPECIFIED;
import static org.xtclang.plugin.XtcPluginConstants.XDK_CONFIG_NAME_ARTIFACT_JAVATOOLS_JAR;
import static org.xtclang.plugin.XtcPluginConstants.XDK_CONFIG_NAME_CONTENTS;
import static org.xtclang.plugin.XtcPluginConstants.XDK_CONFIG_NAME_INCOMING;
import static org.xtclang.plugin.XtcPluginConstants.XDK_CONFIG_NAME_INCOMING_ZIP;
import static org.xtclang.plugin.XtcPluginConstants.XDK_CONFIG_NAME_JAVATOOLS_INCOMING;
import static org.xtclang.plugin.XtcPluginConstants.XDK_CONFIG_NAME_JAVATOOLS_OUTGOING;
import static org.xtclang.plugin.XtcPluginConstants.XDK_EXTRACT_TASK_NAME;
import static org.xtclang.plugin.XtcPluginConstants.XDK_LIBRARY_ELEMENT_TYPE;
import static org.xtclang.plugin.XtcPluginConstants.XDK_LIBRARY_ELEMENT_TYPE_XDK_CONTENTS;
import static org.xtclang.plugin.XtcPluginConstants.XTC_CONFIG_NAME_INCOMING;
import static org.xtclang.plugin.XtcPluginConstants.XTC_CONFIG_NAME_OUTGOING;
import static org.xtclang.plugin.XtcPluginConstants.XTC_EXTENSION_NAME_COMPILER;
import static org.xtclang.plugin.XtcPluginConstants.XTC_EXTENSION_NAME_RUNTIME;
import static org.xtclang.plugin.XtcPluginConstants.XTC_EXTENSION_NAME_TEST;
import static org.xtclang.plugin.XtcPluginConstants.XTC_LANGUAGE_NAME;
import static org.xtclang.plugin.XtcPluginConstants.XTC_MODULE_FILE_EXTENSION;
import static org.xtclang.plugin.XtcPluginUtils.capitalize;

import java.net.URL;
import java.util.List;

import org.gradle.StartParameter;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.ConfigurationContainer;
import org.gradle.api.artifacts.ModuleVersionSelector;
import org.gradle.api.artifacts.type.ArtifactTypeDefinition;
import org.gradle.api.attributes.Category;
import org.gradle.api.attributes.LibraryElements;
import org.gradle.api.component.AdhocComponentWithVariants;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.ProjectLayout;
import org.gradle.api.logging.Logger;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskCollection;
import org.gradle.api.tasks.TaskContainer;
import org.gradle.api.tasks.bundling.Zip;
import org.gradle.jvm.toolchain.JavaLanguageVersion;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.internal.DefaultXtcCompilerExtension;
import org.xtclang.plugin.internal.DefaultXtcExtension;
import org.xtclang.plugin.internal.DefaultXtcRuntimeExtension;
import org.xtclang.plugin.internal.DefaultXtcTestExtension;
import org.xtclang.plugin.internal.XtcLauncherDefaults;
import org.xtclang.plugin.tasks.XtcCompileTask;
import org.xtclang.plugin.tasks.XtcExtractXdkTask;

// Plugin TODO: Implement test task with java like semantics tied to life cycle check.
// Plugin TODO: Unify launchers under ServerLoader to get rid of brittle bridge crap.

/**
 * Delegate class for the Gradle XTC Plugin in a project context.
 */
public class XtcProjectDelegate {

    protected final String projectName;
    protected final ObjectFactory objects;
    protected final Logger logger;
    protected final StartParameter startParameter;
    protected final ConfigurationContainer configs;
    protected final AdhocComponentWithVariants component;
    protected final TaskContainer tasks;
    protected final ProjectLayout layout;
    protected final boolean overrideVerboseLogging;
    private final XtcSourceSets sourceSets;
    private final XtcTasks xtcTasks;

    // Cached XDK version and semantic version read from plugin-build-info.properties (read once at construction)
    private final String xdkVersion;
    private final String xdkSemanticVersion;

    @SuppressWarnings("unused")
    public XtcProjectDelegate(final Project project) {
        this(project, null);
    }

    public XtcProjectDelegate(final Project project, final AdhocComponentWithVariants component) {
        this.projectName = project.getName();
        this.objects = project.getObjects();
        this.layout = project.getLayout();
        this.startParameter = project.getGradle().getStartParameter();
        this.configs = project.getConfigurations();
        this.logger = project.getLogger();
        // Even if we add tasks later, this refers to a task container, so it's fine to initialize it here, and it can be final
        this.tasks = project.getTasks();
        this.component = component;
        this.sourceSets = new XtcSourceSets(logger);
        this.xtcTasks = new XtcTasks(project);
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
        createXtcDependencyConfigs(project);
        registerModuleApiTransform(project);

        xtcTasks.createDefaultRunTask(project);
        xtcTasks.createDefaultTestTask(project);

        // Configure task dependencies
        final TaskCollection<@NotNull XtcCompileTask> compileTasks = tasks.withType(XtcCompileTask.class);
        xtcTasks.configureRunTaskDependencies(compileTasks);
        xtcTasks.configureCompileTaskResourceDependencies(compileTasks);

        createResolutionStrategy();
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

    // Configuration name for incoming dependencies, like xtcModule.
    public static String incomingXtcModuleDependencies(final SourceSet sourceSet) {
        return incomingXtcModuleDependencies(sourceSet.getName());
    }

    // Configuration name for incoming dependencies, like xtcModule (by source set name).
    public static String incomingXtcModuleDependencies(final String sourceSetName) {
        return MAIN_SOURCE_SET_NAME.equals(sourceSetName) ? XTC_CONFIG_NAME_INCOMING : XTC_CONFIG_NAME_INCOMING + capitalize(sourceSetName);
    }

    /**
     * The APIs of the modules of an incoming module configuration, which a compile depends on in place of the
     * modules (see {@link XtcModuleApiTransform}).
     */
    public static FileCollection moduleApis(final Configuration config) {
        return config.getIncoming().artifactView(view -> view.attributes(attributes ->
            attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, XtcModuleApiTransform.ARTIFACT_TYPE))).getFiles();
    }

    /**
     * Turn module directories and module files into the modules' APIs when a compile asks for them, with the
     * javatools that the compile uses.
     */
    private void registerModuleApiTransform(final Project project) {
        final var xdkJars = project.files(getXdkContentsDir(project))
            .builtBy(tasks.named(XDK_EXTRACT_TASK_NAME))
            .getAsFileTree()
            .matching(pattern -> pattern.include("**/*.jar"));
        final var javaTools = project.files(configs.named(XDK_CONFIG_NAME_JAVATOOLS_INCOMING), xdkJars);
        for (final String from : List.of(ArtifactTypeDefinition.DIRECTORY_TYPE, XTC_MODULE_FILE_EXTENSION)) {
            project.getDependencies().registerTransform(XtcModuleApiTransform.class, spec -> {
                spec.getFrom().attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, from);
                spec.getTo().attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, XtcModuleApiTransform.ARTIFACT_TYPE);
                spec.parameters(parameters -> parameters.getJavaTools().from(javaTools));
            });
        }
    }

    @SuppressWarnings("unused")
    static String outgoingXtcModules(final SourceSet sourceSet) {
        return SourceSet.isMain(sourceSet) ? XTC_CONFIG_NAME_OUTGOING : XTC_CONFIG_NAME_OUTGOING + capitalize(sourceSet.getName());
    }

    public static Provider<@NotNull Directory> getXdkContentsDir(final Project project) {
        return project.getLayout().getBuildDirectory().dir("xtc/xdk/lib");
    }

    public Provider<@NotNull Directory> getXdkContentsDir() {
        return layout.getBuildDirectory().dir("xtc/xdk/lib");
    }

    private void createVersioningTasks() {
        XtcTasks.registerVersionTask(tasks, getXdkVersion(), getXdkSemanticVersion(), hasVerboseLogging());
    }

    private void createXtcDependencyConfigs(final Project project) {
        createXdkDependencyConfigs(project);
        createJavaToolsConfig(); // Ensure javatools config exists before tasks are created
        XtcSourceSets.getSourceSets(project).all(sourceSet -> createXtcDependencyConfigs(sourceSet, project));
    }

    // Attributes for anything that consumes xtc files from external projects
    // Consumer configs always use the base "xtc" element to consume main outputs
    private void addXtcModuleConsumerAttributes(final Configuration config) {
        config.attributes(it -> {
            it.attribute(CATEGORY_ATTRIBUTE, objects.named(Category.class, LIBRARY));
            it.attribute(LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.class, XTC_LANGUAGE_NAME));
        });
    }

    // Attributes for anything that produces xtc files from this project
    // Producer configs use "xtc" for main and "xtc-test" for test source sets
    private void addXtcModuleProducerAttributes(final Configuration config) {
        config.attributes(it -> {
            it.attribute(CATEGORY_ATTRIBUTE, objects.named(Category.class, LIBRARY));
            it.attribute(LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.class, xtcModuleLibraryElementName(config)));
        });
    }

    // Attributes for anything that consumes or produces xtc files / javatools.jar from/to a directory
    private void addXdkContentsAttributes(final Configuration config) {
        config.attributes(it -> {
            it.attribute(CATEGORY_ATTRIBUTE, objects.named(Category.class, LIBRARY));
            it.attribute(LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.class, XDK_LIBRARY_ELEMENT_TYPE_XDK_CONTENTS));
        });
    }

    private void addJavaToolsContentsAttributes(final Configuration config) {
        config.attributes(it -> {
            it.attribute(CATEGORY_ATTRIBUTE, objects.named(Category.class, LIBRARY));
            it.attribute(LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.class, XDK_CONFIG_NAME_ARTIFACT_JAVATOOLS_JAR));
        });
    }

    private void createXtcDependencyConfigs(final SourceSet sourceSet, final Project project) {
        final var compileTask = xtcTasks.createCompileTask(sourceSet, project);
        //final var runAllTask = createRunTask(sourceSet, XtcRunAllTask.class);

        logger.info("[plugin] Created compile task for sourceSet '{}' -> '{}'.", sourceSet.getName(), compileTask.getName());

        final var xtcModuleConsumerConfig = incomingXtcModuleDependencies(sourceSet);
        final var xtcModuleProducerConfig = outgoingXtcModules(sourceSet);

        final var xtcModule = configs.register(xtcModuleConsumerConfig, config -> {
            config.setDescription(
                "Configuration that contains location of the .xtc file created by other entities, so that they can be declared as dependencies.");
            config.setCanBeResolved(true);
            config.setCanBeConsumed(false);
            addXtcModuleConsumerAttributes(config);
        });
        logger.info("[plugin] Created config '{}'", xtcModule.getName());

        // Every other source set should automatically depend on main source set output
        // This mirrors Java's behavior where test compilation can see main classes
        if (!MAIN_SOURCE_SET_NAME.equals(sourceSet.getName())) {
            final var mainSourceSet = XtcSourceSets.getSourceSets(project).getByName(MAIN_SOURCE_SET_NAME);
            final var mainOutputDir = XtcSourceSets.getXtcSourceSetOutputDirectory(project, mainSourceSet);
            project.getDependencies().add(xtcModuleConsumerConfig, project.files(mainOutputDir));
            logger.info("[plugin] Added main source set output to {}: {}", xtcModuleConsumerConfig, mainOutputDir);
        }

        final var xtcModuleProvider = configs.register(xtcModuleProducerConfig, config -> {
            config.setDescription("Configuration that contains location of the .xtc files produced by this project build.");
            config.setCanBeResolved(false);
            config.setCanBeConsumed(true);
            // Extend from the consumer config to expose transitive dependencies
            config.extendsFrom(configs.getByName(xtcModuleConsumerConfig));
            addXtcModuleProducerAttributes(config);
        });
        logger.info("[plugin] Created config '{}' (extends {})", xtcModuleProvider.getName(), xtcModuleConsumerConfig);

        // Tell the system that the system may produce an artifact, which is the output directory for this sourceSet,
        // that will contain all xtc files built by the compile task for this source set. This makes it possible for
        // other entities to declare an xtcModule dependency, which will force the directory to be refreshed to
        // up-to-date artifacts, i.e. xtc module files generated by a compileXtc/compileXtcTest task for someone else's
        // source set.
        project.artifacts(artifactHandler -> {
            // This is already the output of the compile task.
            // But we need to declare this artifact in the xdkModuleProvider if we want someone to use the xtcModule consumer
            // and get the build directory (also forcing it to be built since it depends on the compileTask)
            final var location = XtcSourceSets.getXtcSourceSetOutputDirectory(project, sourceSet);
            final var compileTaskName = XtcTasks.getCompileTaskName(sourceSet);
            artifactHandler.add(xtcModuleProvider.getName(), location, artifact -> {
                logger.info("[plugin] Adding outgoing artifact {}; builtBy {}.", location.get(), compileTaskName);
                // Module artifacts depend on the compile task, not the full build lifecycle.
                // This avoids circular dependencies when tests depend on modules from other projects.
                // Distributions that need complete builds should depend on 'build' task explicitly.
                artifact.builtBy(project.getTasks().named(compileTaskName));
                artifact.setType(ArtifactTypeDefinition.DIRECTORY_TYPE);
            });
        });

        // Sources travel as their own variant, paired with the same source set as the binaries.
        final var sourceElements = configs.register(sourceSet.getName() + "XtcSourcesElements", config -> {
            config.setCanBeResolved(false);
            config.setCanBeConsumed(true);
            config.attributes(attributes -> {
                attributes.attribute(CATEGORY_ATTRIBUTE, objects.named(Category.class, LIBRARY));
                attributes.attribute(LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.class,
                    MAIN_SOURCE_SET_NAME.equals(sourceSet.getName()) ? "xtc-sources" : "xtc-test-sources"));
            });
        });
        final var sourceFiles = sourceSet.getExtensions().getByType(XtcSourceDirectorySet.class);
        final var sourceArchive = tasks.register(sourceSet.getTaskName("", "xtcSources"), Zip.class, task -> {
            task.getArchiveClassifier().set(sourceSet.getName() + "-xtc-sources");
            task.getDestinationDirectory().set(project.getLayout().getBuildDirectory().dir("sources"));
            task.from(sourceFiles);
        });
        project.getArtifacts().add(sourceElements.getName(), sourceArchive);

        // TODO:
        //   Ensure that any produced XTC module files are publishable if we publish the xtcComponent.
        //   There should also be an XTC SoftwareComponent that we know how to publish.
        //   (symmetrical to e.g. jar files and the "java" component). This should be done by adding XTC_COMPONENT_VARIANT_COMPILE
        //    and XTC_COMPONENT_VARIANT runtime, or something like that. With a JavaConfigurationVariantMapping for the xtcModuleProvider.
    }

    private void createXdkDependencyConfigs(final Project project) {
        final var extractTask = tasks.register(XDK_EXTRACT_TASK_NAME, XtcExtractXdkTask.class);

        extractTask.configure(task -> {
            // Configuration-cache safe: constants and build model references only
            task.getInputXdkArchive().from(
                configs.getByName(XDK_CONFIG_NAME_INCOMING_ZIP),
                configs.getByName(XDK_CONFIG_NAME_INCOMING)
            );
            task.getOutputXtcModules().set(getXdkContentsDir());
        });

        configs.register(XDK_CONFIG_NAME_JAVATOOLS_OUTGOING, it -> {
            it.setCanBeConsumed(false);
            it.setCanBeResolved(true);
            it.setDescription("The xdkJavaToolsProvider configuration is used to resolve the javatools.jar from the XDK.");
        });

        // Configuration for anyone needing a zipped artifact of the XDK, because apparently we can't have library elements.
        configs.register(XDK_CONFIG_NAME_INCOMING_ZIP, config -> {
            config.setDescription("Configuration specifying dependencies on a particular XDK distribution.");
            config.setCanBeResolved(true);
            config.setCanBeConsumed(false);
        });

        // Configurations for anyone needing a zipped artifact of the XDK in the includedBuild world, because apparently the library elements are needed.
        configs.register(XDK_CONFIG_NAME_INCOMING, config -> {
            config.setDescription("Configuration specifying dependencies on a particular XDK distribution.");
            // TODO: can we keep the unpacked modules added here as well after unpack task has been run?
            config.setCanBeResolved(true);
            config.setCanBeConsumed(false);
            config.attributes(it -> {
                it.attribute(CATEGORY_ATTRIBUTE, objects.named(Category.class, LIBRARY));
                it.attribute(LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.class, XDK_LIBRARY_ELEMENT_TYPE));
            });
        });

        // This is the consumer side - a dependency for anyone needing the XDK for runtime or compile
        // time stuff. This one wants a directory with the XDK in it.  That directory is built by the
        // extractXdk task, that needs to know where the zip file is.
        //
        // By making contents consume only, and adding a dependency to the extract task from run and
        // config task, we should be able to guarantee that the configuration contains an extracted XDK.
        // We hoped to self-resolve this. This can still possibly be done by adding a resolvable
        // extension to it.
        //
        // "xdkContents" config (resolvable, someone else has created the consumable, likely the XDK build.)
        configs.register(XDK_CONFIG_NAME_CONTENTS, config -> {
            config.setDescription("Configuration that consumes the contents of an XDK, i.e. .xtc module files and javatools.jar");
            config.setCanBeResolved(false); // resolution forces someone to find and unzip an XDK for us.
            config.setCanBeConsumed(true);
            addXdkContentsAttributes(config);
        });

        project.artifacts(artifactHandler -> {
            final var location = getXdkContentsDir();
            artifactHandler.add(XDK_CONFIG_NAME_CONTENTS, location, artifact -> {
                logger.info("[plugin] Adding outgoing XDK contents artifact to project {} ({}) builtBy {} (dir).",
                    projectName, location.get(), extractTask.getName());
                artifact.builtBy(extractTask);
                artifact.setType(ArtifactTypeDefinition.DIRECTORY_TYPE);
            });
        });
    }

    private void createResolutionStrategy() {
        // configureEach, not all: "all" realizes every configuration as soon as it is declared
        configs.configureEach(config -> {
            logger.debug("[plugin] Config '{}'; evaluating dependency resolutions", config.getName());
            config.getResolutionStrategy().eachDependency(dependency -> {
                final var request = dependency.getRequested();
                logger.debug("[plugin] Config '{}'    Requests dependency (artifact: {}, moduleId: {})",
                    config.getName(), requestToNotation(request), request.getModule());
            });
        });
    }

    // TODO: Shouldn't be really just look in our xdkJavaTools (consumer) and the XDK? (And add the XDK to the javatools consumer config?)
    private void createJavaToolsConfig() {
        // TODO: The xdk should be an xdkJavaTools provider. Declare as such in ExtractXdkTask. This should remove a large amount of version handling code.
        final var xdkJavaTools = configs.register(XDK_CONFIG_NAME_JAVATOOLS_INCOMING, config -> {
            config.setDescription("Configuration that resolves and consumes Java bridge/tool dependencies");
            config.setCanBeResolved(true);
            config.setCanBeConsumed(false);
            addJavaToolsContentsAttributes(config);
        });

        logger.info("[plugin] Created {} config and added dependencies.", xdkJavaTools.getName());
    }

    private static String xtcModuleLibraryElementName(final Configuration config) {
        return XTC_LANGUAGE_NAME + (config.getName().contains("Test") ? "-test" : "");
    }

    private static String requestToNotation(final ModuleVersionSelector request) {
        return String.format("%s:%s:%s", request.getGroup(), request.getName(), request.getVersion());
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
