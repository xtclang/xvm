package org.xvm.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import static org.xvm.asm.ErrorListener.NOWHERE;
import static org.xvm.asm.ErrorListener.at;
import static org.xvm.asm.ErrorListener.in;

import java.io.IOException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.List;

import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.api.XdkModules;

import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.FileStructure;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.compiler.Source;

import org.xvm.tool.LauncherOptions.CompilerOptions;

/**
 * {@code xtc build --diagnostics json} writes one JSON document on standard output, with the fields
 * of the language server's {@code xtc/build} result that it has, and every other message on
 * standard error.
 */
class CompilerJsonDiagnosticsTest {
    private static final String NONE_SUCCEEDED = "{\"succeeded\":true,\"diagnostics\":[]}";
    private static final String NONE_FAILED    = "{\"succeeded\":false,\"diagnostics\":[]}";

    @TempDir
    Path work;

    @Test
    void aFailedBuildReportsEachDiagnosticWithItsFileCodeAndRange() throws Exception {
        Path     source  = write("""
                module Hello {
                    void run() {
                        Int x = "text";
                    }
                }
                """);
        Captured console = new Captured();
        assertEquals(1, build(console, source));
        assertPrinted(console.stderr(), "COMPILER-43", "the text form is on standard error");

        String uri = source.toRealPath().toUri().toString();
        assertEquals(List.of("""
                {"succeeded":false,"diagnostics":[{"uri":"%s","diagnostics":[\
                {"range":{"start":{"line":2,"character":16},"end":{"line":2,"character":22}},\
                "severity":1,"code":"COMPILER-43","source":"Ecstasy","message":\
                "COMPILER-43: Type mismatch: \\"Int\\" expected, \\"String\\" found."}]}]}"""
                .formatted(uri)), console.stdout());
    }

    /**
     * Linking reports the missing module as FATAL, which aborts the build at once: the document is
     * written all the same.
     */
    @Test
    void aDiagnosticInNoSourceFileHasTheEmptyUri() throws Exception {
        Captured console = new Captured();
        assertEquals(1, build(console,
                write("module Hello { package other import missing.example.org; }\n")));
        assertEquals(List.of("""
                {"succeeded":false,"diagnostics":[{"uri":"","diagnostics":[%s]}]}"""
                .formatted(missing("", "missing.example.org"))), console.stdout());
    }

    @Test
    void aSucceededBuildWritesADocumentWithNoDiagnostics() throws Exception {
        Captured console = new Captured();
        assertEquals(0, build(console, write("module Hello {}\n")));
        assertEquals(List.of(NONE_SUCCEEDED), console.stdout());
    }

    @Test
    void aMissingSourceFileIsReportedOnStandardErrorOnly() {
        Captured console = new Captured();
        assertEquals(1, build(console, work.resolve("Missing.x")));
        assertEquals(List.of(NONE_FAILED), console.stdout());
        assertPrinted(console.stderr(), "Missing.x", "the missing file is reported on standard error");
    }

    @Test
    void anUnknownFormatIsRefusedWithNoDocument() throws Exception {
        Captured console = new Captured();
        assertEquals(1, Launcher.launch(Launcher.CMD_BUILD, new String[] {"--diagnostics", "xml",
                "-o", work.resolve("out").toString(), write("module Hello {}\n").toString()},
                console, new ErrorList(25)));
        assertPrinted(console.stdout(), "The --diagnostics \"xml\" is neither",
                "the refusal is on standard output");
        assertTrue(console.stdout().stream().noneMatch(line -> line.startsWith("{")),
                () -> "no document: " + console.stdout());
        // validating the options makes the output directory, but nothing is built
        assertFalse(Files.exists(work.resolve("out").resolve("Hello.xtc")));
    }

    @Test
    void aWarningIsInTheDocumentUnlessWarningsAreOff() throws Exception {
        Path               file    = work.resolve("A.x");
        Consumer<Compiler> warning = compiler -> compiler.warn("COMPILER-137",
                in(new Source("", file.toString()), 0, 0), "x", "Int", "Int");

        Captured console = new Captured();
        assertEquals(0, report(console, warning));
        assertEquals(List.of("""
                {"succeeded":true,"diagnostics":[{"uri":"%s","diagnostics":[%s]}]}"""
                .formatted(file.toUri(), diagnostic(2, "COMPILER-137", "COMPILER-137: The " +
                        "evaluating expression \\\"x\\\" has a type of \\\"Int\\\"; it always " +
                        "matches type \\\"Int\\\"."))), console.stdout());

        Captured quiet = new Captured();
        assertEquals(0, report(quiet, warning, "--nowarn"));
        assertEquals(List.of(NONE_SUCCEEDED), quiet.stdout());
    }

