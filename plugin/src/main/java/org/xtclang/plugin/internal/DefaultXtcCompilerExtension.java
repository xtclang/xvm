package org.xtclang.plugin.internal;

import javax.inject.Inject;

import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.provider.ProviderFactory;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.XtcCompilerExtension;
import org.xtclang.plugin.XtcPluginConstants;
import org.xtclang.plugin.XtcProjectDelegate;
import org.xtclang.plugin.runtime.EmbeddedCompilerSettings;

public abstract class DefaultXtcCompilerExtension extends DefaultXtcLauncherTaskExtension implements XtcCompilerExtension {
    protected final Property<@NotNull Boolean> disableWarnings;
    protected final Property<@NotNull Boolean> strict;
    protected final Property<@NotNull Boolean> hasQualifiedOutputName;
    protected final Property<@NotNull Boolean> hasVersionedOutputName;
    protected final Property<@NotNull String> stamp;
    protected final Property<@NotNull String> timestamp;
    protected final Property<@NotNull Boolean> rebuild;
    protected final Property<@NotNull Boolean> embeddedKeepBetweenBuilds;
    protected final Property<@NotNull String> embeddedMaxHeap;
    private final Property<@NotNull Integer> embeddedMaxKeptProcesses;

    @Inject
    @SuppressWarnings("ConstructorNotProtectedInAbstractClass")
    public DefaultXtcCompilerExtension(final ObjectFactory objects, final ProviderFactory providers) {
        super(objects, providers);
        final Provider<@NotNull String> rebuildDefaultProperty = providers.gradleProperty(XtcPluginConstants.PROPERTY_DEFAULT_REBUILD);
        final boolean rebuildDefaultValue = !rebuildDefaultProperty.isPresent() || Boolean.parseBoolean(rebuildDefaultProperty.get());
        this.rebuild = objects.property(Boolean.class).convention(rebuildDefaultValue);
        this.disableWarnings = objects.property(Boolean.class).convention(false);
        this.strict = objects.property(Boolean.class).convention(false);
        this.hasQualifiedOutputName = objects.property(Boolean.class).convention(false);
        this.hasVersionedOutputName = objects.property(Boolean.class).convention(false);
        this.stamp = objects.property(String.class).convention(XtcProjectDelegate.readXdkVersion());
        this.timestamp = objects.property(String.class);
        this.embeddedKeepBetweenBuilds = objects.property(Boolean.class).convention(
            providers.gradleProperty(XtcPluginConstants.PROPERTY_EMBEDDED_KEEP_BETWEEN_BUILDS)
                .map(EmbeddedCompilerSettings::parseKeepBetweenBuilds)
                .orElse(EmbeddedCompilerSettings.DEFAULT_KEEP_BETWEEN_BUILDS));
        this.embeddedMaxKeptProcesses = objects.property(Integer.class).convention(
            providers.gradleProperty(XtcPluginConstants.PROPERTY_EMBEDDED_MAX_KEPT_PROCESSES)
                .map(EmbeddedCompilerSettings::parseMaxKeptProcesses)
                .orElse(EmbeddedCompilerSettings.DEFAULT_KEPT));
        this.embeddedMaxHeap = objects.property(String.class).convention(
            providers.gradleProperty(XtcPluginConstants.PROPERTY_EMBEDDED_MAX_HEAP));
    }

    @Override
    public Property<@NotNull Boolean> getDisableWarnings() {
        return disableWarnings;
    }

    @Override
    public Property<@NotNull Boolean> getStrict() {
        return strict;
    }

    @Override
    public Property<@NotNull Boolean> getQualifiedOutputName() {
        return hasQualifiedOutputName;
    }

    @Override
    public Property<@NotNull Boolean> getVersionedOutputName() {
        return hasVersionedOutputName;
    }

    @Override
    public Property<@NotNull String> getXtcVersion() {
        return stamp;
    }

    @Override
    public Property<@NotNull String> getTimestamp() {
        return timestamp;
    }

    @Override
    public Property<@NotNull Boolean> getRebuild() {
        return rebuild;
    }

    @Override
    public Property<@NotNull Boolean> getEmbeddedKeepBetweenBuilds() {
        return embeddedKeepBetweenBuilds;
    }

    @Override
    public Property<@NotNull Integer> getEmbeddedMaxKeptProcesses() {
        return embeddedMaxKeptProcesses;
    }

    @Override
    public Property<@NotNull String> getEmbeddedMaxHeap() {
        return embeddedMaxHeap;
    }
}
