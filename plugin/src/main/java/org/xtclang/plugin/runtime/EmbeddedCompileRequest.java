package org.xtclang.plugin.runtime;

import java.io.File;
import java.io.Serializable;
import java.util.List;
import java.util.Objects;

import org.jetbrains.annotations.Nullable;

/**
 * What an EMBEDDED compile takes from its task's sources, paths and compiler settings.
 *
 * @param rebuild           whether every module compiles; otherwise one whose file is as new as its sources and resources
 *                          is kept, unless a module of this compile that it imports was compiled
 * @param publicationMarker the file that the compile makes before it writes the first module, and that the task deletes
 *                          once every module has its final name; it must not exist
 * @param printing          what the compile prints, and where to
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
        boolean rebuild,
        File publicationMarker,
        Printing printing) implements Serializable {

    public EmbeddedCompileRequest {
        modulePath = List.copyOf(modulePath);
        sourceFiles = List.copyOf(sourceFiles);
        Objects.requireNonNull(publicationMarker);
        Objects.requireNonNull(printing);
    }

    /**
     * What a compile prints besides its diagnostics, and where all of it goes.
     *
     * @param verbose     whether it prints what became of each module, and the files that it wrote
     * @param showVersion whether it prints the XDK's version first
     * @param stdout      the file for what it prints; null for the build's log
     * @param stderr      the file for standard error; null for none
     */
    public record Printing(boolean verbose, boolean showVersion, @Nullable File stdout, @Nullable File stderr)
            implements Serializable {
        /**
         * Diagnostics only, to the build's log.
         */
        public static final Printing DEFAULT = new Printing(false, false, null, null);
    }
}
