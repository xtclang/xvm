package org.xvm.api.harness;

import java.io.File;
import java.io.IOException;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;

import java.nio.file.Files;
import java.nio.file.Path;

import java.time.Instant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import java.util.concurrent.TimeUnit;

import java.util.stream.Stream;

import org.xvm.api.ModuleCompiler;
import org.xvm.api.ModuleSet;
import org.xvm.api.ModuleSet.Plan;
import org.xvm.api.ModuleSet.SourceModule;
import org.xvm.api.ModuleSetBuild;
import org.xvm.api.ModuleSetBuild.Outcome;

import org.xvm.api.XdkModules;
import org.xvm.asm.Component;
import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.FileStructure;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.compiler.BuildRepository;

import org.xvm.tool.Console;

import org.xvm.util.Severity;

/**
 * Compiles the XDK's libraries in one JVM through {@link ModuleCompiler#compileModuleSet}, times
 * it, and checks what it wrote against what Gradle's build of the same sources wrote. Not a test:
 * it needs the XDK built by Gradle first ({@code ./gradlew xdk:installDist}), and more heap than
 * the test task gives. Its package is not the API's, which the javatools jar seals. From the
 * repository's root, after {@code ./gradlew :javatools:testClasses}:
 *
 * <pre>
 * java -Xmx4g -cp xdk/build/install/xdk/javatools/javatools.jar:javatools/build/classes/java/test \
 *     org.xvm.api.harness.XdkModuleSetHarness . build/module-set-harness all 3
 * </pre>
 *
 * <p>The arguments are the repository's root, a directory to write to, what to compile, and how
 * many times to compile it in the JVM, the first time being the JVM's first. {@code all} compiles
 * every module of the XDK from source, {@code ecstasy.xtclang.org} and {@code mack.xtclang.org}
 * together, with an empty core repository; {@code libraries} compiles the libraries alone, against
 * the {@code ecstasy.xtc} and {@code mack.xtc} that Gradle built. Each module is stamped with the
 * version and the time of Gradle's {@code ecstasy.xtc}. What it reports goes to the {@link Console}
 * it is given, as the launcher's tools report: {@link #main} gives it the default one.
 */
public final class XdkModuleSetHarness {
    private XdkModuleSetHarness() {}

    /**
     * A module of the XDK: its source file, the resource directories Gradle passes for it, and the
     * file Gradle compiled it to.
     */
    private record Library(File source, List<File> resources, File gradle) {}

    public static void main(String[] args) throws IOException {
        if (!run(args, new Console() {})) {
            System.exit(1);
        }
    }

