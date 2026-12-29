package org.xvm.api;

import java.io.File;

import java.time.Instant;

import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import java.util.function.Supplier;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import org.xvm.api.EmbeddingSupport.Compilation;

import org.xvm.asm.ErrorListener;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.Version;

import org.xvm.tool.ModuleInfo;

import org.xvm.util.Hash;

import static java.util.Objects.requireNonNull;

/**
 * Source modules to compile in one call of {@link ModuleCompiler#compileModuleSet}, with what the
 * command-line compiler's options say for all of them.
 *
 * <p>The call orders the modules by their imports: each one compiles after the modules of the set
 * that it imports, against what they compiled to, and modules that import each other, such as
 * {@code ecstasy.xtclang.org} and {@code mack.xtclang.org}, compile together, as one group. Where
 * the imports leave the order free, the modules come in the order given, depth first: each one
 * right after the modules it imports that have not come yet. Imports resolve to the first visible
 * match in the set, the input repository, or the core repository of the ModuleCompiler.
 *
 * @param modules  the source modules, each with the listener for its own diagnostics; a source
 *                 module may not be in the set twice
 * @param input    the repository of compiled modules that the sources may import, searched after
 *                 the set's own modules and before the core repository; null for none. Its
 *                 modules are linked against, and only the compilations over one core repository
 *                 run one at a time, so compilations that may run at the same time, as on
 *                 compilers over other core repositories, each need an input repository of
 *                 their own
 * @param options  the options for all the modules
 */
public record ModuleSet(List<SourceModule> modules, @Nullable ModuleRepository input, Options options) {
    public ModuleSet {
        modules = List.copyOf(modules);
        requireNonNull(options, "options");
        // no module's sources are asked for before the call
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (SourceModule module : modules) {
            if (!seen.add(module)) {
                throw new IllegalArgumentException("The set holds a source module twice: " + module);
            }
        }
    }

    /**
     * A set of modules with no input repository and the default options.
     *
     * @param modules  the source modules, each with the listener for its own diagnostics
     */
    public ModuleSet(List<SourceModule> modules) {
        this(modules, null, Options.DEFAULT);
    }

    /**
     * One module of a set: where its sources come from, and the listener that hears its
     * diagnostics and decides, through {@link ErrorListener#isAbortDesired()}, when its
     * compilation stops.
     *
     * <p>A {@link ModuleInfo} supplies the sources, as for
     * {@link EmbeddingSupport#compileModule(ModuleInfo, ModuleRepository, ErrorListener)}: the
     * module's file, its directory of member files, and its resource directories. The source
     * module holds a supplier of it, not the ModuleInfo, which keeps the source trees that it
     * loads, so a source module holds nothing of a compile, nor does an outcome, which holds the
     * source module.
     *
     * <p>The call asks the supplier only while it runs, never before, at most twice: once as it
     * orders the modules, when it loads the module to learn its name and its imports and then drops
     * it, and once more when the module's group comes to compile, when it loads the module again,
     * and drops it once the host has heard the group's outcomes. A module that does not load the
     * first time, or that its group's turn skips, reuses or cancels, is not asked again. So only
     * the compiling group's source trees are held at a time, and those of the modules that did not
     * load, for their outcomes' compilations. Each answer must be a fresh ModuleInfo
     * of the same sources, which no other source module answers and whose sources have not been
     * loaded; the call refuses any other with IllegalArgumentException. A module whose sources,
     * loaded at its turn, have another name or other imports than they had when the set was
     * ordered, as when they changed during the call, fails, and hears how, rather than compile out
     * of its order. A supplier that throws, or answers null, ends the call with that exception, or
     * a NullPointerException, as a {@link Planner} method that throws does.
     *
     * <p>A source module says which modules it may see, as a Gradle project's dependencies say
     * which modules its module path holds: the modules of the set and those of the input repository
     * that its {@link Visibility} names, besides the core repository's and the system modules,
     * which every module sees. A module that imports a module of the set or of the input repository
     * that it may not see gets the core repository's module of that name, if there is one and no
     * module of its group may see the set's or the input's: a group links one module of each name.
     * Otherwise it fails with {@link EmbeddingSupport#ERR_NOT_VISIBLE}, which names both and says
     * that a dependency on the imported one is missing, also when that module failed; it is not
     * skipped for it. A module that imports a module that is nowhere hears the compiler's "Cannot
     * find a module". Its group links only the modules that its modules may see, so, as a module
     * path does, the visible modules include the ones that they import in turn: a visible module
     * whose own import is not visible fails the group's link with "Cannot find a module".
     *
     * @param sources  supplies the module's sources, when the call asks for them
     * @param errs     the listener for this module's diagnostics
     * @param visible  the modules of the set and of the input repository that it may see
     */
    public record SourceModule(Supplier<ModuleInfo> sources, @NotNull ErrorListener errs, Visibility visible) {
        public SourceModule {
            requireNonNull(sources, "sources");
            requireNonNull(errs, "errs");
            requireNonNull(visible, "visible");
        }

