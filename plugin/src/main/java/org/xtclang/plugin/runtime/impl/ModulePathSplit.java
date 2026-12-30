package org.xtclang.plugin.runtime.impl;

import static org.xvm.asm.Constants.ECSTASY_MODULE;
import static org.xvm.asm.Constants.NATIVE_MODULE;
import static org.xvm.asm.Constants.TURTLE_MODULE;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.gradle.api.logging.Logger;

import org.xvm.asm.DirRepository;
import org.xvm.asm.FileStructure;

import org.xtclang.plugin.runtime.ContentStore;

/**
 * A compile's module path, split into its core, which the compiles of a build share a pool of module compilers over
 * ({@link EmbeddedCompilers}), and its input, the compile's own dependencies, which each compile gets as {@code ModuleSet.input}.
 *
 * <p>An entry is core when it holds a module that the compiler links into every compile, ecstasy, mack or _native, and
 * the compile does not write it: neither the compile's output directory nor a file in it. That is an installed or
 * extracted XDK's library directory, or in the XDK's own build, the files that its ecstasy and bridge tasks built,
 * which every later task links as they are and no later task changes. Every other entry is input, among them each
 * library that this build builds for a later task, such as json for jsondb: it is read as the task finds it.
 *
 * <p>The set's input is searched before its core, and the command line searches the module path in order. So a path
 * where an entry after a core entry holds a module that the core entry holds too, such as a library of the XDK's that
 * a project's own dependency replaces, has no core: every entry is input, searched in module path order, as the command
 * line searches it. So has a path with a core entry that holds one module in two files: which of them is the module is up
 * to the directory, by its order or its files' times, and a copy of it could answer otherwise. Compiles without a core
 * share one pool, whose compilers have no library loaded.
 *
 * <p>Compiles whose cores have the same content share a pool, so an XDK that each project extracted into a
 * directory of its own is one core. The key is the content's digest, and the compilers read a private copy of that
 * content ({@link #copiedTo}), never a project's own files, which a later task may change.
 *
 * @param core  the core entries, in module path order
 * @param key   what the compiles that share a pool have in common: the core's content
 * @param input the other entries, in module path order
 */
record ModulePathSplit(List<File> core, String key, List<File> input) {
    private static final Set<String> CORE_MODULES = Set.of(ECSTASY_MODULE, TURTLE_MODULE, NATIVE_MODULE);
    private static final String CORE_KEY = "core:";
    private static final String UNREADABLE = "unreadable:";

    ModulePathSplit {
        core = List.copyOf(core);
        input = List.copyOf(input);
    }

    /**
     * @param modulePath the module path of a compile
     * @param outputDir  the directory the compile writes
     * @param logger     the compile task's logger
     * @return the path, split into the core and the input
     */
    static ModulePathSplit of(final List<File> modulePath, final File outputDir, final Logger logger) {
        final Map<Boolean, List<File>> entries = modulePath.stream()
            .collect(Collectors.partitioningBy(entry -> isCore(entry, outputDir, logger)));
        final List<File> core = entries.get(true);
        if (coreIsAmbiguous(modulePath, core, logger)) {
            return new ModulePathSplit(List.of(), CORE_KEY + digest(List.of(), logger), modulePath);
        }
        return new ModulePathSplit(core, CORE_KEY + digest(core, logger), entries.get(false));
    }

    // whether a core entry holds a module twice, or an entry after a core entry holds a module of the core entry's, which
    // the command line takes from the core entry, and the set from its input
    private static boolean coreIsAmbiguous(final List<File> modulePath, final List<File> core,
            final Logger logger) {
        final Set<String> coreModules = new HashSet<>();
        for (final File entry : modulePath) {
            final List<String> modules = moduleNames(entry, logger);
            if (core.contains(entry)) {
                if (Set.copyOf(modules).size() < modules.size()) {
                    logger.info("[plugin] [EMBEDDED] No shared core: {} holds a module in two files, of {}", entry, modules);
                    return true;
                }
                coreModules.addAll(modules);
            } else if (modules.stream().anyMatch(coreModules::contains)) {
                logger.info("[plugin] [EMBEDDED] No shared core: {} holds {}, and so does an earlier core entry", entry,
                    modules.stream().filter(coreModules::contains).toList());
                return true;
            }
        }
        return false;
    }

