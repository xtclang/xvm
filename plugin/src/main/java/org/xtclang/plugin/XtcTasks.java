package org.xtclang.plugin;

import static org.gradle.api.plugins.ApplicationPlugin.APPLICATION_GROUP;
import static org.gradle.api.tasks.SourceSet.MAIN_SOURCE_SET_NAME;

import static org.xtclang.plugin.XtcPluginConstants.PROPERTY_SKIP_ALL_TESTS;
import static org.xtclang.plugin.XtcPluginConstants.PROPERTY_SKIP_TESTS;
import static org.xtclang.plugin.XtcPluginConstants.XDK_CONFIG_NAME_JAVATOOLS_INCOMING;
import static org.xtclang.plugin.XtcPluginConstants.XDK_EXTRACT_TASK_NAME;
import static org.xtclang.plugin.XtcPluginConstants.XDK_VERSION_GROUP_NAME;
import static org.xtclang.plugin.XtcPluginConstants.XDK_VERSION_TASK_NAME;
import static org.xtclang.plugin.XtcPluginConstants.XTC_DEFAULT_RUN_METHOD_NAME_PREFIX;
import static org.xtclang.plugin.XtcPluginConstants.XTC_LANGUAGE_NAME;
import static org.xtclang.plugin.XtcPluginConstants.XTC_TEST_TASK_NAME;
import static org.xtclang.plugin.XtcPluginUtils.capitalize;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gradle.api.Project;
import org.gradle.api.artifacts.ConfigurationContainer;
import org.gradle.api.logging.Logger;
import org.gradle.api.tasks.Copy;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskCollection;
import org.gradle.api.tasks.TaskContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.language.base.plugins.LifecycleBasePlugin;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.internal.DefaultXtcTestExtension;
import org.xtclang.plugin.tasks.XtcCompileTask;
import org.xtclang.plugin.tasks.XtcRunTask;
import org.xtclang.plugin.tasks.XtcTestTask;
import org.xtclang.plugin.tasks.XtcVersionTask;

/**
 * The tasks that the plugin gives a project, their names, and what they depend on.
 */
public final class XtcTasks {
    private final TaskContainer tasks;
    private final ConfigurationContainer configs;
    private final Logger logger;

    private final Map<String, Set<SourceSet>> taskSourceSets = new HashMap<>();

    XtcTasks(final Project project) {
        this.tasks = project.getTasks();
        this.configs = project.getConfigurations();
        this.logger = project.getLogger();
    }

    /**
     * Inherited Java lifecycle task names that XTC has no use for.
     */
    private static final Set<String> HIDDEN_TASK_NAMES = Set.of("jar", "classes");

    private static boolean isHiddenTaskName(final String taskName) {
        return HIDDEN_TASK_NAMES.contains(taskName) || taskName.endsWith("java");
    }

    /**
     * Hide and disable the inherited Java lifecycle tasks that XTC does not use.
     *
     * <p>This reacts to tasks as they are realized rather than iterating the container, which would
     * realize every task in the project during plugin application.
     */
    void hideAndDisableInternalTasks() {
        tasks.configureEach(task -> {
            final var taskName = task.getName();
            if (isHiddenTaskName(taskName)) {
                // TODO: Just recreate a better lifecycle specific to XTC instead. This only adds complexity for now.
                logger.info("[plugin] Hiding and disabling internal task: '{}' (dependencies are still maintained).", taskName);
                task.setGroup(null);
                task.setEnabled(false);
            }
        });
    }

    public static String getCompileTaskName(final SourceSet sourceSet) {
        return sourceSet.getCompileTaskName(XTC_LANGUAGE_NAME);
    }

    public static String getRunTaskName() {
        return XTC_DEFAULT_RUN_METHOD_NAME_PREFIX + capitalize(XTC_LANGUAGE_NAME);
    }

    private static String getClassesTaskName(final SourceSet sourceSet) {
        return SourceSet.isMain(sourceSet) ? "classes" : sourceSet.getName() + "Classes";
    }

