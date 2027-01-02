package org.xvm.lsp.gradle;

/**
 * The model that the Ecstasy plugin gives of a build: the path that its tasks for language servers have in the build
 * tree. Gradle matches it to the plugin's own object by this interface's name and its methods'.
 */
public interface ExportTask {
    /**
     * @return the path of the build's root project in the build tree, which ends with a colon
     */
    String getRootPath();
}