    @Test
    void theDocumentGroupsDiagnosticsByFileInTheOrderTheyAreFirstReported() throws Exception {
        Source          a     = new Source("", work.resolve("A.x").toString());
        Source          b     = new Source("", work.resolve("B.x").toString());
        ModuleStructure hello = new FileStructure("Hello").getModule();

        Captured console = new Captured();
        assertEquals(1, report(console, compiler -> {
            compiler.error("COMPILER-24", in(a, 0, 0), "one");
            compiler.error("COMPILER-24", at(hello), "two");
            compiler.error("COMPILER-24", in(b, 0, 0), "three");
            compiler.error("COMPILER-24", in(a, 0, 0), "four");
            compiler.error("COMPILER-24", in(new Source(""), 0, 0), "five");
            compiler.error("COMPILER-24", in(new Source("", "bad\0.x"), 0, 0), "six");
        }));
        assertEquals(List.of("""
                {"succeeded":false,"diagnostics":[{"uri":"%s","diagnostics":[%s,%s]},\
                {"uri":"","diagnostics":[%s,%s,%s]},{"uri":"%s","diagnostics":[%s]}]}"""
                .formatted(work.resolve("A.x").toUri(), missing("", "one"), missing("", "four"),
                        missing("In Hello: ", "two"), missing("In an unidentified source: ", "five"),
                        missing("In bad\\u0000.x: ", "six"), work.resolve("B.x").toUri(),
                        missing("", "three"))), console.stdout());
    }

    /**
     * A diagnostic whose message cannot be formatted, such as one of an unknown code, is not in the
     * document, which is written all the same, and the error listener still gets it.
     */
    @Test
    void aDiagnosticThatCannotBeFormattedLeavesTheDocumentWhole() throws Exception {
        Captured  console = new Captured();
        ErrorList errs    = new ErrorList(25);
        assertEquals(1, report(console, errs, compiler -> compiler.error("NO-SUCH-CODE", NOWHERE)));
        assertEquals(List.of(NONE_FAILED), console.stdout());
        assertEquals(List.of("NO-SUCH-CODE"),
                errs.getErrors().stream().map(ErrorInfo::getCode).toList());
    }

    @Test
    void aCacheWarningIsDisplayedOncePerCommandAndDeliveredForEveryRepository() throws IOException {
        for (String option : List.of("--strict", "--nowarn", "--verbose")) {
            var console = new Captured();
            var events  = new ArrayList<ErrorInfo>();
            int result = report(console, ErrorListener.collecting(events::add), compiler -> {
                for (int i = 0; i < 3; i++) {
                    compiler.warn(ModuleRepository.UNUSABLE_CACHE_SETTING, NOWHERE, "XTC_CACHE_DIR", "relative");
                }
            }, option);
            assertEquals(option.equals("--strict") ? 1 : 0, result);
            assertEquals(3, events.size());
            assertEquals(1, events.stream().map(ErrorInfo::genUID).distinct().count());
            int printed = option.equals("--nowarn") ? 0 : 1;
            assertEquals(printed, console.stderr().stream().filter(line -> line.contains("REPOSITORY-03")).count());
            String document = console.stdout().getFirst();
            assertEquals(printed, document.split("\"code\":\"REPOSITORY-03\"", -1).length - 1, document);
        }
    }

    @Test
    void aModuleFileThatTheModulePathCannotReadIsAWarningOfTheDocument() throws Exception {
        Path     lib     = Files.createDirectory(work.resolve("lib"));
        Path     broken  = Files.writeString(lib.resolve("broken.xtc"), "not a compiled module");
        Captured console = new Captured();
        assertEquals(0, build(console, write("module Hello {}\n"), "-L", lib.toString()));

        // the reason is the reading's own, which the document's end follows
        String document = String.join("\n", console.stdout());
        String reported = """
                {"succeeded":true,"diagnostics":[{"uri":"","diagnostics":[\
                {"range":{"start":{"line":0,"character":0},"end":{"line":0,"character":0}},\
                "severity":2,"code":"REPOSITORY-01","source":"Ecstasy","message":\
                "REPOSITORY-01: Unable to read the module file \\"%s\\":\s""".formatted(
                        broken.toString().replace("\\", "\\\\"));
        assertEquals(1, console.stdout().size(), document);
        assertTrue(document.startsWith(reported) && document.endsWith("\"}]}]}"), document);
    }

