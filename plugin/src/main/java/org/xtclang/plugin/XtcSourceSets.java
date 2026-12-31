package org.xtclang.plugin;

import static org.gradle.api.tasks.SourceSet.MAIN_SOURCE_SET_NAME;

import static org.xtclang.plugin.XtcPluginConstants.XTC_LANGUAGE_NAME;
import static org.xtclang.plugin.XtcPluginConstants.XTC_SOURCE_FILE_EXTENSION;
import static org.xtclang.plugin.XtcPluginConstants.XTC_SOURCE_SET_DIRECTORY_ROOT_NAME;
import static org.xtclang.plugin.XtcPluginUtils.capitalize;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.file.Directory;
import org.gradle.api.logging.Logger;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.Copy;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.SourceSetOutput;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.internal.DefaultXtcSourceDirectorySet;

/**
 * The XTC part of a project's source sets: their sources, and the directories of their modules and resources.
 */
public final class XtcSourceSets {
    private final Logger logger;

    XtcSourceSets(final Logger logger) {
        this.logger = logger;
    }

    private static String getXtcSourceDirectoryRootPath(final SourceSet sourceSet) {
        return "src/" + sourceSet.getName() + '/' + XTC_SOURCE_SET_DIRECTORY_ROOT_NAME;
    }

    public static Provider<@NotNull Directory> getXtcSourceSetOutputDirectory(final Project project, final SourceSet sourceSet) {
        return project.getLayout().getBuildDirectory().dir(XTC_LANGUAGE_NAME + '/' + sourceSet.getName() + "/lib");
    }

    @SuppressWarnings("UnstableApiUsage")
    public static Provider<@NotNull Directory> getXtcResourceOutputDirectory(final Project project, final SourceSet sourceSet) {
        // Follow the producer's destination property, including later Copy.into(...) overrides.
        final var resources = project.getTasks().named(getProcessResourcesTaskName(sourceSet), Copy.class);
        return resources.flatMap(Copy::getDestinationDirectory);
    }

    static String getProcessResourcesTaskName(final SourceSet sourceSet) {
        return SourceSet.isMain(sourceSet) ? "processXtcResources" : "process" + capitalize(sourceSet.getName()) + "XtcResources";
    }

    @SuppressWarnings("unused")
    public static SourceSet getMainSourceSet(final Project project) {
        return getSourceSets(project).getByName(MAIN_SOURCE_SET_NAME);
    }

    public static SourceSetContainer getSourceSets(final Project project) {
        return getJavaExtensionContainer(project).getSourceSets();
    }

    private XtcSourceDirectorySet createXtcSourceDirectorySet(final String parentName, final String parentDisplayName, final Project project) {
        final String name = parentDisplayName + '.' + XTC_LANGUAGE_NAME;
        final String displayName = parentDisplayName + ' ' + XTC_LANGUAGE_NAME + " source";
        logger.info("[plugin] Creating XTC source directory set from (parentName: {} parentDisplayName: {}, name: {}, displayName: {})",
            parentName, parentDisplayName, name, displayName);

        final ObjectFactory objects = project.getObjects();
        final var xtcSourceDirectorySet = objects.newInstance(DefaultXtcSourceDirectorySet.class, objects.sourceDirectorySet(name, displayName));

        xtcSourceDirectorySet.getFilter().include("**/*" + XTC_SOURCE_FILE_EXTENSION);

        return xtcSourceDirectorySet;
    }

    void createDefaultSourceSets(final Project project) {
        getSourceSets(project).all(sourceSet -> {
            logger.info("[plugin] Creating and adding XTC source directory to inherited Java source set: {}", sourceSet.getName());
            // Create a source directory set named "xtc" for this existing source set.
            final var sourceSetName = sourceSet.getName();
            // Create the xtcSourceDirectorySet
            final var xtcSourceDirectorySet = createXtcSourceDirectorySet(sourceSetName, sourceSetName, project);
            // Create the source set output, so that we can add processed resources and build source code (.xtc module) locations to it.
            final SourceSetOutput output = sourceSet.getOutput();
            // Add the "xtc" source set.
            sourceSet.getExtensions().add(XtcSourceDirectorySet.class, XTC_LANGUAGE_NAME, xtcSourceDirectorySet);
            // Add the directory "src/<sourceSetName>/x" to the source set (convention)
            final var srcDir = getXtcSourceDirectoryRootPath(sourceSet);
            xtcSourceDirectorySet.srcDir(srcDir);
            // Add all sources from the xtc source directory to the sourceSet during resolution.
            sourceSet.getAllSource().source(xtcSourceDirectorySet);
            // Add XTC outputs without replacing Java's resource output directory: the two
            // processing tasks may apply different filters and must not overwrite each other.
            final var outputModules = getXtcSourceSetOutputDirectory(project, sourceSet);
            logger.info("[plugin] Configured sourceSets.{}.outputModules  : {}", sourceSetName, outputModules);
            output.dir(outputModules);
        });
    }

    static JavaPluginExtension getJavaExtensionContainer(final Project project) {
        /*
         * The Java sourceSets and the application of the Java plugin modifies the life cycle.
         * We may have to extend the compileClasspath and runtimeClasspath for the Java plugin
         * with XTC stuff to get the compilation properly hooked up, but this seems to work right now:
         */
        final var container = project.getExtensions().findByType(JavaPluginExtension.class);
        if (container == null) {
            throw new GradleException("[plugin] Internal error; was expected to have a Java extension container.");
        }
        return container;
    }
}
