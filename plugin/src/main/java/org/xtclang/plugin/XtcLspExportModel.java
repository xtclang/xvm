package org.xtclang.plugin;

import java.io.Serializable;

import org.gradle.api.Project;
import org.gradle.tooling.provider.model.ToolingModelBuilder;

import org.jetbrains.annotations.NotNull;

/**
 * Tells a language server, by Gradle's Tooling API, that a build has the tasks that export its compiler inputs, and
 * where.
 * Gradle's own model of a project's tasks would configure every task of the build, and fail where one cannot be.
 */
final class XtcLspExportModel implements ToolingModelBuilder {
    // the server's interface, which it asks for and Gradle adapts the answer to
    static final String NAME = "org.xvm.lsp.gradle.ExportTask";

    /**
     * @param rootPath the path of the build's root project in the build tree, which ends with a colon
     */
    record Export(String rootPath) implements Serializable {
        /**
         * @return {@link #rootPath}, by the name that the server's interface has for it
         */
        public String getRootPath() {
            return rootPath;
        }
    }

    @Override
    public boolean canBuild(final @NotNull String modelName) {
        return modelName.equals(NAME);
    }

    @Override
    public @NotNull Object buildAll(final @NotNull String modelName, final @NotNull Project project) {
        final String path = project.getRootProject().getBuildTreePath();
        return new Export(path.endsWith(":") ? path : path + ':');
    }
}
