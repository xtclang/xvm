package org.xvm.compiler.grammar;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import org.xvm.compiler.Source;

import org.xvm.tool.ResourceDir;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that {@code doc/bnf.x} accepts the Ecstasy code that the parser accepts: every {@code .x}
 * file of the repository's modules, tests and bridges that the parser reads without errors must
 * also be accepted by a {@link BnfCheck}. The paths of file literals, such as
 * {@code #./CharCats.dat}, resolve to the source file itself, and those of directory literals to its
 * directory, since only their syntax matters here.
 *
 * <p>The test also reports the rules that no accepted file completes, which are dead or only
 * written for syntax that the code base does not use, and the rules that nothing reaches. The
 * report goes to {@code javatools/build/grammar/corpus.txt}.
 *
 * <p>It reads all of the repository's Ecstasy sources, so it runs in its own task, which
 * {@code check} depends on:
 * <pre>
 * ./gradlew :javatools:grammarCorpusTest
 * </pre>
 */
public class GrammarCorpusTest {
    @Test
    @Timeout(value = 10, unit = TimeUnit.MINUTES)
    public void bnfAcceptsWhatTheParserAccepts() throws IOException {
        BnfGrammar   bnf       = BnfGrammar.parse("doc/bnf.x", Files.readString(GrammarDocsTest.bnfFile()), 1);
        BnfCheck     check     = new BnfCheck(bnf);
        BitSet       completed = new BitSet();
        List<String> rejected  = new ArrayList<>();
        List<String> skipped   = new ArrayList<>();
        int          files     = 0;
        int          accepted  = 0;
        int          refused   = 0;
        long         pieces    = 0;
        for (Path path : corpus()) {
            ++files;
            String name = GrammarDocsTest.repository().relativize(path).toString();
            if (name.equals(IMPLICITS)) {
                skipped.add(name + ": a list of imports, which Parser.parseImplicits reads");
                continue;
            }

            BnfCheck.Outcome outcome = check.check(() -> AnyPathSource.of(path.toFile()), completed);
            if (outcome.parserError().isPresent()) {
                skipped.add(name + ":" + outcome.parserError().get());
                continue;
            }
            pieces += outcome.pieces();
            if (outcome.accepted()) {
                ++accepted;
            } else {
                ++refused;
                outcome.failures().forEach(failure -> rejected.add(name + ":" + failure));
            }
        }

        TokenGrammar grammar = check.grammar();
        Set<String>  unused  = new TreeSet<>(grammar.reached());
        completed.stream().forEach(p -> unused.remove(grammar.names().get(grammar.productions().get(p).lhs())));
        unused.removeAll(BnfCheck.TOKEN_RULES.keySet());
        Set<String> unreached = new TreeSet<>(bnf.rules().keySet());
        unreached.removeAll(grammar.reached());

        StringBuilder report = new StringBuilder();
        report.append("files: ").append(files).append(", checked: ").append(files - skipped.size())
              .append(", accepted by doc/bnf.x: ").append(accepted).append(", rejected: ").append(refused)
              .append(", pieces read: ").append(pieces).append('\n');
        report.append("\nrejected (file:line:column: what was found, and what the grammar expected):\n");
        rejected.forEach(line -> report.append("  ").append(line).append('\n'));
        report.append("\nrules of the syntax that no accepted file completes (").append(unused.size())
              .append("):\n");
        unused.forEach(rule -> report.append("  ").append(rule).append('\n'));
        report.append("\nrules that only lexical rules reach, or that nothing reaches (").append(unreached.size())
              .append("):\n");
        unreached.forEach(rule -> report.append("  ").append(rule).append('\n'));
        report.append("\nfiles left out: the parser reports errors in them, or they are not compilation units (")
              .append(skipped.size()).append("):\n");
        skipped.forEach(file -> report.append("  ").append(file).append('\n'));

        Path out = Path.of("build", "grammar", "corpus.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report);
        System.out.println(report);

        int rejectedFiles = refused;
        assertTrue(rejected.isEmpty(), () -> rejectedFiles + " of the files that the parser accepts are"
                + " rejected by doc/bnf.x; see " + out.toAbsolutePath() + "\n" + String.join("\n", rejected));
    }

    /**
     * @return the {@code .x} files of the repository's modules, manual tests, TCK and bridges
     */
    static List<Path> corpus() throws IOException {
        Path       root = GrammarDocsTest.repository();
        List<Path> dirs = new ArrayList<>();
        try (Stream<Path> children = Files.list(root)) {
            children.filter(dir -> dir.getFileName().toString().startsWith("lib_"))
                    .map(dir -> dir.resolve("src")).forEach(dirs::add);
        }
        for (String dir : List.of("manualTests", "tck", "javatools_bridge", "javatools_turtle")) {
            dirs.add(root.resolve(dir).resolve("src"));
        }

        List<Path> files = new ArrayList<>();
        for (Path dir : dirs.stream().filter(Files::isDirectory).sorted().toList()) {
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(file -> file.toString().endsWith(".x") && Files.isRegularFile(file))
                        .sorted().forEach(files::add);
            }
        }
        return files;
    }

    /**
     * The file of the imports that every module has, which is not a compilation unit.
     */
    private static final String IMPLICITS = "lib_ecstasy/src/main/resources/implicit.x";

    /**
     * A source file whose path literals resolve against the directory that holds it, whether they
     * start with {@code "/"} or not. A path that names nothing there still resolves: to that
     * directory if it ends with {@code "/"}, and to the source file itself if it does not, so that
     * only a file's syntax keeps it out of the corpus.
     */
    private static final class AnyPathSource extends Source {
        private AnyPathSource(File file) throws IOException {
            super(file);
            this.file = file;
        }

        static Source of(File file) {
            try {
                return new AnyPathSource(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public Object resolvePath(String path) {
            File dir      = file.getAbsoluteFile().getParentFile();
            File resource = new File(dir, path.startsWith("/") ? path.substring(1) : path);
            if (resource.isDirectory()) {
                return new ResourceDir(resource);
            }
            if (resource.isFile()) {
                return resource;
            }
            return path.endsWith("/") ? new ResourceDir(dir) : file;
        }

        private final File file;
    }
}