    private static String getJavaProcessResourcesTaskName(final SourceSet sourceSet) {
        return SourceSet.isMain(sourceSet) ? "processResources" : "process" + capitalize(sourceSet.getName()) + "Resources";
    }

    /**
     * Create a compile task with a source set. This subclasses a source task, and will add as source
     * the "xtc" extension of a source set, regardless of its name, e.g. sourceSets.main.xtc.
     * TODO: Resources?
     */
    TaskProvider<@NotNull XtcCompileTask> createCompileTask(final SourceSet sourceSet, final Project project) {
        final var compileTaskName = getCompileTaskName(sourceSet);
        final var compileTask = tasks.register(compileTaskName, XtcCompileTask.class, project, sourceSet);
        final var processResourcesTaskName = XtcSourceSets.getProcessResourcesTaskName(sourceSet);
        final var processResourcesTask = tasks.register(processResourcesTaskName, Copy.class);
        final var classesTaskName = getClassesTaskName(sourceSet);
        final var classesTask = tasks.named(classesTaskName);

        // In Java, the classes task would depend on process resources. In XTC, it depends on the compile task, and the compile
        // task needs to work with the output of process resources, so for XTC we attach the process resources task for this source
        // set as a dependency to the compile task instead of to the classes task, which is the "assemble" for Java compilation.
        // Capture values at configuration time for configuration cache compatibility
        final var sourceSetName = sourceSet.getName();
        final var resources = sourceSet.getResources();
        // Resolve output directory without capturing SourceSet reference
        final var outputDir = project.getLayout().getBuildDirectory().dir(XTC_LANGUAGE_NAME + '/' + sourceSetName + "/resources");

        processResourcesTask.configure(task -> {
            task.setDescription("Processes XTC resources for the " + sourceSetName + " source set.");
            // Keep source roots and include/exclude filters live until execution.
            task.from(resources);
            task.into(outputDir);
        });
        // Register after the producer exists; both source-set consumers and the compiler use its output.
        sourceSet.getOutput().dir(XtcSourceSets.getXtcResourceOutputDirectory(project, sourceSet));
        XtcLspModelIntegration.register(project, sourceSet, compileTask, processResourcesTask);

        // Note, the rebuild extension flag is not the same thing as always rerunning this task. The fact that we call
        // the compile task at all, is something we do if any of its inputs have changed, and that effectively means
        // "this is already a rebuild" for the compiler. If we want to rerun the compile task for any reason, we should
        // use the "--rerun-tasks" Gradle options, which ignores up-to-date checks for all tasks.
        compileTask.configure(task -> {
            task.setDescription("Compile an XTC source set, similar to the JavaCompile task for Java.");
            task.dependsOn(XDK_EXTRACT_TASK_NAME);
            task.dependsOn(configs.getByName(XDK_CONFIG_NAME_JAVATOOLS_INCOMING));
            task.setSource(sourceSet.getExtensions().getByType(XtcSourceDirectorySet.class));

            // Without compiler inputs, cached outputs may have been produced by an older compiler;
            // retain local up-to-date checks, but never load or store those outputs in the build cache.
            task.getOutputs().doNotCacheIf("Compiler inputs are not tracked when rebuild is disabled",
                candidate -> !((XtcCompileTask) candidate).getRebuild().get());

            // Every other source set should depend on main source set compilation, as it sees main's output
            // This mirrors Java's behavior where testCompileJava depends on compileJava
            if (!MAIN_SOURCE_SET_NAME.equals(sourceSet.getName())) {
                final var mainCompileTaskName = getCompileTaskName(XtcSourceSets.getSourceSets(project).getByName(MAIN_SOURCE_SET_NAME));
                task.dependsOn(mainCompileTaskName);
                logger.info("[plugin] Added dependency: {} -> {}", compileTaskName, mainCompileTaskName);
            }
        });

        // Find the "classes" task in the Java build life cycle that we reuse, and set the dependency correctly. This should
        // wire in process resources too, but for some reason it seems to work differently. Basically this goes to the
        // "assemble" task, but we want to reuse some of the Java life cycle internally.
        classesTask.configure(task -> task.dependsOn(compileTask));

        logger.info("[plugin] Mapping source set to compile task: {} -> {}", sourceSet.getName(), compileTaskName);
        logger.info("[plugin] Registered and configured source set for compile task '{}' -> sourceSet: {}", compileTaskName, sourceSet.getName());

        // Register the compile task as belonging to a specific source set.
        final var sourceSets = taskSourceSets.computeIfAbsent(compileTaskName, _ -> new HashSet<>());
        sourceSets.add(sourceSet);

        logger.info("[plugin] Registered and configured compile task for sourceSet: {}", sourceSet.getName());

        return compileTask;
    }