        /**
         * A source module that may see every module of the set and of the input repository, as on
         * the command line: {@link Visibility#ALL}.
         *
         * @param sources  supplies the module's sources, when the call asks for them
         * @param errs     the listener for this module's diagnostics
         */
        public SourceModule(Supplier<ModuleInfo> sources, @NotNull ErrorListener errs) {
            this(sources, errs, Visibility.ALL);
        }

        /**
         * A module from its source file on disk, as the command line names it, with the resource
         * directories that the command line's {@code -r} gives, which are searched before the
         * module's own resource directory.
         *
         * @param source     the module's source file, or the directory that holds it
         * @param resources  the resource directories, in search order; each must exist
         * @param errs       the listener for this module's diagnostics
         *
         * @return the source module, whose supplier makes a new ModuleInfo of these each time it is
         *         asked; one whose source does not name a module directory ends the call with
         *         IllegalArgumentException
         */
        public static SourceModule of(File source, List<File> resources, @NotNull ErrorListener errs) {
            requireNonNull(source, "source");
            var directories = List.copyOf(resources);
            return new SourceModule(() -> new ModuleInfo(source, false, directories, null), errs);
        }
    }

    /**
     * Which modules of the set and of the input repository a source module may see. Every source
     * module sees the core repository's modules and the system modules, whatever its visibility
     * says.
     */
    public sealed interface Visibility {
        /**
         * Every module of the set and of the input repository, as on the command line.
         */
        Visibility ALL = new All();

        /**
         * No module of the set or of the input repository: only the core repository's and the
         * system modules.
         */
        Visibility NONE = new None();

        /**
         * @param names  the names of the modules of the set and of the input repository to see
         *
         * @return the visibility of those modules alone; {@link #NONE} for no names, which says
         *         the same
         */
        static Visibility only(Set<String> names) {
            return names.isEmpty() ? NONE : new Only(names);
        }

        /**
         * @param name  the name of a module of the set or of the input repository
         *
         * @return true if a source module of this visibility may see it
         */
        boolean sees(String name);

        /**
         * Every module of the set and of the input repository.
         */
        record All() implements Visibility {
            @Override
            public boolean sees(String name) {
                return true;
            }
        }

        /**
         * No module of the set or of the input repository.
         */
        record None() implements Visibility {
            @Override
            public boolean sees(String name) {
                return false;
            }
        }

        /**
         * The modules of the set and of the input repository of the given names.
         *
         * @param names  their names, at least one, as {@link #NONE} stands for none
         */
        record Only(Set<String> names) implements Visibility {
            public Only {
                names = Set.copyOf(names);
                if (names.isEmpty()) {
                    throw new IllegalArgumentException("No names: that is Visibility.NONE");
                }
            }

            @Override
            public boolean sees(String name) {
                return names.contains(name);
            }
        }
    }

    /**
     * What the command-line compiler's options say for every module of a set.
     *
     * @param version    the version to stamp on each compiled module, as {@code --set-version}
     * @param timestamp  the time to stamp on each compiled module, as {@code --timestamp}
     * @param warnings   what warnings do, as {@code --nowarn} and {@code --strict} say
     */
    public record Options(Optional<Version> version, Optional<Instant> timestamp, Warnings warnings) {
        /**
         * The command line's defaults: no stamps, warnings reported.
         */
        public static final Options DEFAULT = new Options(Optional.empty(), Optional.empty(), Warnings.REPORT);

