package org.xtclang.plugin.runtime.impl;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

import org.jetbrains.annotations.Nullable;

import org.xvm.asm.DirRepository;

import org.xtclang.plugin.runtime.EmbeddedCompileRequest;

/**
 * What an EMBEDDED compile made its task's modules from, and what it wrote, which it leaves beside the output directory.
 * With {@code rebuild = false}, the next one keeps the modules if both are the same. The compiler is not part of it: to
 * keep the modules when only the compiler changed is what that setting is for.
 *
 * @param inputs  a digest of the sources, the files beside them, the resources, the libraries and the settings
 * @param outputs a digest of the module files
 */
record CompileRecord(String inputs, String outputs) {
    /**
     * @return the digest of what a compile reads, but for its compiler; null if that cannot be read, which the compile reports
     */
    static @Nullable String inputs(final EmbeddedCompileRequest request, final ModulePathSplit split) {
        try {
            final var files = new TreeSet<Path>();
            final var sources = new ArrayList<Path>();
            for (final File source : request.sourceFiles()) {
                // the compiler takes a module's other sources from beside the file that a link leads to
                addTree(source.toPath().toAbsolutePath().getParent(), files);
                addTree(source.toPath().toRealPath().getParent(), files);
                sources.add(source.toPath().toRealPath());
            }
            if (request.resourceDir() != null && request.resourceDir().isDirectory()) {
                addTree(request.resourceDir().toPath(), files);
            }
            // the output directory is on the module path once it exists
            final var libraries = split.input().stream().filter(entry -> !entry.equals(request.outputDir())).toList();
            final var digest = sha256();
            for (final Object setting : List.of(split.key(), request.sourceFiles(), sources, libraries, request.strict(),
                    request.qualifiedOutputName(), Objects.toString(request.xtcVersion()),
                    Objects.toString(request.timestamp()),
                    // where the libraries' index goes, of which a strict compile may fail
                    Objects.toString(System.getenv("XTC_CACHE_DIR")), System.getProperty("xtc.cache.directory", ""))) {
                update(digest, setting);
            }
            for (final Path file : files) {
                // a module can embed a directory, with the times of what is in it
                if (!file.toString().endsWith(".x")) {
                    update(digest, Files.getLastModifiedTime(file));
                }
            }
            update(digest, files);
            add(digest, files);
            for (final File library : libraries) {
                add(digest, moduleFiles(library).stream().map(File::toPath).toList());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (final IOException | UncheckedIOException e) {
            return null;
        }
    }

    /**
     * @return the digest of the module files in an output directory
     */
    static String outputs(final File directory) throws IOException {
        final var digest = sha256();
        add(digest, moduleFiles(directory).stream().map(File::toPath).toList());
        return HexFormat.of().formatHex(digest.digest());
    }

    /**
     * @return the module files of a module path entry, by name
     */
    static List<File> moduleFiles(final File entry) {
        final File[] files = entry.isDirectory() ? entry.listFiles(DirRepository.ModulesOnly) : new File[] {entry};
        return files == null ? List.of() : Arrays.stream(files).filter(File::isFile).sorted().toList();
    }

    /**
     * @return the record in the file; null without one that can be read
     */
    static @Nullable CompileRecord read(final Path file) {
        try {
            final List<String> lines = Files.readAllLines(file);
            return lines.size() == 2 ? new CompileRecord(lines.getFirst(), lines.getLast()) : null;
        } catch (final IOException e) {
            return null;
        }
    }

    void write(final Path file) throws IOException {
        Files.write(file, List.of(inputs, outputs));
    }

    private static void addTree(final Path root, final Collection<Path> files) throws IOException {
        if (!files.contains(root)) {
            try (var walk = Files.walk(root, FileVisitOption.FOLLOW_LINKS)) {
                walk.forEach(files::add);
            }
        }
    }

    // each file's path and content
    private static void add(final MessageDigest digest, final Collection<Path> files) throws IOException {
        for (final Path file : files) {
            if (Files.isRegularFile(file)) {
                update(digest, file);
                final var content = sha256();
                try (var input = new DigestInputStream(Files.newInputStream(file), content)) {
                    input.transferTo(OutputStream.nullOutputStream());
                }
                digest.update(content.digest());
            }
        }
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
