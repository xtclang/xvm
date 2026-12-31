package org.xtclang.plugin;

import static org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE;
import static org.gradle.api.attributes.Category.LIBRARY;
import static org.gradle.api.attributes.LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE;
import static org.gradle.api.tasks.SourceSet.MAIN_SOURCE_SET_NAME;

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
import static org.xtclang.plugin.XtcPluginConstants.XTC_LANGUAGE_NAME;
import static org.xtclang.plugin.XtcPluginConstants.XTC_MODULE_FILE_EXTENSION;
import static org.xtclang.plugin.XtcPluginUtils.capitalize;

import java.util.List;

import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.ConfigurationContainer;
import org.gradle.api.artifacts.ModuleVersionSelector;
import org.gradle.api.artifacts.type.ArtifactTypeDefinition;
import org.gradle.api.attributes.Category;
import org.gradle.api.attributes.LibraryElements;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.logging.Logger;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskContainer;
import org.gradle.api.tasks.bundling.Zip;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.tasks.XtcExtractXdkTask;

/**
 * The configurations of a project that hold and publish XTC modules, their sources, and the XDK.
 */
public final class XtcConfigurations {
    private final XtcTasks xtcTasks;
    private final TaskContainer tasks;
    private final ConfigurationContainer configs;
    private final ObjectFactory objects;
    private final Logger logger;

    /**
     * @param xtcTasks makes the compile task of each source set, with the source set's configurations
     */
    XtcConfigurations(final Project project, final XtcTasks xtcTasks) {
        this.xtcTasks = xtcTasks;
        this.tasks = project.getTasks();
        this.configs = project.getConfigurations();
        this.objects = project.getObjects();
        this.logger = project.getLogger();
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
    void registerModuleApiTransform(final Project project) {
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

    void createXtcDependencyConfigs(final Project project) {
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
            task.getOutputXtcModules().set(getXdkContentsDir(project));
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
            final var location = getXdkContentsDir(project);
            artifactHandler.add(XDK_CONFIG_NAME_CONTENTS, location, artifact -> {
                logger.info("[plugin] Adding outgoing XDK contents artifact to project {} ({}) builtBy {} (dir).",
                    project.getName(), location.get(), extractTask.getName());
                artifact.builtBy(extractTask);
                artifact.setType(ArtifactTypeDefinition.DIRECTORY_TYPE);
            });
        });
    }

    void createResolutionStrategy() {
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
}