    /**
     * Create the XTC run task. If there are no explicit modules in the xtcRun config, we don't create it,
     * or we log an error or something. The run task will depend on the compile task, and make sure an XTC
     * module in the source set is compiled.
     */
    void createDefaultRunTask(final Project project) {
        final var runTaskName = getRunTaskName();
        // The run task depends on all compile tasks, for all source sets these days.
        final var compileTaskNames = XtcSourceSets.getSourceSets(project).stream().map(sourceSet -> sourceSet.getCompileTaskName(XTC_LANGUAGE_NAME));
        final var runTask = tasks.register(runTaskName, XtcRunTask.class, project);
        runTask.configure(task -> {
            task.setGroup(APPLICATION_GROUP);
            task.setDescription("Run an XTC program with a configuration supplying the module path(s).");
            // Run tasks have side effects and should never be UP-TO-DATE or cached (like JavaExec)
            task.considerNeverUpToDate();
            logger.info("[plugin] Configured, dependency to tasks: {} -> {}", XDK_EXTRACT_TASK_NAME, compileTaskNames);
        });
        logger.info("[plugin] Created task: '{}'", runTask.getName());
    }

    /**
     * Create the XTC test task. This task runs xunit tests for XTC modules.
     * The test task depends on compile tasks and is wired into the Gradle check lifecycle.
     * <p>
     * The task can be skipped by setting the project property {@code -PskipXtcTests}.
     * <p>
     * <b>Lifecycle Design Note:</b> We intentionally wire {@code testXtc} to the {@code check}
     * task rather than making the Java plugin's {@code test} task depend on it. This provides
     * granularity for projects that have both Java and XTC tests:
     * <ul>
     *   <li>{@code ./gradlew testXtc} - runs only XTC tests</li>
     *   <li>{@code ./gradlew test} - runs only Java tests</li>
     *   <li>{@code ./gradlew check} or {@code ./gradlew build} - runs both</li>
     * </ul>
     */
    void createDefaultTestTask(final Project project) {
        final var compileTaskNames = XtcSourceSets.getSourceSets(project).stream()
            .map(sourceSet -> sourceSet.getCompileTaskName(XTC_LANGUAGE_NAME))
            .toList();

        // Capture skip properties at configuration time for configuration cache compatibility
        final boolean skipTests = project.hasProperty(PROPERTY_SKIP_TESTS);
        final boolean skipAllTests = project.hasProperty(PROPERTY_SKIP_ALL_TESTS);
        final boolean shouldSkip = skipTests || skipAllTests;

        final var testTask = tasks.register(XTC_TEST_TASK_NAME, XtcTestTask.class, project);
        testTask.configure(task -> {
            task.setGroup(LifecycleBasePlugin.VERIFICATION_GROUP);
            task.setDescription("Run XTC xunit tests. Skip with -P" + PROPERTY_SKIP_TESTS + " or -P" + PROPERTY_SKIP_ALL_TESTS + ".");
            // NOTE: do not set task.getFailOnTestFailure().convention(...) here.
            // The task's constructor already wires its convention to the
            // xtcTest extension's failOnTestFailure property; setting another
            // convention at registration time replaces that wiring, which
            // breaks the `xtcTest { failOnTestFailure = ... }` DSL. The
            // default value comes from DefaultXtcTestExtension (true).
            task.dependsOn(compileTaskNames);
            task.onlyIf(t -> !shouldSkip);
            if (shouldSkip) {
                final String flag = skipAllTests ? PROPERTY_SKIP_ALL_TESTS : PROPERTY_SKIP_TESTS;
                logger.lifecycle("[plugin] XTC tests will be skipped (-P{} is set)", flag);
            }
            logger.info("[plugin] Configured test task with dependency on: {}", compileTaskNames);
        });

        // Wire testXtc into the check lifecycle (not the Java test task - see Javadoc above)
        tasks.named(LifecycleBasePlugin.CHECK_TASK_NAME).configure(checkTask ->
            checkTask.dependsOn(testTask)
        );

        logger.info("[plugin] Created task: '{}'", testTask.getName());
    }

