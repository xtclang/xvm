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

import org.xvm.asm.DirRepository;
import org.xvm.asm.FileStructure;

import org.xtclang.plugin.runtime.CompileLog;
import org.xtclang.plugin.runtime.PrivateCopies;

/**
 * Splits the module paths of compiles into their core and their input ({@link ModulePathSplit}), and has the core read
 * from its private copy.
 */
final class ModulePathSplitter {
    private static final Set<String> CORE_MODULES = Set.of(ECSTASY_MODULE, TURTLE_MODULE, NATIVE_MODULE);
    private static final String CORE_KEY = "core:";
    private static final String UNREADABLE = "unreadable:";

    private final PrivateCopies copies;
    private final CompileLog logger;

    /**
     * @param copies the private copies of the build, or of the compiler process
     * @param logger the compile task's log
     */
    ModulePathSplitter(final PrivateCopies copies, final CompileLog logger) {
        this.copies = copies;
        this.logger = logger;
    }

    /**
     * @param modulePath the module path of a compile
     * @param outputDir  the directory the compile writes
     * @return the path, split into the core and the input, the core read from its private copy
     */
    ModulePathSplit split(final List<File> modulePath, final File outputDir) {
        final Map<Boolean, List<File>> entries = modulePath.stream()
            .collect(Collectors.partitioningBy(entry -> isCore(entry, outputDir)));
        final List<File> core = entries.get(true);
        if (coreIsAmbiguous(modulePath, core)) {
            return new ModulePathSplit(List.of(), CORE_KEY + digest(List.of()), modulePath);
        }
        return copied(new ModulePathSplit(core, CORE_KEY + digest(core), entries.get(false)));
    }

    // whether a core entry holds a module twice, or an entry after a core entry holds a module of the core entry's, which
    // the command line takes from the core entry, and the set from its input
    private boolean coreIsAmbiguous(final List<File> modulePath, final List<File> core) {
        final Set<String> coreModules = new HashSet<>();
        for (final File entry : modulePath) {
            final List<String> modules = moduleNames(entry);
            if (core.contains(entry)) {
                if (Set.copyOf(modules).size() < modules.size()) {
                    logger.info("[plugin] [EMBEDDED] No shared core: {} holds a module in two files, of {}", entry,
                        modules);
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

    private List<String> moduleNames(final File entry) {
        return moduleFiles(entry).stream()
            .flatMap(file -> moduleNamesIn(file).stream())
            .toList();
    }

    // none if it is not a module file that can be read, which the entry's repository reports as the command line would
    private Set<String> moduleNamesIn(final File file) {
        try {
            return FileStructure.readFileInfo(file).modules().keySet();
        } catch (final IOException | RuntimeException e) {
            logger.debug("[plugin] [EMBEDDED] Cannot read the modules of {}", file, e);
            return Set.of();
        }
    }

    // the split with its core entries replaced by their private copy, made once for their content, which no task writes, so
    // that compilers over the core read only what this compile's core held; the split itself, if it has no core, or the
    // core's files could not be read
    private ModulePathSplit copied(final ModulePathSplit split) {
        final List<File> core = split.core();
        if (core.isEmpty() || split.key().startsWith(CORE_KEY + UNREADABLE)) {
            return split;
        }
        final Path copy = copies.copy(split.key(), dir -> writeCore(core, dir),
            dir -> CORE_KEY + digest(entriesIn(core, dir)), logger);
        logger.debug("[plugin] [EMBEDDED] Core entries {} are read from {}", core, copy);
        return new ModulePathSplit(entriesIn(core, copy), split.key(), split.input());
    }

    // each core entry into a directory of its own, numbered in module path order
    private static void writeCore(final List<File> core, final Path dir) throws IOException {
        for (int i = 0; i < core.size(); i++) {
            final Path target = Files.createDirectories(dir.resolve(String.valueOf(i)));
            for (final File file : moduleFiles(core.get(i))) {
                Files.copy(file.toPath(), target.resolve(file.getName()));
            }
        }
    }

    // the copied entries, in order and of the kind of the entries they copy: a directory, or the one file in it
    private static List<File> entriesIn(final List<File> core, final Path dir) {
        return IntStream.range(0, core.size()).mapToObj(i -> {
            final File entry = core.get(i);
            final Path copy = dir.resolve(String.valueOf(i));
            return (entry.isDirectory() ? copy : copy.resolve(entry.getName())).toFile();
        }).toList();
    }

    private boolean isCore(final File entry, final File outputDir) {
        if (entry.equals(outputDir) || outputDir.equals(entry.getParentFile())) {
            return false;
        }
        return moduleFiles(entry).stream().anyMatch(this::holdsCoreModule);
    }

    private boolean holdsCoreModule(final File file) {
        return moduleNamesIn(file).stream().anyMatch(CORE_MODULES::contains);
    }

    private static List<File> moduleFiles(final File entry) {
        final File[] files = entry.isDirectory() ? entry.listFiles(DirRepository.ModulesOnly) : new File[] {entry};
        return files == null
            ? List.of()
            : Arrays.stream(files).filter(File::isFile).sorted(Comparator.comparing(File::getName)).toList();
    }

    // each core entry's module files by name and content, in order: equal for two extracted copies of one XDK
    private String digest(final List<File> core) {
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
