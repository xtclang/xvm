package org.xtclang.plugin;

import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.Input;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.internal.Injections;

public interface XtcRunModule extends Comparable<XtcRunModule> {
    @Input
    Property<@NotNull String> getModuleName();

    @Input
    Property<@NotNull String> getMethodName();

    @Input
    ListProperty<@NotNull String> getModuleArgs();

    default void moduleArg(final String arg) {
        moduleArgs(arg);
    }

    void moduleArg(Provider<? extends @NotNull String> provider);

    void moduleArgs(String... args);

    void moduleArgs(Iterable<? extends String> args);

    void moduleArgs(Provider<? extends @NotNull Iterable<? extends String>> provider);

    @SuppressWarnings("unused")
    void setModuleArgs(Iterable<? extends String> args);

    @SuppressWarnings("unused")
    void setModuleArgs(Provider<? extends @NotNull Iterable<? extends String>> provider);

    /**
     * This module's injections, each {@code name=value}, as {@code xtc run -I} takes them, after those of the task's
     * extension ({@link XtcRuntimeExtension#getInjections}).
     */
    @Input
    ListProperty<@NotNull String> getInjections();

    /**
     * Adds the injection {@code name=value} to {@link #getInjections}; neither may be null.
     */
    default void inject(final String name, final String value) {
        getInjections().add(Injections.of(name, value));
    }

    boolean hasDefaultMethodName();

    boolean validate();

    String toString(boolean mayResolveProviders);
}
