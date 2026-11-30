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

import org.xvm.api.EmbeddingSupport;
import org.xvm.api.ModuleSet;
import org.xvm.api.ModuleSet.Plan;
import org.xvm.api.ModuleSet.SourceModule;
import org.xvm.api.ModuleSetBuild;
import org.xvm.api.ModuleSetBuild.Outcome;

import org.xvm.asm.Component;
import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.FileStructure;
import org.xvm.asm.ModuleRepository;

import org.xvm.compiler.BuildRepository;

/**
 * Compiles the XDK's libraries in one JVM through {@link EmbeddingSupport#compileModuleSet}, times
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
 * the {@code ecstasy.xtc} and {@code mack.xtc} that Gradle built, as the measurement of
 * doc/errs/remaining.md, section 7, did. Each module is stamped with the version and the time of
 * Gradle's {@code ecstasy.xtc}.
 */
public final class XdkModuleSetHarness {
    private XdkModuleSetHarness() {}

    /**
     * A module of the XDK: its source file, the resource directories Gradle passes for it, and the
     * file Gradle compiled it to.
     */
    private record Library(File source, List<File> resources, File gradle) {}

    public static void main(String[] args) throws IOException {
        var root  = new File(args.length > 0 ? args[0] : ".").getCanonicalFile();
        var out   = new File(args.length > 1 ? args[1] : "build/module-set-harness");
        var all   = !(args.length > 2 && args[2].equals("libraries"));
        int times = args.length > 3 ? Integer.parseInt(args[3]) : 3;

        var libraries = libraries(root, all);
        var gradleEcstasy = new FileStructure(new File(root, "lib_ecstasy/build/xtc/main/lib/ecstasy.xtc")).getModule();
        var options = ModuleSet.Options.DEFAULT.withVersion(gradleEcstasy.getVersion());
        if (gradleEcstasy.getTimestamp() != null) {
            options = options.withTimestamp(Instant.parse(gradleEcstasy.getTimestamp().getValueString()
                    .replaceAll("^.*'(.*)'.*$", "$1")));
        }
        ModuleRepository core = all
                ? new BuildRepository()
                : new DirRepository(new File(root, "lib_ecstasy/build/xtc/main/lib"), true);

        System.out.printf("%d modules, %s, version %s, %d times%n", libraries.size(),
                all ? "all from source" : "libraries against Gradle's ecstasy.xtc", options.version().orElseThrow(), times);
        try (var support = new EmbeddingSupport(core)) {
            ModuleSetBuild last = null;
            for (int time = 1; time <= times; ++time) {
                var errs    = new LinkedHashMap<String, ErrorList>();
                var modules = libraries.stream()
                        .map(library -> {
                            var list = new ErrorList(100);
                            errs.put(library.source().getName(), list);
                            return SourceModule.of(library.source(), library.resources(), list);
                        })
                        .toList();
                var timer   = new Timer(modules.size(), time == times ? XdkModuleSetHarness::histogram : () -> {});
                var pools   = ManagementFactory.getMemoryPoolMXBeans().stream()
                        .filter(pool -> pool.getType() == MemoryType.HEAP)
                        .toList();
                // nothing of the compile before is kept during this one
                last = null;
                pools.forEach(MemoryPoolMXBean::resetPeakUsage);
                long start = System.nanoTime();
                last = support.compileModuleSet(new ModuleSet(modules, null, options), timer);
                long millis = (System.nanoTime() - start) / 1_000_000;
                var runtime = Runtime.getRuntime();
                // the pools' peaks, summed: no more than that was in use at once, whatever the collector did
                long peak = pools.stream().mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
                System.out.printf("compile %d: %.1f s, %s, heap in use after %d MB, pools' peaks %d MB%n", time,
                        millis / 1000.0, last.succeeded() ? "succeeded" : "FAILED",
                        (runtime.totalMemory() - runtime.freeMemory()) >> 20, peak >> 20);
                System.out.println("  " + timer);
                if (!last.succeeded()) {
                    errs.forEach((name, list) -> {
                        if (list.hasSeriousErrors()) {
                            System.out.println("  " + name + ": " + list.getErrors());
                        }
                    });
                    System.exit(1);
                }
            }

            var written = last.write(out, ModuleSetBuild.Naming.SOURCE_FILE);
            System.out.printf("wrote %d modules to %s%n", written.size(), out);
            compare(last, libraries, out);
        }
    }

    /**
     * Write the class histogram of the JVM's live objects, which {@code jcmd} takes after a full
     * collection, into the file that the system property {@code harness.histogram} names, if it
     * names one: a figure of what a compile holds, not a test.
     */
    private static void histogram() {
        var file = System.getProperty("harness.histogram");
        if (file == null) {
            return;
        }
        var jcmd = ProcessHandle.current().info().command()
                .map(java -> new File(new File(java).getParentFile(), "jcmd").getPath())
                .orElse("jcmd");
        try {
            var process = new ProcessBuilder(jcmd, String.valueOf(ProcessHandle.current().pid()), "GC.class_histogram")
                    .redirectErrorStream(true)
                    .redirectOutput(new File(file))
                    .start();
            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                System.out.println("  the histogram took more than five minutes");
            }
        } catch (IOException e) {
            System.out.println("  no histogram: " + e);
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
            for (var dir : dirs.map(Path::toFile).filter(file -> file.getName().startsWith("lib_")
                    && !file.getName().equals("lib_ecstasy")).sorted().toList()) {
                var sources = new File(dir, "src/main/x").listFiles((_, name) -> name.endsWith(".x"));
                if (sources == null) {
                    continue;
                }
                Arrays.sort(sources);
                for (var source : sources) {
                    var name = source.getName().replace(".x", ".xtc");
                    result.add(new Library(source, List.of(), new File(dir, "build/xtc/main/lib/" + name)));
                }
            }
        }
        return List.copyOf(result);
    }

    /**
     * Compare what the harness wrote with what Gradle wrote: byte for byte, and where the bytes
     * differ, component by component.
     */
    private static void compare(ModuleSetBuild build, List<Library> libraries, File out) throws IOException {
        int same = 0;
        var differ = new ArrayList<String>();
        for (var library : libraries) {
            var name    = library.gradle().getName();
            var ours    = new File(out, name);
            byte[] mine = Files.readAllBytes(ours.toPath());
            byte[] them = Files.readAllBytes(library.gradle().toPath());
            if (Arrays.equals(mine, them)) {
                ++same;
            } else {
                var structure = structure(new FileStructure(ours, false));
                var expected  = structure(new FileStructure(library.gradle(), false));
                differ.add(name + " (" + mine.length + " against " + them.length + " bytes; structure "
                        + (structure.equals(expected) ? "the same" : "differs at " + firstDifference(structure, expected)) + ")");
            }
        }
        System.out.printf("byte-identical to Gradle's: %d of %d%n", same, libraries.size());
        differ.forEach(line -> System.out.println("  differs: " + line));
        System.out.println("groups: " + build.outcomes().stream()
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
        var id   = component.getIdentityConstant().getValueString().replaceAll("_:\\d+", "_:#");
        var here = path + "/" + id;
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
     * Each group's time, from the end of the one before it to its own end, which includes its
     * modules' loading only for the first.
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
            var  outcome = done.outcome();
            long now     = System.nanoTime();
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
