package org.xtclang.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.gradle.testfixtures.ProjectBuilder;

import org.junit.jupiter.api.Test;

/**
 * The model by which a language server finds the plugin's export, by the name and method that the server asks for.
 */
class XtcLspExportModelTest {
    @Test
    void anyProjectOfTheBuildAnswersWithTheRootProjectsPath() {
        final var root = ProjectBuilder.builder().build();
        final var project = ProjectBuilder.builder().withParent(root).withName("app").build();
        final var model = new XtcLspExportModel();
        assertTrue(model.canBuild("org.xvm.lsp.gradle.ExportTask"));
        assertFalse(model.canBuild("org.gradle.tooling.model.GradleProject"));
        final var export = (XtcLspExportModel.Export) model.buildAll(XtcLspExportModel.NAME, project);
        assertEquals(":", export.getRootPath());
    }
}
