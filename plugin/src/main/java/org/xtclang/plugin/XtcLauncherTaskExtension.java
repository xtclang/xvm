package org.xtclang.plugin;

import java.io.File;

import org.gradle.api.Named;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;

import org.jetbrains.annotations.NotNull;

import org.xtclang.plugin.launchers.ExecutionMode;

public interface XtcLauncherTaskExtension extends Named {
    /**
     * Additional module path entries (files or directories) to add to the -L flag.
     * This allows specifying custom locations for XTC modules beyond the default
     * source set outputs and xtcModule dependencies.
     *
     * @return the configurable file collection for the module path
     */
    ConfigurableFileCollection getModulePath();

    /**
     * Execution mode for the launcher task.
     * Default is EMBEDDED (a compiler process that is kept) for compiles, and ATTACHED (forked JVM with inherited I/O)
     * for runs and tests.
     *
     * @return the execution mode property
     */
    Property<@NotNull ExecutionMode> getExecutionMode();

    Property<@NotNull Boolean> getShowVersion();

    Property<@NotNull Boolean> getVerbose();

    /**
     * Whether the launched JVM runs with assertions enabled ({@code -ea}), as the {@code enableAssertions} of Gradle's
     * {@code Test} and {@code JavaExec} tasks; by default the build's choice, which enables them. {@link #getJvmArgs}
     * does not hold {@code -ea}, so replacing it never turns assertions off.
     *
     * @return the enable assertions property
     */
    Property<@NotNull Boolean> getEnableAssertions();

    /**
     * The JVM arguments that the build script gives, empty by default: {@link #jvmArgs} adds to them and
     * {@link #setJvmArgs} replaces them, on this extension and on a task alike, as {@code jvmArgs} and
     * {@code setJvmArgs} do on Gradle's own tasks. A task starts from its extension's. The launched JVM gets
     * {@code -ea} if {@link #getEnableAssertions}, then the plugin's own options, then these.
     *
     * @return the JVM arguments property
     */
    ListProperty<@NotNull String> getJvmArgs();

    /**
     * File path pattern for stdout redirection. Supports timestamp placeholder %TIMESTAMP%
     * which expands to yyyyMMddHHmmss format at execution time.
     *
     * <p>Can be set in multiple ways:
     * <pre>
     * // Direct string (supports %TIMESTAMP% placeholder)
     * stdoutPath.set("build/logs/compiler-%TIMESTAMP%.log")
     *
     * // Provider from layout (lazy, configuration cache compatible)
     * stdoutPath.set(layout.buildDirectory.file("logs/output.log").map { it.asFile.absolutePath })
     *
     * // Convenience method with File
     * stdoutPath(project.file("my-output.log"))
     *
     * // Convenience method with Provider&lt;RegularFile&gt;
     * stdoutPath(layout.buildDirectory.file("logs/output.log"))
     * </pre>
     *
     * If not set, stdout will be inherited from the parent process (normal fork), go to the build's log (an embedded
     * compile) or be redirected to a default timestamped log file (detached mode).
     *
     * @return the stdout file path pattern property
     */
    Property<@NotNull String> getStdoutPath();

    /**
     * Convenience method to set stdout from a File.
     * @param file The file to redirect stdout to
     */
    default void stdoutPath(final File file) {
        getStdoutPath().set(file.getAbsolutePath());
    }

    /**
     * Convenience method to set stdout from a Provider&lt;RegularFile&gt;.
     * Useful with layout.buildDirectory.file("path").
     * @param fileProvider The file provider to redirect stdout to
     */
    default void stdoutPath(final Provider<@NotNull RegularFile> fileProvider) {
        getStdoutPath().set(fileProvider.map(f -> f.getAsFile().getAbsolutePath()));
    }

    /**
     * File path pattern for stderr redirection. Supports timestamp placeholder %TIMESTAMP%
     * which expands to yyyyMMddHHmmss format at execution time.
     *
     * <p>Can be set in multiple ways:
     * <pre>
     * // Direct string (supports %TIMESTAMP% placeholder)
     * stderrPath.set("build/logs/errors-%TIMESTAMP%.log")
     *
     * // Provider from layout (lazy, configuration cache compatible)
     * stderrPath.set(layout.buildDirectory.file("logs/errors.log").map { it.asFile.absolutePath })
     *
     * // Convenience method with File
     * stderrPath(project.file("my-errors.log"))
     *
     * // Convenience method with Provider&lt;RegularFile&gt;
     * stderrPath(layout.buildDirectory.file("logs/errors.log"))
     * </pre>
     *
     * If not set, stderr will be inherited from the parent process (normal fork)
     * or redirected to a default timestamped log file (detached mode). A compiler prints its diagnostics to stdout, so
     * an embedded compile leaves this file empty.
     *
     * @return the stderr file path pattern property
     */
    Property<@NotNull String> getStderrPath();

    /**
     * Convenience method to set stderr from a File.
     * @param file The file to redirect stderr to
     */
    default void stderrPath(final File file) {
        getStderrPath().set(file.getAbsolutePath());
    }

    /**
     * Convenience method to set stderr from a Provider&lt;RegularFile&gt;.
     * Useful with layout.buildDirectory.file("path").
     * @param fileProvider The file provider to redirect stderr to
     */
    default void stderrPath(final Provider<@NotNull RegularFile> fileProvider) {
        getStderrPath().set(fileProvider.map(f -> f.getAsFile().getAbsolutePath()));
    }

    default void jvmArg(final String arg) {
        jvmArgs(arg);
    }

    void jvmArg(Provider<? extends @NotNull String> arg);

    /**
     * Adds JVM arguments to {@link #getJvmArgs}, after those it has.
     */
    void jvmArgs(String... args);

    void jvmArgs(Iterable<? extends String> args);

    void jvmArgs(Provider<? extends @NotNull Iterable<? extends String>> provider);

    /**
     * Replaces {@link #getJvmArgs}. The plugin's own options and {@link #getEnableAssertions} stay as they are.
     */
    void setJvmArgs(Iterable<? extends String> elements);

    void setJvmArgs(Provider<? extends @NotNull Iterable<? extends String>> provider);

    @Override
    default @NotNull String getName() {
        return getClass().getSimpleName();
    }
}