        public Options {
            requireNonNull(version, "version");
            requireNonNull(timestamp, "timestamp");
            requireNonNull(warnings, "warnings");
        }

        /**
         * @param version  the version to stamp on each compiled module
         *
         * @return these options, with that version
         */
        public Options withVersion(Version version) {
            return new Options(Optional.of(version), timestamp, warnings);
        }

        /**
         * @param timestamp  the time to stamp on each compiled module
         *
         * @return these options, with that time
         */
        public Options withTimestamp(Instant timestamp) {
            return new Options(version, Optional.of(timestamp), warnings);
        }

        /**
         * @param warnings  what warnings do
         *
         * @return these options, with that
         */
        public Options withWarnings(Warnings warnings) {
            return new Options(version, timestamp, warnings);
        }
    }

    /**
     * What a warning does.
     */
    public enum Warnings {
        /**
         * Not delivered to the module's listener, as {@code --nowarn} keeps the command line from
         * printing it.
         */
        SUPPRESS,
        /**
         * Delivered, and the module compiles; the default.
         */
        REPORT,
        /**
         * Delivered, and the module's group does not compile, as {@code --strict} says.
         */
        AS_ERRORS
    }

    /**
     * What the host wants done with a module whose turn has come.
     *
     * <p>A module to reuse is given as the bytes of its file, never as a module object: the copies
     * that a compile makes of a module that it links against share a few objects with it that are
     * not safe for concurrent use, as those of the core repository's modules do, so a module
     * object of the host's would be shared by the call and by whatever else uses it at the same
     * time. The call reads a module of its own from the bytes, each time.
     */
    public sealed interface Plan {
        /**
         * Compile the module.
         */
        Plan COMPILE = new Compile();

        /**
         * Do not compile the module: it ends {@link ModuleSetBuild.Status#SKIPPED}, and so does every
         * module that imports it. The host says why, if it wants it said.
         */
        Plan SKIP = new Skip();

        /**
         * Use a module that the host compiled earlier from the same inputs, given by the bytes of its
         * file, instead of compiling it. The call reads a module of its own from them each time,
         * which the modules that import it compile against, so no module of the host's is linked
         * against or stamped. It must have the module's name, or the module fails. With a version in
         * the options, the call stamps its module with it, as the command line stamps a module that
         * is up to date, and writes it and reads it back, as a compiled module. The outcome's file
         * holds the bytes of the module that the later groups link against: these bytes, or the
         * stamped ones.
         *
         * @param bytes  the bytes of the module's file, which the call copies
         *
         * @return the plan
         */
        static Plan reuse(byte[] bytes) {
            return new Reuse(bytes);
        }

        /**
         * Compile the module.
         */
        record Compile() implements Plan {}

        /**
         * Do not compile the module.
         */
        record Skip() implements Plan {}

        /**
         * Use an earlier module, read from the bytes of its file, instead of compiling this one.
         *
         * @param bytes  the bytes of the module's file
         */
        record Reuse(byte[] bytes) implements Plan {
            public Reuse {
                requireNonNull(bytes, "bytes");
                bytes = Arrays.copyOf(bytes, bytes.length);
            }

            @Override
            public byte[] bytes() {
                return Arrays.copyOf(bytes, bytes.length);
            }

            @Override
            public boolean equals(Object obj) {
                return obj instanceof Reuse that && Arrays.equals(bytes, that.bytes);
            }

            @Override
            public int hashCode() {
                return Hash.of(bytes);
            }
        }
    }

    /**
     * What the host is told of a module whose turn has come, to plan what to do with it.
     *
     * @param sourceModule  the module
     * @param name          its name, as its source declares it
     * @param imports       the modules of the set that it needs and whose groups came before its
     *                      own, by name, in name order, each with its outcome: those it imports,
     *                      also through modules of its group or of the input or core repository;
     *                      those it links through a module of the set that does not link them
     *                      itself, as one that may not see them; and the system modules of the
     *                      set, which every module links. So a host can tell, before it reuses
     *                      the module, whether one of them compiled again
     */
    public record Turn(SourceModule sourceModule, String name, Map<String, ModuleSetBuild.Outcome> imports) {
        public Turn {
            requireNonNull(sourceModule, "sourceModule");
            requireNonNull(name, "name");
            imports = Collections.unmodifiableSortedMap(new TreeMap<>(imports));
        }
    }

