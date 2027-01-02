package org.xtclang.plugin.runtime.impl;

import java.io.File;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.jetbrains.annotations.Nullable;

import org.xvm.asm.DirRepository;

import org.xtclang.plugin.runtime.EmbeddedCompileRequest;

/**
 * What the modules in a task's output directory were made from, which the EMBEDDED compile that wrote them leaves beside
 * that directory. With {@code rebuild = false}, the next one keeps a module only if all of it is the same, by content.
 * The compiler is not part of it: to keep the modules when only the compiler changed is what that setting is for.
 *
 * @param shared  a digest of what every module depends on: the libraries, the settings that change a module, and the
 *                files beside the sources, which any module can embed
 * @param modules each module that was written, by the path of its source file
 */
record CompileRecord(String shared, Map<String, Module> modules) implements Serializable {
    /**
     * @param file    the name of its file
     * @param content a digest of that file
     * @param sources a digest of its sources
     * @param imports the modules of the same compile that it imports
     */
    record Module(String file, String content, String sources, Set<String> imports) implements Serializable {
    }

    /**
     * What a compile is about to read.
     *
     * @param shared  as in the record
     * @param sources a digest of each module's sources, by the path of its source file
     */
    record Inputs(String shared, Map<String, String> sources) {
        /**
         * @throws IOException if a file cannot be read, or the directories hold a loop of links
         */
        static Inputs of(final EmbeddedCompileRequest request, final ModulePathSplit split) throws IOException {
            final var files = new TreeSet<Path>();
            for (final Path root : roots(request)) {
                try (var walk = Files.walk(root, FileVisitOption.FOLLOW_LINKS)) {
                    walk.filter(Files::isRegularFile).forEach(files::add);
                } catch (final UncheckedIOException e) {
                    throw e.getCause();
                }
            }
            final var sources = new TreeMap<String, String>();
            final var owned = new TreeSet<Path>();
            for (final File source : request.sourceFiles()) {
                final Path file = source.toPath();
                final Path directory = file.resolveSibling(source.getName().replaceFirst("\\.x$", ""));
                final var own = files.stream().filter(isSource()
                    .and(each -> each.equals(file) || each.startsWith(directory))).toList();
                owned.addAll(own);
                sources.put(source.getPath(), digest(List.of(), own));
            }
            files.removeAll(owned);
            // the output directory is on the module path once it exists
            final var libraries = split.input().stream().filter(entry -> !entry.equals(request.outputDir())).toList();
            libraries.stream().flatMap(Inputs::moduleFiles).forEach(files::add);
            return new Inputs(digest(List.of(split.key(), libraries, request.qualifiedOutputName(), request.strict(),
                Objects.toString(request.xtcVersion()), Objects.toString(request.timestamp())), files), sources);
        }

        private static Set<Path> roots(final EmbeddedCompileRequest request) {
            final var roots = new TreeSet<Path>();
            request.sourceFiles().forEach(source -> roots.add(source.toPath().toAbsolutePath().getParent()));
            if (request.resourceDir() != null && request.resourceDir().isDirectory()) {
                roots.add(request.resourceDir().toPath());
            }
            return roots;
        }

        private static Predicate<Path> isSource() {
            return file -> file.getFileName().toString().endsWith(".x");
        }

        private static Stream<Path> moduleFiles(final File entry) {
            final File[] files = entry.isDirectory() ? entry.listFiles(DirRepository.ModulesOnly) : new File[] {entry};
            return files == null ? Stream.of() : Stream.of(files).filter(File::isFile).map(File::toPath);
        }
    }

    /**
     * @param log hears why there is none, if there is a file
     * @return the record in the file, or null for none that this plugin can read
     */
    static @Nullable CompileRecord read(final Path file, final Consumer<String> log) {
        if (!Files.exists(file)) {
            return null;
        }
        try (var input = new ObjectInputStream(Files.newInputStream(file))) {
            return (CompileRecord) input.readObject();
        } catch (final IOException | ClassNotFoundException | RuntimeException e) {
            log.accept("[plugin] [EMBEDDED] Cannot read " + file + ": " + e);
            return null;
        }
    }

    void write(final Path file) throws IOException {
        try (var output = new ObjectOutputStream(Files.newOutputStream(file))) {
            output.writeObject(this);
        }
    }

    static String digest(final byte[] content) {
        return HexFormat.of().formatHex(sha256().digest(content));
    }

    // of the settings, and of each file by path and content
    private static String digest(final List<Object> settings, final Collection<Path> files) throws IOException {
        final var digest = sha256();
        settings.forEach(setting -> update(digest, setting));
        for (final Path file : files) {
            update(digest, file);
            final var content = sha256();
            try (var input = new DigestInputStream(Files.newInputStream(file), content)) {
                input.transferTo(OutputStream.nullOutputStream());
            }
            digest.update(content.digest());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void update(final MessageDigest digest, final Object text) {
        digest.update((text + "\0").getBytes(StandardCharsets.UTF_8));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime has SHA-256", e);
        }
    }
}
