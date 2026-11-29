package org.xvm.api;

import static java.util.Objects.requireNonNull;

import java.io.File;

import java.time.Instant;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import org.xvm.api.EmbeddingSupport.Compilation;

import org.xvm.asm.ErrorListener;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.Version;

import org.xvm.tool.ModuleInfo;

/**
 * Source modules to compile in one call of {@link EmbeddingSupport#compileSourceSet}, with what the
 * command-line compiler's options say for all of them.
 *
 * <p>The call orders the modules by their imports: each one compiles after the modules of the set
 * that it imports, against what they compiled to, and modules that import each other, such as
 * {@code ecstasy.xtclang.org} and {@code mack.xtclang.org}, compile together, as one group. Where
 * the imports leave the order free, it is the order given. A module that the set does not hold
 * comes from the input repository, and then from the core repository of the EmbeddingSupport.
 *
 * @param members  the modules, each with the listener for its own diagnostics; neither a member
 *                 nor its sources may be in the set twice
 * @param input    the repository of compiled modules that the sources may import, searched after
 *                 the set's own modules and before the core repository; null for none
 * @param options  the options for all the modules
 */
public record SourceSet(List<Member> members, @Nullable ModuleRepository input, Options options) {
    public SourceSet {
        members = List.copyOf(members);
        requireNonNull(options, "options");
        // a member's sources load once, for one module
        var seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var member : members) {
            if (!seen.add(member) || !seen.add(member.sources())) {
                throw new IllegalArgumentException("The set holds the sources " + member.sources().getFileSpec() + " twice");
            }
        }
    }

    /**
     * A set of modules with no input repository and the default options.
     *
     * @param members  the modules, each with the listener for its own diagnostics
     */
    public SourceSet(List<Member> members) {
        this(members, null, Options.DEFAULT);
    }

    /**
     * One module of a set: its sources, and the listener that hears its diagnostics and decides,
     * through {@link ErrorListener#isAbortDesired()}, when its compilation stops.
     *
     * <p>A {@link ModuleInfo} supplies the sources, as for
     * {@link EmbeddingSupport#compileModule(ModuleInfo, ModuleRepository, ErrorListener)}: the
     * module's file, its directory of member files, and its resource directories. Use a fresh one
     * for each call: the call refuses one whose sources were loaded before.
     *
     * @param sources  the module's sources
     * @param errs     the listener for this module's diagnostics
     */
    public record Member(ModuleInfo sources, ErrorListener errs) {
        public Member {
            requireNonNull(sources, "sources");
            requireNonNull(errs, "errs");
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
         * @return the member
         */
        public static Member of(File source, List<File> resources, @NotNull ErrorListener errs) {
            return new Member(new ModuleInfo(source, false, resources, null), errs);
        }
    }

    /**
     * What the command-line compiler's options say for every module of a set.
     *
     * @param version         the version to stamp on each compiled module, as {@code --set-version}
     * @param timestamp       the time to stamp on each compiled module, as {@code --timestamp}
     * @param warnings        what warnings do, as {@code --nowarn} and {@code --strict} say
     * @param qualifiedNames  true to name the files that {@link SourceSetBuild#write} writes after
     *                        the modules' qualified names, as {@code --qualify}
     */
    public record Options(Optional<Version> version, Optional<Instant> timestamp, Warnings warnings,
                          boolean qualifiedNames) {
        /**
         * The command line's defaults: no stamps, warnings reported, simple file names.
         */
        public static final Options DEFAULT =
                new Options(Optional.empty(), Optional.empty(), Warnings.REPORT, false);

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
            return new Options(Optional.of(version), timestamp, warnings, qualifiedNames);
        }

        /**
         * @param timestamp  the time to stamp on each compiled module
         *
         * @return these options, with that time
         */
        public Options withTimestamp(Instant timestamp) {
            return new Options(version, Optional.of(timestamp), warnings, qualifiedNames);
        }

        /**
         * @param warnings  what warnings do
         *
         * @return these options, with that
         */
        public Options withWarnings(Warnings warnings) {
            return new Options(version, timestamp, warnings, qualifiedNames);
        }

        /**
         * @param qualifiedNames  true to name written files after the modules' qualified names
         *
         * @return these options, with that
         */
        public Options withQualifiedNames(boolean qualifiedNames) {
            return new Options(version, timestamp, warnings, qualifiedNames);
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
        ERRORS
    }

    /**
     * What the host wants done with a module whose turn has come.
     */
    public sealed interface Plan {
        /**
         * Compile the module.
         */
        Plan COMPILE = new Compile();

        /**
         * Do not compile the module: it ends {@link SourceSetBuild.Status#SKIPPED}, and so does every
         * module that imports it. The host says why, if it wants it said.
         */
        Plan SKIP = new Skip();

        /**
         * Use a module that the host compiled earlier from the same inputs, instead of compiling it.
         * It must have the module's name, or the module fails. With a version in the options, the
         * call stamps a copy of it, as the command line stamps a module that is up to date, and
         * leaves the host's module as it is; without one, the outcome holds the host's module.
         *
         * @param module  the module to use, which the modules that import it compile against
         *
         * @return the plan
         */
        static Plan reuse(ModuleStructure module) {
            return new Reuse(module);
        }

        /**
         * Use a module that the host compiled earlier from the same inputs, given by the bytes of its
         * file, instead of compiling it: the call reads a module of its own from them each time, so
         * no module of the host's is linked against or stamped. It must have the module's name.
         *
         * @param bytes  the bytes of the module's file, which the call copies
         *
         * @return the plan
         */
        static Plan reuse(byte[] bytes) {
            return new ReuseFile(bytes);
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
         * Use an earlier module instead of compiling this one.
         *
         * @param module  the module to use
         */
        record Reuse(ModuleStructure module) implements Plan {
            public Reuse {
                requireNonNull(module, "module");
            }
        }

        /**
         * Use an earlier module, read from the bytes of its file, instead of compiling this one.
         *
         * @param bytes  the bytes of the module's file
         */
        record ReuseFile(byte[] bytes) implements Plan {
            public ReuseFile {
                bytes = requireNonNull(bytes, "bytes").clone();
            }

            @Override
            public byte[] bytes() {
                return bytes.clone();
            }
        }
    }

    /**
     * What a host hears of a set's compilation as it goes, on the thread that compiles it.
     *
     * <p>Modules are taken group by group, in build order. Before a group compiles, {@link #plan}
     * is asked for each of its modules, after {@link #finished} has been told of every module
     * before them. A group compiles when one of its modules is to be compiled, and is skipped when
     * one is to be skipped; it is reused only when all of them are. An exception that a method
     * throws ends the call and propagates to its caller.
     */
    public interface Listener {
        /**
         * Compile every module, and keep nothing of the outcomes but what the call returns.
         */
        Listener COMPILE_ALL = new Listener() {
            @Override
            public Plan plan(Member member) {
                return Plan.COMPILE;
            }

            @Override
            public void finished(SourceSetBuild.Outcome outcome, Compilation compilation) {}
        };

        /**
         * Decide what to do with a module whose turn has come. It is asked only of a module whose
         * sources loaded and whose dependencies in the set compiled or were reused.
         *
         * @param member  the module
         *
         * @return what to do with it; never null
         */
        Plan plan(Member member);

        /**
         * Hear a module's outcome, as soon as its group is done.
         *
         * @param outcome      the module's outcome
         * @param compilation  everything the attempt to load and compile it produced, as
         *                     {@link EmbeddingSupport#compileModule(ModuleInfo, ModuleRepository, ErrorListener)}
         *                     answers it, or null when it was reused, skipped or cancelled before
         *                     its group compiled. The call drops its own references to it once the
         *                     module's group is done, and keeps only the module it compiled to,
         *                     read back, for the groups after it. The module's ModuleInfo keeps the
         *                     source trees it loaded, and they the structures they were compiled to
         *                     and those the copies of the modules they link to; so whatever holds
         *                     the member, as the set and each outcome do, holds all of it
         */
        void finished(SourceSetBuild.Outcome outcome, @Nullable Compilation compilation);
    }
}
