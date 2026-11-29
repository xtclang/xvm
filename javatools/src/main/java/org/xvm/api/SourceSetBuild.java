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
 * What {@link EmbeddingSupport#compileSourceSet} made of a {@link SourceSet}: the outcome of each of
 * its modules, in build order, and the modules that compiled, which it can write as the command
 * line does.
 */
public final class SourceSetBuild {
    private final List<Outcome>       outcomes;
    private final Map<String, byte[]> compiled;
    private final boolean             qualifiedNames;

    /**
     * @param outcomes        each module's outcome, in build order
     * @param compiled        the bytes of each module that compiled, by name
     * @param qualifiedNames  true to name written files after the modules' qualified names
     */
    SourceSetBuild(List<Outcome> outcomes, Map<String, byte[]> compiled, boolean qualifiedNames) {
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
         * The host's earlier module took its place ({@link SourceSet.Plan#reuse}).
         */
        REUSED,
        /**
         * Its sources did not load or its group did not compile; its listener heard why.
         */
        FAILED,
        /**
         * It was not compiled: the host said so ({@link SourceSet.Plan#SKIP}), or a module of the set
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
     * @param member              the module as the set holds it
     * @param name                the module's name, or its file's when its sources did not load
     * @param status              how it ended
     * @param module              the module, read back from what it compiled to and stamped as the
     *                            options say, or the host's when reused; null when it has none
     * @param group               the modules that compiled together with it, itself included, in
     *                            the set's order
     * @param failedDependencies  the modules of the set whose failure kept it from compiling, in name
     *                            order
     */
    public record Outcome(SourceSet.Member member, String name, Status status,
                          @Nullable ModuleStructure module, List<String> group,
                          Set<String> failedDependencies) {
        public Outcome {
            requireNonNull(member, "member");
            requireNonNull(name, "name");
            requireNonNull(status, "status");
            if (status.hasModule() != (module != null)) {
                throw new IllegalArgumentException("A " + status + " outcome "
                        + (module == null ? "needs" : "has no") + " module: " + name);
            }
            group              = List.copyOf(group);
            failedDependencies = Collections.unmodifiableSortedSet(new TreeSet<>(failedDependencies));
        }

        /**
         * The name of the module's file, as the command line names it: after its source file,
         * such as {@code runnerClient.xtc} for {@code runner_client.xtclang.org}, or with
         * {@code qualified}, after the module's qualified name; a module whose sources are not in a
         * file takes the part of its name before the first dot.
         *
         * @param qualified  true for the qualified name, as {@code --qualify}
         *
         * @return the file name
         */
        public String fileName(boolean qualified) {
            if (qualified) {
                return name + ".xtc";
            }
            var source = member.sources().getSourceFile();
            if (source != null && source.getName().endsWith(".x")) {
                return source.getName().substring(0, source.getName().length() - 2) + ".xtc";
            }
            int dot = name.indexOf('.');
            return (dot < 0 ? name : name.substring(0, dot)) + ".xtc";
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
     * @return that module's outcome, if the set has a module of that name
     */
    public Optional<Outcome> outcome(String name) {
        return outcomes.stream().filter(outcome -> outcome.name().equals(name)).findFirst();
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