    /**
     * Static method to register the version task without capturing any instance state.
     * This ensures configuration cache compatibility by preventing lambda capture of non-serializable objects.
     *
     * @param tasks the task container
     * @param xdkVersion the XDK version string
     * @param semanticVersion the semantic version string
     * @param verboseLogging whether verbose logging is enabled
     */
    static void registerVersionTask(final TaskContainer tasks, final String xdkVersion, final String semanticVersion, final boolean verboseLogging) {
        tasks.register(XDK_VERSION_TASK_NAME, XtcVersionTask.class, task -> {
            task.setGroup(XDK_VERSION_GROUP_NAME);
            task.setDescription("Display XTC version for project, and sanity check its application.");
            task.getXdkVersion().set(xdkVersion);
            task.getSemanticVersion().set(semanticVersion);
            task.getVerboseLogging().set(verboseLogging);
        });
    }

    /**
     * Configures all XtcRunTask instances to depend on the XDK extract task and all compile tasks.
     * This ensures that run tasks can only execute after the XDK is extracted and all sources are compiled.
     *
     * @param compileTasks the collection of all XtcCompileTask instances in the project
     */
    void configureRunTaskDependencies(final TaskCollection<@NotNull XtcCompileTask> compileTasks) {
        tasks.withType(XtcRunTask.class).configureEach(runTask -> {
            runTask.dependsOn(XDK_EXTRACT_TASK_NAME);
            runTask.dependsOn(compileTasks);
            logger.info("[plugin] XtcRunTask named '{}': added dependency on: '{}' and '{}'",
                runTask.getName(), XDK_EXTRACT_TASK_NAME, compileTasks.getNames());
        });
    }

    /**
     * Configures compile tasks to depend on their associated resource processing tasks.
     * For each compile task, this method looks up the source sets associated with that task
     * and adds dependencies on both XTC and Java resource processing tasks for those source sets.
     * <p>
     * TODO: Increase granularity for the dependencies, so that we have an xtc equivalent of the "classes" task,
     *   probably a "modules" and "&lt;sourceSetName&gt;Modules" task when getting rid of the Java base plugin.
     *
     * @param compileTasks the collection of all XtcCompileTask instances in the project
     */
    void configureCompileTaskResourceDependencies(final TaskCollection<@NotNull XtcCompileTask> compileTasks) {
        // note: configureEach, not forEach. forEach realizes every compile task during plugin
        // application, which both defeats task configuration avoidance and freezes everything
        // XtcCompileTask's constructor captures - source set directories, resolved output and
        // resource directories, and the module dependency configurations - before the build script
        // has run at all, since a Kotlin DSL "plugins {}" block precedes everything else in it.
        compileTasks.configureEach(task -> {
            final Set<SourceSet> sourceSets = taskSourceSets.get(task.getName());
            if (sourceSets == null || sourceSets.isEmpty()) {
                logger.warn("[plugin] WARNING: No specific source set associated with compile task '{}'.", task.getName());
            } else {
                sourceSets.forEach(sourceSet -> {
                    final var processResourcesTasks = List.of(XtcSourceSets.getProcessResourcesTaskName(sourceSet), getJavaProcessResourcesTaskName(sourceSet));
                    logger.info("[plugin] Adding resource dependency for compile task '{}' -> ({}, resource tasks: {})",
                        task.getName(), sourceSets, processResourcesTasks);
                    task.dependsOn(processResourcesTasks);
                });
            }
        });
    }
}
