package org.xtclang.plugin.launchers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.gradle.api.GradleException;
import org.gradle.testfixtures.ProjectBuilder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import org.xtclang.plugin.XtcPlugin;
import org.xtclang.plugin.XtcProjectDelegate;
import org.xtclang.plugin.tasks.XtcCompileTask;
import org.xtclang.plugin.tasks.XtcRunTask;
import org.xtclang.plugin.tasks.XtcTestTask;

class LauncherArgumentsTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"1.2.3-SNAPSHOT"})
    void compileVersionIsOptionalInBothLaunchers(final String version) {
        final var project = ProjectBuilder.builder().build();
        project.setVersion("1.0");
        project.getPluginManager().apply(XtcPlugin.class);
        final var task = project.getTasks().named("compileXtc", XtcCompileTask.class).get();
        task.getXtcVersion().set(project.provider(() -> version));

        final var direct = DirectStrategy.createCompileRequest(task);
        final var forked = List.of(new ForkedCommandLineBuilder().buildCompilerArgs(task));
        if (version == null || version.isEmpty()) {
            assertNull(direct.xtcVersion());
            assertFalse(forked.contains("--set-version"));
        } else {
            assertEquals("1.2.3+SNAPSHOT", direct.xtcVersion());
            assertTrue(forked.contains("--set-version"));
            assertEquals(direct.xtcVersion(), forked.get(forked.indexOf("--set-version") + 1));
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"now", "2026-01-01T00:00:00Z"})
    void compileTimestampIsOptionalInBothLaunchers(final String timestamp) {
        final var project = ProjectBuilder.builder().build();
        project.setVersion("1.0");
        project.getPluginManager().apply(XtcPlugin.class);
        final var task = project.getTasks().named("compileXtc", XtcCompileTask.class).get();
        task.getTimestamp().set(project.provider(() -> timestamp));

        final var direct = DirectStrategy.createCompileRequest(task);
        final var forked = List.of(new ForkedCommandLineBuilder().buildCompilerArgs(task));
        if (timestamp == null || timestamp.isEmpty()) {
            assertTrue(direct.timestamp() == null || direct.timestamp().isEmpty());
            assertFalse(forked.contains("--timestamp"));
        } else {
            assertEquals(timestamp, direct.timestamp());
            assertEquals(timestamp, forked.get(forked.indexOf("--timestamp") + 1));
        }
    }

    @Test
    void selectedModuleMethodReachesBothLaunchers() {
        final var project = ProjectBuilder.builder().build();
        project.setVersion("1.0");
        project.getPluginManager().apply(XtcPlugin.class);
        final var task = project.getTasks().named("runXtc", XtcRunTask.class).get();
        final var module = task.module(it -> {
            it.getModuleName().set("Example");
            it.getMethodName().set("verify");
            it.moduleArgs("one", "two");
        });

        final var direct = DirectStrategy.createRunRequest(task, module);
        assertEquals("verify", direct.methodName());
        assertEquals(List.of("one", "two"), direct.moduleArgs());

        final var forked = List.of(new ForkedCommandLineBuilder().buildRunnerArgs(task, module));
        assertTrue(forked.contains("-M"), forked.toString());
        assertEquals("verify", forked.get(forked.indexOf("-M") + 1));
        assertEquals(List.of("Example", "one", "two"), forked.subList(forked.size() - 3, forked.size()));
    }

    @Test
    void injectionsReachBothLaunchersInTheirOrderAndXunitsOwnNamesAreRefused() {
        final var project = ProjectBuilder.builder().build();
        project.setVersion("1.0");
        project.getPluginManager().apply(XtcPlugin.class);
        XtcProjectDelegate.resolveXtcRuntimeExtension(project).inject("greeting", "hello");
        XtcProjectDelegate.resolveXtcTestExtension(project).inject("origin", "test");
        final var run = project.getTasks().named("runXtc", XtcRunTask.class).get();
        final var test = project.getTasks().named("testXtc", XtcTestTask.class).get();
        final var module = run.module(it -> {
            it.getModuleName().set("Example");
            it.inject("greeting", "hi=there");
        });
        run.setCliInjections(List.of("greeting=last"));

        // the extension's, then the module's own, then the command line's, which a String that it injects takes last
        final var expected = List.of("greeting=hello", "greeting=hi=there", "greeting=last");
        assertEquals(expected, DirectStrategy.createRunRequest(run, module).injections());
        final var forked = List.of(new ForkedCommandLineBuilder().buildRunnerArgs(run, module));
        assertEquals(expected, forked.stream().filter(it -> it.startsWith("greeting=")).toList());
        assertEquals("-I", forked.get(forked.indexOf("greeting=hello") - 1));
        assertTrue(forked.indexOf("greeting=last") < forked.indexOf("--no-recompile"), forked.toString());
        // the test task has its own extension's
        final var tested = List.of(new ForkedCommandLineBuilder().buildTestRunnerArgs(test, "ExampleTest", List.of()));
        assertEquals("origin=test", tested.get(tested.indexOf("-I") + 1));

        run.setCliInjections(List.of("xvm.xunit.discovery.test=adds"));
        final var reserved = assertThrows(GradleException.class, () -> run.injectionsOf(module));
        assertTrue(reserved.getMessage().contains("xunit's own"), reserved.getMessage());
        test.setCliInjections(List.of("no-value"));
        final var malformed = assertThrows(GradleException.class, () -> test.injectionsOf(List.of()));
        assertTrue(malformed.getMessage().contains("name=value"), malformed.getMessage());
    }

    @Test
    void debugReachesForkedLaunchersBeforeTheModule() {
        final var project = ProjectBuilder.builder().build();
        project.setVersion("1.0");
        project.getPluginManager().apply(XtcPlugin.class);
        final var run = project.getTasks().named("runXtc", XtcRunTask.class).get();
        final var test = project.getTasks().named("testXtc", XtcTestTask.class).get();
        final var builder = new ForkedCommandLineBuilder();
        assertFalse(List.of(builder.buildRunnerArgs(run, "Example", List.of())).contains("--debug"));

        run.getDebug().set("listen:127.0.0.1:5005");
        final var withoutAgent = List.of(builder.buildRunnerArgs(run, "Example", List.of()));
        assertEquals("listen:127.0.0.1:5005", withoutAgent.get(withoutAgent.indexOf("--debug") + 1));

        for (final XtcRunTask task : List.of(run, test)) {
            task.getDebug().set("connect:127.0.0.1:5005,suspend,token=t");
            task.getDebugAgent().set("/agent.jar");
        }
        final var runArgs = List.of(builder.buildRunnerArgs(run, "Example", List.of()));
        final var testArgs = List.of(builder.buildTestRunnerArgs(test, "ExampleTest", List.of()));
        for (final var args : List.of(runArgs, testArgs)) {
            final int option = args.indexOf("--debug");
            assertTrue(option >= 0, args.toString());
            assertEquals("connect:127.0.0.1:5005,suspend,token=t,agent=/agent.jar", args.get(option + 1));
            assertTrue(option < args.indexOf("--no-recompile"), args.toString());
        }
    }

    @Test
    void testSelectionsAndTheReportReachTheTestRunnerBeforeTheModule() {
        final var project = ProjectBuilder.builder().build();
        project.setVersion("1.0");
        project.getPluginManager().apply(XtcPlugin.class);
        final var test = project.getTasks().named("testXtc", XtcTestTask.class).get();
        final var builder = new ForkedCommandLineBuilder();
        final var plain = List.of(builder.buildTestRunnerArgs(test, "ExampleTest", List.of()));
        assertFalse(plain.contains("-c") || plain.contains("-t") || plain.contains("-p") || plain.contains("-I"), plain.toString());

        test.setTestPackageOption(List.of("tests"));
        test.setTestClassOption(List.of("Inner", "tests.MathTest"));
        test.setTestMethodOption(List.of("Inner.works"));
        test.setTestReportOption("json");
        final var args = List.of(builder.buildTestRunnerArgs(test, "ExampleTest", List.of()));
        final var selections = List.of("-p", "tests", "-c", "Inner", "-c", "tests.MathTest", "-t", "Inner.works");
        final int start = args.indexOf("-p");
        assertEquals(selections, args.subList(start, start + selections.size()), args.toString());
        assertEquals("xvm.xunit.report=json", args.get(args.indexOf("-I") + 1));
        assertTrue(args.indexOf("-I") < args.indexOf("--no-recompile"), args.toString());
        assertEquals("ExampleTest", args.get(args.indexOf("--no-recompile") + 1));
    }
}
