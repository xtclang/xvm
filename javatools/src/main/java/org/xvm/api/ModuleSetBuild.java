package org.xvm.api;

import static java.util.Objects.requireNonNull;

import java.io.File;
import java.io.IOException;

import java.nio.file.Files;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.jetbrains.annotations.Nullable;

import org.xvm.asm.ModuleStructure;

/**
 * What {@link EmbeddingSupport#compileModuleSet} made of a {@link ModuleSet}: the outcome of each of
 * its modules, in build order, and the modules that compiled, which it can write as the command
 * line does.
 *
 * <p>The outcomes' modules are the call's own, and nothing of the call uses them once it has
 * returned. If a host later uses one of them while another compile runs, by compiling against it,
 * through an input repository or by reading it, or by running it, the module is a source that both
 * share, as compiles share the core repository's modules; {@link Outcome} says why that is unsafe.
 * Such use must be serialized with the instance's compiles; or else the host reads a module of its
 * own, for each use, from the bytes that {@link #write} writes. {@link #write} writes a reused
 * module from the module itself, which renumbers its constants, so it is such a use too.
 */
public final class ModuleSetBuild {
    private final List<Outcome>       outcomes;
    private final Map<String, byte[]> compiled;
    private final boolean             qualifiedNames;

    /**
     * @param outcomes        each module's outcome, in build order
     * @param compiled        the bytes of each module that compiled, by name
     * @param qualifiedNames  true to name written files after the modules' qualified names
     */
    ModuleSetBuild(List<Outcome> outcomes, Map<String, byte[]> compiled, boolean qualifiedNames) {
        this.outcomes       = List.copyOf(outcomes);
        this.compiled       = Map.copyOf(compiled);
        this.qualifiedNames = qualifiedNames;
    }

    /**
     * How a module of the set ended.
     */
    public enum Status {
        /**
         * It compiled, and its module is in its outcome.
         */
        COMPILED,
        /**
         * A module that the host compiled earlier took its place, read from the bytes of its file
         * that the host gave ({@link ModuleSet.Plan#reuse}).
         */
        REUSED,
        /**
         * Its sources did not load or its group did not compile; its listener heard why.
         */
        FAILED,
        /**
         * It was not compiled: the host said so ({@link ModuleSet.Plan#SKIP}), or a module of the set
         * that it imports or compiles with did not compile.
         */
        SKIPPED,
        /**
         * Its listener asked to stop ({@link org.xvm.asm.ErrorListener#isAbortDesired()}), before its
         * group compiled or while it did; it heard nothing more of the call.
         */
        CANCELLED;

        /**
         * @return true if a module came out of it
         */
        public boolean hasModule() {
            return this == COMPILED || this == REUSED;
        }
    }

    /**
     * The outcome of one module of the set.
     *
     * <p>Its module is the call's own. If a host later uses it while another compile runs, by
     * compiling against it, through an input repository or by reading it, or by running it, the
     * module is a source that both share, as compiles share the core repository's modules: the
     * copies that a compile makes of a module that it links against share a few objects with it
     * that are not safe for concurrent use, and a run writes the module it is given, which
     * renumbers its constants. Such use must be serialized with the compiles of the instance that
     * made it; or else the host reads a module of its own, for each use, from the bytes that
     * {@link ModuleSetBuild#write} writes.
     *
     * @param sourceModule        the module as the set holds it
     * @param name                the module's name, as it compiled or as its source declares it
     *                            when it did not load; null if its source declares none
     * @param source              the name of the module's source file, or of its file
     *                            specification when it has none
     * @param sourceFile          the name of the module's source file, after which
     *                            {@link #fileName} names its file; null when it has none
     * @param status              how it ended
     * @param module              the module, read back from what it compiled to and stamped as the
     *                            options say, or when reused, read from the bytes that the host
     *                            gave and stamped with the options' version, if any; null when it
     *                            has none. It is the call's own: a host that compiles against it
     *                            or runs it later serializes that with the instance's compiles, or
     *                            reads a module of its own from the bytes, as said above
     * @param group               the modules that compiled together with it, itself included, in
     *                            the set's order, each by its name, or by its source if it has none
     * @param failedDependencies  the modules of the set whose failure kept it from compiling, in name
     *                            order
     */
    public record Outcome(ModuleSet.SourceModule sourceModule, @Nullable String name, String source, @Nullable String sourceFile,
                          Status status, @Nullable ModuleStructure module, List<String> group,
                          Set<String> failedDependencies) {
        public Outcome {
            requireNonNull(sourceModule, "sourceModule");
            requireNonNull(source, "source");
            requireNonNull(status, "status");
            if (status.hasModule() != (module != null)) {
                throw new IllegalArgumentException("A " + status + " outcome "
                        + (module == null ? "needs" : "has no") + " module: " + source);
            }
            if (status.hasModule() && name == null) {
                throw new IllegalArgumentException("A " + status + " outcome needs a name: " + source);
            }
            group              = List.copyOf(group);
            failedDependencies = Collections.unmodifiableSortedSet(new TreeSet<>(failedDependencies));
        }

        /**
         * The name of the module's file, as the command line names it: after its source file,
         * such as {@code runnerClient.xtc} for {@code runner_client.xtclang.org}, or with
         * {@code qualified}, after the module's qualified name; a module whose sources are not in a
         * file takes the part of its name before the first dot, and one without a name its
         * source's.
         *
         * @param qualified  true for the qualified name, as {@code --qualify}
         *
         * @return the file name
         */
        public String fileName(boolean qualified) {
            if (qualified && name != null) {
                return name + ".xtc";
            }
            if (sourceFile != null && sourceFile.endsWith(".x")) {
                return sourceFile.substring(0, sourceFile.length() - 2) + ".xtc";
            }
            var base = name == null ? source : name;
            int dot  = base.indexOf('.');
            return (dot < 0 ? base : base.substring(0, dot)) + ".xtc";
        }
    }

    /**
     * @return each module's outcome, in build order: each after the modules it imports
     */
    public List<Outcome> outcomes() {
        return outcomes;
    }

    /**
     * @param name  a module's name
     *
     * @return that module's outcome, if the set has a module of that name, as it compiled or as its
     *         source declares it
     */
    public Optional<Outcome> outcome(String name) {
        return outcomes.stream().filter(outcome -> name.equals(outcome.name())).findFirst();
    }

    /**
     * @return true if every module compiled or was reused
     */
    public boolean succeeded() {
        return outcomes.stream().allMatch(outcome -> outcome.status().hasModule());
    }

    /**
     * Write each module that compiled or was reused into a directory, named as
     * {@link Outcome#fileName} says for the set's options. A module that did not compile writes
     * nothing, and the file of its name that the directory holds from before, if any, is deleted,
     * so that no earlier module is taken for it.
     *
     * @param directory  the directory, which is created if it does not exist
     *
     * @return the files written, in build order
     *
     * @throws IOException if a file cannot be written or deleted
     */
    public List<File> write(File directory) throws IOException {
        Files.createDirectories(directory.toPath());
        var written = new ArrayList<File>();
        for (var outcome : outcomes) {
            var file = new File(directory, outcome.fileName(qualifiedNames));
            if (!outcome.status().hasModule()) {
                Files.deleteIfExists(file.toPath());
            } else {
                var bytes = compiled.get(outcome.name());
                if (bytes == null) {
                    outcome.module().getFileStructure().writeTo(file);
                } else {
                    Files.write(file.toPath(), bytes);
                }
                written.add(file);
            }
        }
        return List.copyOf(written);
    }
}