    /**
     * What the host is told of a module once its group is done.
     *
     * @param outcome      the module's outcome
     * @param compilation  everything the attempts to load and compile it produced, as
     *                     {@link EmbeddingSupport#compileModule(ModuleInfo, ModuleRepository, ErrorListener)}
     *                     answers it, or null when it was reused, skipped, or cancelled before its
     *                     group compiled. A module that failed before its group compiled, as one
     *                     that did not load or that imports a module it may not see, has what its
     *                     loading produced, which may be nothing
     * @param errs         the listener used to compile the module. The host can keep using it
     *                     during later analysis. It retains the diagnostic codes and highest
     *                     severity seen during compilation and applies the same warning policy
     *                     to new reports. From the start of {@link Planner#finished}, it honors
     *                     the module's own abort policy without polling the planner or
     *                     inheriting cancellation of the call.
     *                     Exceptions the source module's listener throws when the host logs to
     *                     it in {@link Planner#finished} or later propagate to the host
     */
    public record Done(ModuleSetBuild.Outcome outcome, @Nullable Compilation compilation, ErrorListener errs) {
        public Done {
            requireNonNull(outcome, "outcome");
            requireNonNull(errs, "errs");
        }
    }

    /**
     * What a host decides of each module of a set before it compiles, and hears of it after.
     *
     * <p>Of the order, the call promises this much: {@link #plan} is asked of a module only after
     * {@link #finished} has been told of every module of the set that it needs outside its own
     * group, which is planned whole before any of it is finished, and no two calls of these
     * methods run at the same time. The thread they run on is not specified; today it is the
     * caller's. Modules are taken group by group: a group is skipped when any of its modules is to
     * be skipped, reused when all of them are to be reused, and compiled otherwise, the modules to
     * be reused with it. An exception that a method throws ends the call and propagates to its
     * caller.
     */
    public interface Planner {
        /**
         * Compile every module, and keep nothing of the outcomes but what the call returns.
         */
        Planner COMPILE_ALL = new Planner() {
            @Override
            public Plan plan(Turn turn) {
                return Plan.COMPILE;
            }

            @Override
            public void finished(Done done) {}
        };

        /**
         * Decide what to do with a module whose turn has come. It is asked only of a module whose
         * sources loaded and whose dependencies in the set compiled or were reused.
         *
         * @param turn  the module, its name, and the outcomes of the modules of the set it needs
         *
         * @return what to do with it; never null
         */
        Plan plan(Turn turn);

        /**
         * Hear a module's outcome, as soon as its group is done. Once this returns for every module
         * of the group, the call holds nothing of the module's sources or of its compilation, the
         * ModuleInfo it was given included: only its file, in its outcome, and the module it
         * compiled to, read back, as long as a later group needs it, directly or through the
         * modules it imports. What the host keeps, such as the compilation, with
         * its source trees and the structures they link to, is the host's to keep.
         *
         * @param done  the module's outcome, its compilation, and the listener its compile used
         */
        void finished(Done done);

        /**
         * Say whether the host has cancelled the call. The call asks as it goes, also at the
         * compiler's checks while a group compiles, and not again once this answered true: the
         * call is cancelled then, and the modules that have not compiled end
         * {@link ModuleSetBuild.Status#CANCELLED}, unless they failed on their own or were
         * skipped. So it must be cheap, and it runs on the call's thread, as the other methods
         * do, while a host cancels from another: it reads what that thread sets safely, such as
         * a volatile flag or a future's state. A planner that is never cancelled answers false,
         * which is the default. What it throws ends the call, as for the other methods, also as
         * the compiler asks from within a compile: the compile stops at its next check, no module
         * of its group is finished, and the call throws it; it is not asked again.
         *
         * @return true once the host has cancelled the call
         */
        default boolean cancelled() {
            return false;
        }
    }
}
