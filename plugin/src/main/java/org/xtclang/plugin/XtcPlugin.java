package org.xtclang.plugin;

import java.util.Set;

import javax.inject.Inject;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.component.AdhocComponentWithVariants;
import org.gradle.api.component.SoftwareComponentFactory;
import org.gradle.api.plugins.JavaBasePlugin;
import org.gradle.build.event.BuildEventsListenerRegistry;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.runtime.DirectRuntimeBuildService;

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
        private final BuildEventsListenerRegistry buildEvents;

        @Inject
        XtcProjectPlugin(final SoftwareComponentFactory softwareComponentFactory,
                final BuildEventsListenerRegistry buildEvents) {
            this.xtcComponent = softwareComponentFactory.adhoc(XtcPluginConstants.XTC_COMPONENT_NAME);
            this.buildEvents = buildEvents;
        }

        @Override
        public void apply(final @NotNull Project project) {
            // so that every build of the plugin in which a task ends has its runtime service, which ends what earlier builds kept
            buildEvents.onTaskCompletion(DirectRuntimeBuildService.register(project.getGradle()));
            new XtcProjectDelegate(project, xtcComponent).apply(project);
        }
    }
}