    /**
     * Compile the XDK as {@code args} say, as many times as they say, write what the last compile
     * wrote, and compare it with what Gradle wrote.
     *
     * @param args     the repository's root, a directory to write to, what to compile, and how
     *                 many times
     * @param console  where the harness reports
     *
     * @return true if every compile succeeded
     */
    static boolean run(String[] args, Console console) throws IOException {
        File root = new File(args.length > 0 ? args[0] : ".").getCanonicalFile();
        var out = new File(args.length > 1 ? args[1] : "build/module-set-harness");
        boolean all = !(args.length > 2 && args[2].equals("libraries"));
        int times = args.length > 3 ? Integer.parseInt(args[3]) : 3;

        List<Library> libraries = libraries(root, all);
        ModuleStructure gradleEcstasy = new FileStructure(new File(root, "lib_ecstasy/build/xtc/main/lib/ecstasy.xtc")).getModule();
        ModuleSet.Options options = ModuleSet.Options.DEFAULT.withVersion(gradleEcstasy.getVersion());
        if (gradleEcstasy.getTimestamp() != null) {
            options = options.withTimestamp(Instant.parse(gradleEcstasy.getTimestamp().getValueString()
                    .replaceAll("^.*'(.*)'.*$", "$1")));
        }
        ModuleRepository core = all
                ? new BuildRepository()
                : new DirRepository(new File(root, "lib_ecstasy/build/xtc/main/lib"), true, XdkModules.FAIL_ON_UNREADABLE);

        console.out("%d modules, %s, version %s, %d times".formatted(libraries.size(),
                all ? "all from source" : "libraries against Gradle's ecstasy.xtc", options.version().orElseThrow(), times));
        var compiler = new ModuleCompiler(core);
        ModuleSetBuild last = null;
        for (int time = 1; time <= times; ++time) {
            var errs = new LinkedHashMap<String, ErrorList>();
            List<SourceModule> modules = libraries.stream()
                    .map(library -> {
                        var list = new ErrorList(100);
                        errs.put(library.source().getName(), list);
                        return SourceModule.of(library.source(), library.resources(), list);
                    })
                    .toList();
            var timer = new Timer(modules.size(), time == times ? () -> histogram(console) : () -> {});
            List<MemoryPoolMXBean> pools = ManagementFactory.getMemoryPoolMXBeans().stream()
                    .filter(pool -> pool.getType() == MemoryType.HEAP)
                    .toList();
            // nothing of the compile before is kept during this one
            last = null;
            pools.forEach(MemoryPoolMXBean::resetPeakUsage);
            long start = System.nanoTime();
            last = compiler.compileModuleSet(new ModuleSet(modules, null, options), timer);
            long millis = (System.nanoTime() - start) / 1_000_000;
            var runtime = Runtime.getRuntime();
            // the pools' peaks, summed: no more than that was in use at once, whatever the collector did
            long peak = pools.stream().mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
            console.out("compile %d: %.1f s, %s, heap in use after %d MB, pools' peaks %d MB".formatted(time,
                    millis / 1000.0, last.succeeded() ? "succeeded" : "FAILED",
                    (runtime.totalMemory() - runtime.freeMemory()) >> 20, peak >> 20));
            console.out("  " + timer);
            if (!last.succeeded()) {
                errs.forEach((name, list) -> {
                    if (list.hasSeriousErrors()) {
                        console.log(Severity.ERROR, "{}: {}", name, list.getErrors());
                    }
                });
                return false;
            }
        }

        List<File> written = last.write(out, ModuleSetBuild.Naming.SOURCE_FILE);
        console.out("wrote %d modules to %s".formatted(written.size(), out));
        compare(last, libraries, out, console);
        return true;
    }

