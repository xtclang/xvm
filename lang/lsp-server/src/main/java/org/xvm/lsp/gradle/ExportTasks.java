package org.xvm.lsp.gradle;

import java.io.Serializable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Objects;

import org.gradle.tooling.BuildAction;
import org.gradle.tooling.BuildController;
import org.gradle.tooling.model.GradleProject;
import org.gradle.tooling.model.gradle.GradleBuild;

/**
 * Finds the builds of a Gradle build tree that have the Ecstasy plugin's export of the compiler's inputs: the tasks
 * named {@code task} of the builds' root projects, by their paths in the build tree, each with the build's directory,
 * and the directories of all the builds.
 *
 * <p>It runs in Gradle's process, which loads this class from the language server, so it uses only Gradle and the JDK.
 */
public final class ExportTasks implements BuildAction<ExportTasks.Found> {
    private static final long serialVersionUID = 1L;

    private final String task;

    public ExportTasks(String task) {
        this.task = task;
    }

    /**
     * The export tasks' paths, with the directories of their builds, and the directories of all builds of the tree.
     */
    public record Found(LinkedHashMap<String, String> tasks, ArrayList<String> builds) implements Serializable {}

    @Override
    public Found execute(BuildController controller) {
        GradleBuild root  = controller.getBuildModel();
        var         found = new Found(new LinkedHashMap<>(), new ArrayList<>());
        var         all   = new ArrayList<GradleBuild>();
        all.add(root);
        all.addAll(root.getEditableBuilds().getAll());
        var builds = new LinkedHashMap<String, GradleBuild>();
        all.forEach(build -> builds.putIfAbsent(build.getBuildIdentifier().getRootDir().getPath(), build));
        found.builds().addAll(builds.keySet());
        builds.forEach((directory, build) -> {
            // a project that has the plugin answers, which the root project need not be
            build.getProjects().getAll().stream()
                    .map(project -> controller.findModel(project, ExportTask.class))
                    .filter(Objects::nonNull).findFirst()
                    .ifPresent(export -> found.tasks().put(export.getRootPath() + task, directory));
        });
        if (found.tasks().isEmpty()) {
            // an older plugin has no such model. This one configures every task of the build
            builds.forEach((directory, build) -> {
                GradleProject project = controller.findModel(build.getRootProject(), GradleProject.class);
                if (project != null) {
                    project.getTasks().stream().filter(each -> each.getName().equals(task))
                            .forEach(each -> found.tasks().put(each.getBuildTreePath(), directory));
                }
            });
        }
        return found;
    }
}
