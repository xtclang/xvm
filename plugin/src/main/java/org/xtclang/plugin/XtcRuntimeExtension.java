package org.xtclang.plugin;

import java.util.List;

import org.gradle.api.Action;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.internal.Injections;

/**
 * This is the "xtcRun" extension. It can be used to set up common runtime
 * behavior on a per-project level, similar to e.g. the "application" configuration
 * in the Gradle built-in plugins. If you want a project to use the default run task
 * semantics, and run a specific sequence of modules, this is where they are specified.
 * <p>
 * As with every other extension, by convention, it should be possible to change, extend
 * or override parts of it on individual run task level, so you should be able to create
 * a specialized run task with, e.g. verbose mode on, even though it's not on for
 * the entire project. You should also be able to create a specialized run task which
 * alters the sequence of modules to run, runs them in parallel with special logic
 * or e.g. on-the-fly compiles things it may need from other places than the current
 * project environment. Of course, if you create non-standard functionality, and it
 * affects inputs or outputs required for a task, it is your responsibility to declare
 * them.
 */
public interface XtcRuntimeExtension extends XtcLauncherTaskExtension {

    /**
     * Run modules on the JIT-to-Java back-end instead of the interpreter, i.e. pass {@code -J} to
     * the launcher. Defaults to {@code false}.
     *
     * <p>The JIT is a work in progress; a module that runs under the interpreter may still fail
     * under the JIT.</p>
     *
     * @return the jit property
     */
    Property<@NotNull Boolean> getJit();

    /**
     * Debug the program with a debugger outside it, such as an IDE's: the launcher's {@code --debug}
     * option, such as {@code connect:127.0.0.1:5005,suspend,token=<token>}. Defaults to the Gradle
     * property {@code xtcDebug}, which an IDE sets when it debugs a run. A {@code DIRECT} run
     * refuses it, since the debugger's agent would run in the Gradle daemon.
     *
     * @return the debug property, unset when the program is not debugged
     */
    Property<@NotNull String> getDebug();

    /**
     * The jar of the debugger's agent, which the launcher loads for {@link #getDebug() debug}, as
     * its {@code agent=} option. Defaults to the Gradle property {@code xtcDebugAgent}.
     *
     * @return the debug agent property, unset when the agent is on the launcher's class path
     */
    Property<@NotNull String> getDebugAgent();

    /**
     * Return the plugin internal representation of a module execution config. This
     * is a tuple with a module name (mandatory), a method name for the execution
     * to start with (defaults to "run"), and a list of arguments to pass to the
     * launcher that performs the execution. The arguments, as per Gradle convention,
     * should be possible to be configured lazily as a provider, so they can be calculated
     * at the time of execution, and not at the time of configuration.
     * <p>
     * TODO: This is not supported everywhere yet, but please feel free to add DSL logic
     *   for that, where you find it missing, and unit tests to make sure it works.
     *
     * @param action Build DSL run module configuration
     * @return XtcRunModule instance
     */
    XtcRunModule module(Action<@NotNull XtcRunModule> action);

    ListProperty<@NotNull XtcRunModule> getModules();

    void moduleName(String name);

    void moduleNames(String... modules);

    void setModules(List<XtcRunModule> modules);

    void setModules(XtcRunModule... modules);

    void setModuleNames(List<String> moduleNames);

    void setModuleNames(String... moduleNames);

    int size();

    /**
     * The injections of every module that the task runs, each {@code name=value}, as {@code xtc run -I} and
     * {@code xtc test -I} take them: a {@code String} that a module injects by the name gets the last value, a
     * {@code List<String>} every value, and an enum or another type made from text, such as {@code Int}, the last
     * value converted. A module's own ({@link XtcRunModule#getInjections}) come after them, and the
     * task's {@code --inject} options last. Names that start with {@code xvm.xunit.} are reserved for xunit, and are
     * refused.
     *
     * @return the injections of every module that the task runs
     */
    ListProperty<@NotNull String> getInjections();

    /**
     * Adds the injection {@code name=value} to {@link #getInjections}, on a task to those of its extension; neither
     * may be null.
     */
    default void inject(final String name, final String value) {
        getInjections().add(Injections.of(name, value));
    }

    /**
     * Whether to run multiple modules in parallel. When true and multiple modules are configured,
     * they will be executed concurrently in separate processes. Defaults to false (sequential execution).
     *
     * @return property controlling parallel execution
     */
    Property<@NotNull Boolean> getParallel();

    /**
     * Does this extension declare any modules to be resolved and executed?
     * @return true if module is empty, with nothing declared, false otherwise.
     */
    default boolean isEmpty() {
        return size() == 0;
    }
}