    /**
     * Write the class histogram of the JVM's live objects, which {@code jcmd} takes after a full
     * collection, into the file that the system property {@code harness.histogram} names, if it
     * names one: a figure of what a compile holds, not a test. What goes wrong goes to
     * {@code console}.
     */
    private static void histogram(Console console) {
        String file = System.getProperty("harness.histogram");
        if (file == null) {
            return;
        }
        String jcmd = ProcessHandle.current().info().command()
                .map(java -> new File(new File(java).getParentFile(), "jcmd").getPath())
                .orElse("jcmd");
        try {
            Process process = new ProcessBuilder(jcmd, String.valueOf(ProcessHandle.current().pid()), "GC.class_histogram")
                    .redirectErrorStream(true)
                    .redirectOutput(new File(file))
                    .start();
            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                console.log(Severity.WARNING, "the histogram took more than five minutes");
            }
        } catch (IOException e) {
            console.log(Severity.WARNING, e, "no histogram");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * The XDK's modules, as Gradle's build compiles them: each library's module files, and for
     * {@code all} also the core library's, with the turtle, and the native bridge.
     */
    private static List<Library> libraries(File root, boolean all) throws IOException {
        var result = new ArrayList<Library>();
        if (all) {
            var resources = List.of(new File(root, "lib_ecstasy/build/xtc/main/resources"));
            var gradle    = new File(root, "lib_ecstasy/build/xtc/main/lib");
            result.add(new Library(new File(root, "lib_ecstasy/src/main/x/ecstasy.x"), resources, new File(gradle, "ecstasy.xtc")));
            result.add(new Library(new File(root, "javatools_turtle/src/main/resources/mack.x"), resources, new File(gradle, "mack.xtc")));
            result.add(new Library(new File(root, "javatools_bridge/src/main/x/_native.x"), List.of(),
                    new File(root, "javatools_bridge/build/xtc/main/lib/_native.xtc")));
        }
        try (Stream<Path> dirs = Files.list(root.toPath())) {
            for (File dir : dirs.map(Path::toFile).filter(file -> file.getName().startsWith("lib_")
                    && !file.getName().equals("lib_ecstasy")).sorted().toList()) {
                File[] sources = new File(dir, "src/main/x").listFiles((_, name) -> name.endsWith(".x"));
                if (sources == null) {
                    continue;
                }
                Arrays.sort(sources);
                for (File source : sources) {
                    String name = source.getName().replace(".x", ".xtc");
                    result.add(new Library(source, List.of(), new File(dir, "build/xtc/main/lib/" + name)));
                }
            }
        }
        return List.copyOf(result);
    }

    /**
     * Compare what the harness wrote with what Gradle wrote: byte for byte, and where the bytes
     * differ, component by component, to {@code console}.
     */
    private static void compare(ModuleSetBuild build, List<Library> libraries, File out, Console console)
            throws IOException {
        int same = 0;
        var differ = new ArrayList<String>();
        for (Library library : libraries) {
            String name = library.gradle().getName();
            var ours    = new File(out, name);
            byte[] mine = Files.readAllBytes(ours.toPath());
            byte[] them = Files.readAllBytes(library.gradle().toPath());
            if (Arrays.equals(mine, them)) {
                ++same;
            } else {
                Map<String, String> structure = structure(new FileStructure(ours, false));
                Map<String, String> expected  = structure(new FileStructure(library.gradle(), false));
                differ.add(name + " (" + mine.length + " against " + them.length + " bytes; structure " +
                        (structure.equals(expected) ? "the same" : "differs at " + firstDifference(structure, expected)) + ")");
            }
        }
        console.out("byte-identical to Gradle's: %d of %d".formatted(same, libraries.size()));
        differ.forEach(line -> console.out("  differs: " + line));
        console.out("groups: " + build.outcomes().stream()
                .filter(outcome -> outcome.group().getFirst().equals(outcome.name()))
                .map(outcome -> outcome.group().size() == 1 ? outcome.name() : outcome.group().toString())
                .toList());
    }

    /**
     * Every component's identity and format, by path, with the compiler's numbered {@code _} names
     * made equal.
     */
    private static Map<String, String> structure(FileStructure file) {
        var result = new TreeMap<String, String>();
        collect(file.getModule(), "", result);
        return result;
    }

    private static void collect(Component component, String path, Map<String, String> result) {
        String id   = component.getIdentityConstant().getValueString().replaceAll("_:\\d+", "_:#");
        String here = path + "/" + id;
        result.put(here, component.getFormat() + " " + component.getAccess());
        component.children().forEach(child -> collect(child, here, result));
    }

    private static String firstDifference(Map<String, String> ours, Map<String, String> gradle) {
        return Stream.concat(ours.keySet().stream(), gradle.keySet().stream())
                .filter(key -> !Optional.ofNullable(ours.get(key)).equals(Optional.ofNullable(gradle.get(key))))
                .findFirst()
                .orElse("?");
    }

    /**
     * Each group's time, from the end of the one before it to its own end, which includes loading
     * its modules again at its turn; the first load of every module, which orders them, is the
     * entry before the first group's.
     */
    private static final class Timer
            implements ModuleSet.Planner {
        private final Map<String, Long> millis = new LinkedHashMap<>();
        private final int               modules;
        private final Runnable          lastPlan;
        private long last = System.nanoTime();
        private int  plans;

        /**
         * @param modules   how many modules the set has, each of which the call plans
         * @param lastPlan  what to do as the call plans its last module, as the last group begins,
         *                  or, with the system property harness.histogramAtFirst, its first
         */
        Timer(int modules, Runnable lastPlan) {
            this.modules  = modules;
            this.lastPlan = lastPlan;
        }

        @Override
        public Plan plan(ModuleSet.Turn turn) {
            if (plans == 0) {
                // the call has loaded every module and ordered them
                millis.put("loaded and ordered", (System.nanoTime() - last) / 1_000_000);
                last = System.nanoTime();
            }
            // with the system property harness.histogramAtFirst, as the first group begins instead
            if (++plans == (Boolean.getBoolean("harness.histogramAtFirst") ? 1 : modules)) {
                lastPlan.run();
            }
            return Plan.COMPILE;
        }

        @Override
        public void finished(ModuleSet.Done done) {
            Outcome outcome = done.outcome();
            long now = System.nanoTime();
            if (outcome.group().getFirst().equals(outcome.name())) {
                millis.put(outcome.group().size() == 1 ? outcome.name() : String.join("+", outcome.group()),
                        (now - last) / 1_000_000);
                last = now;
            }
        }

        @Override
        public String toString() {
            return millis.toString();
        }
    }
}
