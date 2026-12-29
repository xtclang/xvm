package org.xtclang.plugin.internal;

import java.util.Arrays;
import java.util.List;

import javax.inject.Inject;

import org.gradle.api.Action;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.ProviderFactory;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.XtcPluginConstants;
import org.xtclang.plugin.XtcRunModule;
import org.xtclang.plugin.XtcRuntimeExtension;
import org.xtclang.plugin.launchers.ExecutionMode;

public abstract class DefaultXtcRuntimeExtension extends DefaultXtcLauncherTaskExtension implements XtcRuntimeExtension {
    private final ListProperty<@NotNull XtcRunModule> modules;
    private final ListProperty<@NotNull String> injections;
    private final Property<@NotNull Boolean> parallel;
    private final Property<@NotNull Boolean> jit;
    private final Property<@NotNull String> debug;
    private final Property<@NotNull String> debugAgent;

    @Inject
    @SuppressWarnings("ConstructorNotProtectedInAbstractClass")
    public DefaultXtcRuntimeExtension(final ObjectFactory objects, final ProviderFactory providers) {
        super(objects, providers);
        // a build's default of EMBEDDED is for its compiles; one that a run or a test is set to fails it
        executionMode.convention(defaultExecutionMode(providers)
            .map(mode -> mode == ExecutionMode.EMBEDDED ? XtcPluginConstants.DEFAULT_EXECUTION_MODE : mode));
        this.modules = objects.listProperty(XtcRunModule.class).value(List.of());
        this.injections = objects.listProperty(String.class).empty();
        this.parallel = objects.property(Boolean.class).convention(false);
        this.jit = objects.property(Boolean.class).convention(false);
        this.debug = objects.property(String.class).convention(providers.gradleProperty(XtcPluginConstants.PROPERTY_DEBUG));
        this.debugAgent = objects.property(String.class).convention(providers.gradleProperty(XtcPluginConstants.PROPERTY_DEBUG_AGENT));
    }

    @Override
    public Property<@NotNull Boolean> getJit() {
        return jit;
    }

    @Override
    public Property<@NotNull String> getDebug() {
        return debug;
    }

    @Override
    public Property<@NotNull String> getDebugAgent() {
        return debugAgent;
    }

    private XtcRunModule createModule(final String moduleName) {
        final var runModule = objects.newInstance(DefaultXtcRunModule.class);
        runModule.getModuleName().set(moduleName);
        return runModule;
    }

    private XtcRunModule addModule(final XtcRunModule runModule) {
        modules.add(runModule);
        return runModule;
    }

    @Override
    public XtcRunModule module(final Action<@NotNull XtcRunModule> action) {
        final var runModule = objects.newInstance(DefaultXtcRunModule.class);
        action.execute(runModule);
        return addModule(runModule);
    }

    @Override
    public void moduleName(final String name) {
        addModule(createModule(name));
    }

    @Override
    public void moduleNames(final String... names) {
        Arrays.asList(names).forEach(this::moduleName);
    }

    @Override
    public ListProperty<@NotNull XtcRunModule> getModules() {
        return modules;
    }

    @Override
    public ListProperty<@NotNull String> getInjections() {
        return injections;
    }

    @Override
    public void setModuleNames(final List<String> moduleNames) {
        modules.empty();
        moduleNames.forEach(this::moduleName);
    }

    @Override
    public void setModuleNames(final String... moduleNames) {
        setModuleNames(Arrays.asList(moduleNames));
    }

    @Override
    public void setModules(final List<XtcRunModule> modules) {
        this.modules.empty();
        modules.forEach(this::addModule);
    }

    @Override
    public void setModules(final XtcRunModule... modules) {
        setModules(Arrays.asList(modules));
    }

    @Override
    public Property<@NotNull Boolean> getParallel() {
        return parallel;
    }

    @Override
    public int size() {
        return modules.get().size();
    }
}
