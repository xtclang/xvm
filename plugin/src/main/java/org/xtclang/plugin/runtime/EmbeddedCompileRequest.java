package org.xtclang.plugin.runtime;

import java.io.File;
import java.io.Serializable;
import java.util.List;
import java.util.Objects;

import org.jetbrains.annotations.Nullable;

/**
 * What an EMBEDDED compile takes from its task's sources, paths and compiler settings.
 *
 * @param publicationMarker the file that the compile makes before it writes the first module, and that the task deletes
 *                          once every module has its final name; it must not exist
 */
public record EmbeddedCompileRequest(
        File outputDir,
        File resourceDir,
        List<File> modulePath,
        List<File> sourceFiles,
        boolean disableWarnings,
        boolean strict,
        boolean qualifiedOutputName,
        @Nullable String xtcVersion,
        @Nullable String timestamp,
        File publicationMarker) implements Serializable {

    public EmbeddedCompileRequest {
        modulePath = List.copyOf(modulePath);
        sourceFiles = List.copyOf(sourceFiles);
        Objects.requireNonNull(publicationMarker);
    }
}
