package org.xtclang.plugin.runtime;

import java.io.File;
import java.io.Serializable;
import java.util.List;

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
        String timestamp) implements Serializable {

    public EmbeddedCompileRequest {
        modulePath = List.copyOf(modulePath);
        sourceFiles = List.copyOf(sourceFiles);
    }
}