    @Test
    void strictRejectsAnEmptyModuleAndNowarnSuppressesItsWarning() throws Exception {
        Path lib = Files.createDirectory(work.resolve("lib"));
        Files.createFile(lib.resolve("empty.xtc"));
        assertUnreadable(lib);
    }

    @Test
    void strictRejectsAModuleWithoutReadPermission() throws Exception {
        Path lib  = Files.createDirectory(work.resolve("lib"));
        Path file = Files.writeString(lib.resolve("denied.xtc"), "module");
        try {
            assumeTrue(file.toFile().setReadable(false, false) && !file.toFile().canRead());
            assertUnreadable(lib);
        } finally {
            file.toFile().setReadable(true);
        }
    }

    private void assertUnreadable(Path lib) throws IOException {
        Path source = write("module Hello {}\n");
        for (int i = 0; i < 2; i++) {
            Captured strict = new Captured();
            assertEquals(1, build(strict, source, "--strict", "-L", lib.toString()));
            assertPrinted(strict.stdout(), "REPOSITORY-01", "the unreadable file");
            assertFalse(strict.stdout().getFirst().contains(": null\""));
        }

        Captured quiet = new Captured();
        assertEquals(0, build(quiet, source, "--nowarn", "-L", lib.toString()));
        assertEquals(List.of(NONE_SUCCEEDED), quiet.stdout());
    }

    private static void assertPrinted(List<String> lines, String sText, String sWhat) {
        assertTrue(lines.stream().anyMatch(line -> line.contains(sText)), () -> sWhat + ": " + lines);
    }

    private Path write(String sText) throws IOException {
        // in a directory of its own, as the compiler takes the source's directory for its resources
        Path source = Files.createDirectories(work.resolve("src")).resolve("Hello.x");
        Files.writeString(source, sText);
        return source;
    }

    private int build(Console console, Path source, String... modulePath) {
        List<String> listArgs = new ArrayList<>(List.of("--diagnostics", "json",
                "-L", XdkModules.directory().getPath(), "-o", work.resolve("out").toString()));
        listArgs.addAll(List.of(modulePath));
        listArgs.add(source.toString());
        return Launcher.launch(Launcher.CMD_BUILD, listArgs.toArray(String[]::new), console,
                new ErrorList(25));
    }

    private int report(Captured console, Consumer<Compiler> reports, String... args)
            throws IOException {
        return report(console, new ErrorList(25), reports, args);
    }

    /**
     * Run {@code xtc build --diagnostics json} over a source with a compilation that reports only
     * what {@code reports} does, without the XDK.
     */
    private int report(Captured console, ErrorListener errs, Consumer<Compiler> reports, String... args)
            throws IOException {
        List<String> listArgs = new ArrayList<>(List.of("--diagnostics", "json"));
        listArgs.addAll(List.of(args));
        listArgs.add(write("module Hello {}\n").toString());
        return new Compiler(CompilerOptions.parse(listArgs.toArray(String[]::new)), console, errs) {
            @Override
            protected int process() {
                reports.accept(this);
                return checkErrors();
            }
        }.run();
    }

    /**
     * @return the JSON of a diagnostic of a whole file
     */
    private static String diagnostic(int nSeverity, String sCode, String sMessage) {
        return """
                {"range":{"start":{"line":0,"character":0},"end":{"line":0,"character":0}},\
                "severity":%d,"code":"%s","source":"Ecstasy","message":"%s"}"""
                .formatted(nSeverity, sCode, sMessage);
    }

    /**
     * @return the JSON of an error that the module {@code sModule} cannot be found
     */
    private static String missing(String sWhere, String sModule) {
        return diagnostic(1, "COMPILER-24",
                sWhere + "COMPILER-24: Cannot find a module \\\"" + sModule + "\\\".");
    }

    /**
     * A console that keeps what it is asked to print on standard output and on standard error, one
     * entry per call.
     */
    private record Captured(List<String> stdout, List<String> stderr) implements Console {
        Captured() {
            this(new ArrayList<>(), new ArrayList<>());
        }

        @Override
        public String out(Object o) {
            return keep(stdout, o);
        }

        @Override
        public String err(Object o) {
            return keep(stderr, o);
        }

        private static String keep(List<String> lines, Object o) {
            String s = String.valueOf(o);
            lines.add(s);
            return s;
        }
    }
}