    private static List<String> moduleNames(final File entry, final Logger logger) {
        return moduleFiles(entry).stream()
            .flatMap(file -> moduleNamesIn(file, logger).stream())
            .toList();
    }

    // none if it is not a module file that can be read, which the entry's repository reports as the command line would
    private static Set<String> moduleNamesIn(final File file, final Logger logger) {
        try {
            return FileStructure.readFileInfo(file).modules().keySet();
        } catch (final IOException | RuntimeException e) {
            logger.debug("[plugin] [EMBEDDED] Cannot read the modules of {}", file, e);
            return Set.of();
        }
    }

    /**
     * A split over its core's private copy, and the hold on the copy, which keeps it while the compile reads it.
     *
     * @param split the split over the copy
     * @param hold  the hold on the copy; one on nothing if there is no copy
     */
    record Copied(ModulePathSplit split, ContentStore.Hold hold) implements AutoCloseable {
        @Override
        public void close() {
            hold.close();
        }
    }

    /**
     * Returns this split with its core entries replaced by their private copy ({@link ContentStore}), made once for
     * their content, which no build writes, so that compilers over the core read only what this compile's core held.
     *
     * @param store  where the copies go
     * @param logger the compile task's logger
     * @return the split over the copy, held; this, holding nothing, if there is no core, or its files could not be read
     */
    Copied copiedTo(final ContentStore store, final Logger logger) {
        if (core.isEmpty() || key.startsWith(CORE_KEY + UNREADABLE)) {
            return new Copied(this, ContentStore.Hold.none());
        }
        final ContentStore.Hold hold = store.hold(ContentStore.CORES, key.substring(CORE_KEY.length()), this::writeCore,
            copy -> digest(entriesIn(copy), logger));
        logger.debug("[plugin] [EMBEDDED] Core entries {} are read from {}", core, hold.dir());
        return new Copied(new ModulePathSplit(entriesIn(hold.dir()), key, input), hold);
    }

    // each core entry into a directory of its own, numbered in module path order
    private void writeCore(final Path dir) throws IOException {
        for (int i = 0; i < core.size(); i++) {
            final Path target = Files.createDirectories(dir.resolve(String.valueOf(i)));
            for (final File file : moduleFiles(core.get(i))) {
                Files.copy(file.toPath(), target.resolve(file.getName()));
            }
        }
    }

    // the copied entries, in order and of the kind of the entries they copy: a directory, or the one file in it
    private List<File> entriesIn(final Path dir) {
        return IntStream.range(0, core.size()).mapToObj(i -> {
            final File entry = core.get(i);
            final Path copy = dir.resolve(String.valueOf(i));
            return (entry.isDirectory() ? copy : copy.resolve(entry.getName())).toFile();
        }).toList();
    }

    private static boolean isCore(final File entry, final File outputDir, final Logger logger) {
        if (entry.equals(outputDir) || outputDir.equals(entry.getParentFile())) {
            return false;
        }
        return moduleFiles(entry).stream().anyMatch(file -> holdsCoreModule(file, logger));
    }

    private static boolean holdsCoreModule(final File file, final Logger logger) {
        return moduleNamesIn(file, logger).stream().anyMatch(CORE_MODULES::contains);
    }

    private static List<File> moduleFiles(final File entry) {
        final File[] files = entry.isDirectory() ? entry.listFiles(DirRepository.ModulesOnly) : new File[] {entry};
        return files == null
            ? List.of()
            : Arrays.stream(files).filter(File::isFile).sorted(Comparator.comparing(File::getName)).toList();
    }

    // each core entry's module files by name and content, in order: equal for two extracted copies of one XDK
    private static String digest(final List<File> core, final Logger logger) {
        try {
            final var digest = MessageDigest.getInstance("SHA-256");
            for (final File entry : core) {
                digest.update((entry.isDirectory() ? "dir\0" : "file\0").getBytes(StandardCharsets.UTF_8));
                for (final File file : moduleFiles(entry)) {
                    digest.update((file.getName() + '\0').getBytes(StandardCharsets.UTF_8));
                    digest.update(Files.readAllBytes(file.toPath()));
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (final IOException e) {
            // unreadable: a core of its own, which reports the entry as the command line would
            logger.debug("[plugin] [EMBEDDED] Cannot read the core entries {}", core, e);
            return UNREADABLE + core;
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime has SHA-256", e);
        }
    }
}
