package org.xvm.tool;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.google.gson.GsonBuilder;

import org.xvm.asm.Constant;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.ErrorListener.Site;
import org.xvm.asm.XvmStructure;

import org.xvm.compiler.Source;

/**
 * The diagnostics of {@code xtc build --diagnostics json}: one JSON document with the
 * {@code succeeded} and {@code diagnostics} fields of the language server's {@code xtc/build}
 * result (lang/protocol's {@code BuildResponse}): whether the build succeeded, and the diagnostics
 * grouped by the URI of their source file. Each has a zero-based range, an LSP severity (1 error
 * to 4 hint), its code, its source and its message, in the shapes the server gives them. A
 * diagnostic placed in no source file, such as a missing module, is grouped under the empty URI.
 * Where the document cannot say where a diagnostic is, on a declaration, or in a source with no
 * name or one that is not a valid path, its message starts with {@code In <where>: }: the
 * declaration's name, or the source's. The diagnostics are kept as the compiler reports them, and
 * the document is written once the build ends.
 */
final class JsonDiagnostics {
    /**
     * The name that the language server gives as each diagnostic's source.
     */
    private static final String SOURCE = "Ecstasy";

    /**
     * The console that the document goes to.
     */
    private final Console console;

    /**
     * The diagnostics by the URI of their source file, in the order of each file's first.
     */
    private final Map<String, List<Diagnostic>> mapDiagnostics = new LinkedHashMap<>();

    /**
     * @param console  the console that the document goes to
     */
    JsonDiagnostics(Console console) {
        this.console = console;
    }

    record Position(int line, int character) {}

    record Range(Position start, Position end) {}

    record Diagnostic(Range range, int severity, String code, String source, String message) {}

    record Document(String uri, List<Diagnostic> diagnostics) {}

    record Report(boolean succeeded, List<Document> diagnostics) {}

    /**
     * Keep a diagnostic that the compiler reported for the document, its message formatted now.
     *
     * @param err  the diagnostic
     */
    void add(ErrorInfo err) {
        Site   site  = err.site();
        String sUri  = site instanceof Site.In(Source source, _, _) ? uriOf(source) : "";
        Range  range = site instanceof Site.In(_, long lPosStart, long lPosEnd)
                ? new Range(positionOf(lPosStart), positionOf(lPosEnd))
                : new Range(new Position(0, 0), new Position(0, 0));
        int    nSev  = switch (err.getSeverity()) {
            case FATAL, ERROR -> 1;
            case WARNING      -> 2;
            case INFO         -> 3;
            case NONE         -> 4;
        };
        // where the document cannot say where the diagnostic is, its message does, as the language
        // server's does of a source it has no document for; the server places a diagnostic on a
        // declaration at the declaration, which this document cannot
        String sWhere = switch (site) {
            case Site.In(Source source, _, _) when sUri.isEmpty() ->
                    Objects.requireNonNullElse(source.getFileName(), "an unidentified source");
            case Site.At(XvmStructure xs) -> identityOf(xs);
            default -> null;
        };
        String sMessage = sWhere == null
                ? err.getMessage()
                : "In " + sWhere + ": " + err.getMessage();
        // a message that cannot be formatted has thrown by now, so it leaves no empty group
        mapDiagnostics.computeIfAbsent(sUri, _ -> new ArrayList<>())
                .add(new Diagnostic(range, nSev, err.getCode(), SOURCE, sMessage));
    }

    /**
     * Write the document.
     *
     * @param fSucceeded  true if the build succeeded
     */
    void write(boolean fSucceeded) {
        List<Document> documents = mapDiagnostics.entrySet().stream()
                .map(entry -> new Document(entry.getKey(), entry.getValue()))
                .toList();
        console.out(new GsonBuilder().disableHtmlEscaping().create()
                .toJson(new Report(fSucceeded, documents)));
    }

    /**
     * @return the URI of the source's file, or the empty URI for a source with no name or one that
     *         is not a valid path
     */
    private static String uriOf(Source source) {
        String sFile = source.getFileName();
        if (sFile != null) {
            try {
                return Path.of(sFile).toAbsolutePath().normalize().toUri().toString();
            } catch (InvalidPathException _) {
                // a name that is not a valid path
            }
        }
        return "";
    }

    /**
     * @return the name of the structure's identity, or of the identity of the nearest structure
     *         containing it that has one, as a message names it; null if none has one
     */
    private static String identityOf(XvmStructure xs) {
        for (XvmStructure each = xs; each != null; each = each.getContaining()) {
            Constant constId = each.getIdentityConstant();
            if (constId != null) {
                return constId.getValueString();
            }
        }
        return null;
    }

    private static Position positionOf(long lPos) {
        return new Position(Source.calculateLine(lPos), Source.calculateOffset(lPos));
    }
}
