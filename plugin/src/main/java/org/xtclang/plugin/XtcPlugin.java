package org.xtclang.plugin;

import java.util.Set;

import javax.inject.Inject;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.component.AdhocComponentWithVariants;
import org.gradle.api.component.SoftwareComponentFactory;
import org.gradle.api.plugins.JavaBasePlugin;
import org.gradle.tooling.provider.model.ToolingModelBuilderRegistry;

import org.jetbrains.annotations.NotNull;

@SuppressWarnings("unused")
public class XtcPlugin implements Plugin<@NotNull Project> {
    private static final Set<Class<?>> REQUIRED_PLUGINS = Set.of(
        JavaBasePlugin.class,
        XtcProjectPlugin.class
    );

    @Override
    public void apply(final Project project) {
        final var plugins = project.getPluginManager();
        REQUIRED_PLUGINS.forEach(plugins::apply);
    }

    /**
     * A project scoped XTC plugin. Delegates is state on apply to a project
     * aware plugin delegate, where the main plugin logic exists. This is to
     * maximize final state, and not have to request project information through
     * the Gradle APIs, everywhere.
     */
    @SuppressWarnings("ClassCanBeRecord")
    static class XtcProjectPlugin implements Plugin<@NotNull Project> {
        private final AdhocComponentWithVariants xtcComponent;
        private final ToolingModelBuilderRegistry models;

        @Inject
        XtcProjectPlugin(final SoftwareComponentFactory softwareComponentFactory, final ToolingModelBuilderRegistry models) {
            this.models = models;
            this.xtcComponent = softwareComponentFactory.adhoc(XtcPluginConstants.XTC_COMPONENT_NAME);
        }

        @Override
        public void apply(final @NotNull Project project) {
            new XtcProjectDelegate(project, xtcComponent).apply(project);
            models.register(new XtcLspExportModel());
        }
    }
}
