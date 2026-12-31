package org.xtclang.plugin.runtime;

import java.io.File;
import java.io.Serializable;
import java.util.List;

import org.jetbrains.annotations.Nullable;

/**
 * What an EMBEDDED compile takes from its task's sources, paths and compiler settings.
 */
public record EmbeddedCompileRequest(
        File outputDir,
        File resourceDir,
        List<File> modulePath,
        List<File> sourceFiles,
        boolean disableWarnings,
        boolean strict,
        boolean qualifiedOutputName,
        String xtcVersion,
        String timestamp,
        @Nullable File publicationMarker) implements Serializable {

    public EmbeddedCompileRequest(final File outputDir, final File resourceDir, final List<File> modulePath,
            final List<File> sourceFiles, final boolean disableWarnings, final boolean strict,
            final boolean qualifiedOutputName, final String xtcVersion, final String timestamp) {
        this(outputDir, resourceDir, modulePath, sourceFiles, disableWarnings, strict, qualifiedOutputName,
            xtcVersion, timestamp, null);
    }

    public EmbeddedCompileRequest {
        modulePath = List.copyOf(modulePath);
        sourceFiles = List.copyOf(sourceFiles);
    }
}
