package org.xtclang.plugin.runtime;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

import org.xtclang.plugin.XtcLauncherRuntime;

import static org.xtclang.plugin.XtcPluginUtils.failure;

/**
 * What identifies the runtime of an EMBEDDED compile: the content of its classpath and of the plugin's code, not
 * their locations.
 */
record RuntimeFingerprint(String plugin, List<String> jars) {

    /**
     * @return the content of the runtime's classpath and of the plugin's code source: equal for two projects that each
     *         extracted the same XDK into a directory of their own, and changed when a self-hosting build rewrites a
     *         jar in place or rebuilds the plugin
     */
    static RuntimeFingerprint of(final XtcLauncherRuntime runtime, final URL pluginCodeSource) {
        return new RuntimeFingerprint(codeSourceContent(pluginCodeSource),
            runtime.classpath().stream().map(RuntimeFingerprint::sha256).toList());
    }

    static String codeSourceContent(final URL location) {
        try {
            final var path = Path.of(location.toURI());
            if (!Files.isDirectory(path)) {
                return sha256(path.toFile());
            }
            // TestKit and development builds can load the plugin from a class directory.
            // Include relative names and contents; neither timestamps nor sizes identify code.
            final var digest = MessageDigest.getInstance("SHA-256");
            try (var files = Files.walk(path)) {
                files.filter(Files::isRegularFile).sorted().forEach(file -> {
                    final var name = path.relativize(file).toString().replace(File.separatorChar, '/');
                    digest.update((name + '\0' + sha256(file.toFile()) + '\0').getBytes(StandardCharsets.UTF_8));
                });
            }
            return toHex(digest.digest());
        } catch (final IOException | URISyntaxException | NoSuchAlgorithmException | IllegalArgumentException e) {
            throw failure(e, "Failed to fingerprint plugin code source: {}", location);
        }
    }

    static String sha256(final File file) {
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = new BufferedInputStream(Files.newInputStream(file.toPath()))) {
                final byte[] buffer = new byte[8192];
                for (int read = input.read(buffer); read >= 0; read = input.read(buffer)) {
                    if (read > 0) {
                        digest.update(buffer, 0, read);
                    }
                }
            }
            return toHex(digest.digest());
        } catch (final IOException | NoSuchAlgorithmException e) {
            throw failure(e, "Failed to fingerprint runtime entry: {}", file.getAbsolutePath());
        }
    }

    static String sha256(final String text) {
        try {
            return toHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime has SHA-256", e);
        }
    }

    private static String toHex(final byte[] bytes) {
        final var builder = new StringBuilder(bytes.length * 2);
        for (final byte value : bytes) {
            builder.append(Character.forDigit((value >>> 4) & 0xF, 16));
            builder.append(Character.forDigit(value & 0xF, 16));
        }
        return builder.toString();
    }
}
