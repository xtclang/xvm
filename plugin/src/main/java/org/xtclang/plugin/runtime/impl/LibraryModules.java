package org.xtclang.plugin.runtime.impl;

import static java.util.Objects.requireNonNull;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jetbrains.annotations.NotNull;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.FileRepository;
import org.xvm.asm.FileStructure;
import org.xvm.asm.LinkedRepository;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.Version;

/**
 * The library modules that the EMBEDDED compiles of one compiler share. A compile still links private copies of the
 * modules that it uses, which the module-set call makes, as the command line does. But a module file that an earlier
 * compile with that compiler loaded comes from memory instead of being read and deserialized again, as long as its
 * content is the same. So a library that many others import is loaded once per compiler instead of once per compile.
 *
 * <p>The compiles that share these modules must run one at a time, as the lease of a compiler
 * ({@link EmbeddedCompilers.Lease}) makes them.
 */
final class LibraryModules {
    private final ModuleFiles<FileStructure> files =
        new ModuleFiles<>(content -> new FileStructure(new ByteArrayInputStream(content)),
            structure -> structure.getModule().isModified());

    /**
     * Returns the input repository of one module-set compile: a repository for each entry, whose modules are the ones
     * that an earlier compile with these library modules read from the same content. The call copies each module it
     * links into a build repository of its own, as the command line's library repository does.
     *
     * @param entries the input entries of the module path
     * @param errs    the listener that a module file that cannot be read is reported to
     * @param log     hears of each module file whether it was read or reused
     * @return the input repository; null if there are no entries
     */
    ModuleRepository inputRepository(final List<File> entries, final @NotNull ErrorListener errs,
            final Consumer<String> log) {
        requireNonNull(errs, "errs");
        return entries.isEmpty()
            ? null
            : new LinkedRepository(entries.stream()
                .map(entry -> repositoryOf(entry, errs, log))
                .toArray(ModuleRepository[]::new));
    }

    /**
     * @return how many times a module file was read
     */
    int fileReads() {
        return files.fileReads();
    }

    /**
     * @return how many times a module file that an earlier compile read was used again
     */
    int reuses() {
        return files.reuses();
    }

    /**
     * Returns the repository of one module path entry: a directory, whose module files are those that
     * {@link DirRepository} takes, or a module file. Each file must hold one module. Anything else, or a file that
     * cannot be read, gets the repository that the command line would use, which reports it to the compile's listener.
     */
    private ModuleRepository repositoryOf(final File entry, final ErrorListener errs, final Consumer<String> log) {
        final var moduleFiles = entry.isDirectory()
            ? entry.listFiles(DirRepository.ModulesOnly)
            : entry.isFile() ? new File[] {entry} : null;
        if (moduleFiles == null) {
            return repository(entry, errs);
        }
        // As DirRepository does: of files with the same module name, the newest wins, and of those as new, the last
        // The times are read once, as a sort fails if they change while it compares them
        final var times = Arrays.stream(moduleFiles).collect(Collectors.toMap(Function.identity(), File::lastModified));
        Arrays.sort(moduleFiles, Comparator.comparingLong(times::get));
        final var modules = new HashMap<String, ModuleStructure>();
        for (final var file : moduleFiles) {
            final FileStructure structure;
            final int reuses = files.reuses();
            try {
                structure = files.get(file);
                log.accept((files.reuses() > reuses ? "Reused " : "Read ") + file);
            } catch (final IOException | RuntimeException e) {
                log.accept("Cannot read " + file + " apart from its directory: " + e);
                return repository(entry, errs);
            }
            if (structure.children().stream().filter(module -> !module.isFingerprint()).count() != 1) {
                return repository(entry, errs);
            }
            final var module = structure.getModule();
            modules.put(module.getIdentityConstant().getName(), module);
        }
        return new SharedModules(entry, modules, errs);
    }

    /**
     * The modules of one module path entry that the compiles of one compiler share. The module-set call
     * copies a module before a compile links it, so none of them changes. A load by version, which no XDK library
     * uses, goes to the repository that the command line would use for the entry, as it registers the module's
     * constants into the compiled module's pool.
     */
    private static final class SharedModules implements ModuleRepository {
        private final File entry;
        private final Map<String, ModuleStructure> modules;
        private final ModuleRepository standard;

        private SharedModules(final File entry, final Map<String, ModuleStructure> modules, final ErrorListener errs) {
            this.entry = entry;
            this.modules = modules;
            // DirRepository reports invalid cache settings even if no versioned module is requested.
            this.standard = repository(entry, errs);
        }

        @Override
        public Set<String> getModuleNames() {
            return modules.keySet();
        }

        @Override
        public ModuleStructure loadModule(final String name) {
            return modules.get(name);
        }

        @Override
        public ModuleStructure loadModule(final String name, final Version version, final boolean exact) {
            return standard.loadModule(name, version, exact);
        }

        @Override
        public void storeModule(final ModuleStructure module) throws IOException {
            throw new IOException("repository is read-only: " + this);
        }

        @Override
        public String toString() {
            return "SharedModules(" + entry + ")";
        }
    }

    /**
     * @return a read-only repository of a module directory or module file, as the command line makes one
     */
    private static ModuleRepository repository(final File entry, final ErrorListener errs) {
        return entry.isDirectory() ? new DirRepository(entry, true, errs) : new FileRepository(entry, true, errs);
    }
}
