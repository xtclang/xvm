package org.xvm.compiler.grammar;

import java.io.IOException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import org.xvm.compiler.Token.Id;

import org.xvm.compiler.grammar.BnfGrammar.Alternative;
import org.xvm.compiler.grammar.BnfGrammar.Rule;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that the two documents that state the Ecstasy grammar agree: {@code doc/bnf.x}, and the
 * grammar blocks ({@code <pre>{@code ...}</pre>}) of the Javadoc of {@code Parser.java}.
 *
 * <p>The conventions that the Javadoc follows:
 * <ul>
 * <li>Each rule of a block must equal the rule of the same name in {@code doc/bnf.x}: the same
 *     alternatives, in the same order, compared symbol by symbol, with {@code 'x'} and {@code "x"}
 *     the same terminal. Comments do not count.</li>
 * <li>A block may state only some alternatives of a rule, in {@code doc/bnf.x}'s order, if it says
 *     so with an alternative that is just {@code ...}.</li>
 * <li>Javadoc writes {@code T0D0} (with zeros) for {@code TODO}, so that IDEs do not take the
 *     grammar for a to-do comment.</li>
 * <li>A block that states a grammar of its own, which is not part of the language's, starts with
 *     the comment line {@value #OWN_GRAMMAR}.</li>
 * </ul>
 *
 * <p>The test also checks {@code doc/bnf.x} itself: every name that it refers to is a rule, or a
 * name that the Ecstasy spec defines; and every token of {@link Id} is a terminal of it.
 */
public class GrammarDocsTest {
    @Test
    public void javadocGrammarMatchesBnf() throws IOException {
        BnfGrammar   bnf      = bnf();
        List<String> problems = new ArrayList<>();
        int          blocks   = 0;
        int          rules    = 0;
        for (Block block : javadocBlocks()) {
            if (block.text().strip().startsWith(OWN_GRAMMAR)) {
                continue;
            }

            ++blocks;
            BnfGrammar javadoc = BnfGrammar.parse("Parser.java", block.text().replace("T0D0", "TODO"), block.line());
            if (javadoc.rules().isEmpty()) {
                problems.add("Parser.java:" + block.line() + ": a grammar block without rules");
            }
            for (Rule rule : javadoc.rules().values()) {
                ++rules;
                bnf.rule(rule.name()).ifPresentOrElse(
                        expected -> compare(rule, expected).ifPresent(problems::add),
                        () -> problems.add("Parser.java:" + rule.line() + ": rule " + rule.name()
                                + " is not in doc/bnf.x"));
            }
        }

        assertTrue(blocks > 0 && rules > 0, "no grammar blocks found in Parser.java");
        String counts = rules + " rules in the " + blocks + " grammar blocks";
        assertTrue(problems.isEmpty(), () -> problems.size() + " of the " + counts
                + " of Parser.java disagree with doc/bnf.x:\n" + String.join("\n", problems));
    }

    @Test
    public void bnfRefersOnlyToDefinedNames() throws IOException {
        BnfGrammar   bnf      = bnf();
        List<String> problems = new ArrayList<>();
        for (Rule rule : bnf.rules().values()) {
            for (Alternative alt : rule.alternatives()) {
                for (String symbol : alt.symbols()) {
                    Matcher reference = BnfGrammar.REFERENCE.matcher(symbol);
                    if (alt.isMore()) {
                        problems.add("doc/bnf.x:" + alt.line() + ": \"...\" belongs only in the Javadoc");
                    } else if (reference.matches() && !MARKERS.contains(reference.group(1))
                            && bnf.rule(reference.group(1)).isEmpty() && !SPEC_NAMES.contains(reference.group(1))) {
                        problems.add("doc/bnf.x:" + alt.line() + ": " + rule.name() + " refers to "
                                + reference.group(1) + ", which is not a rule");
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), () -> String.join("\n", problems));
    }

    @Test
    public void everyTokenIsInBnf() throws IOException {
        Set<String> terminals = new TreeSet<>();
        for (Rule rule : bnf().rules().values()) {
            for (Alternative alt : rule.alternatives()) {
                for (String symbol : alt.symbols()) {
                    Matcher terminal = BnfGrammar.TERMINAL.matcher(symbol);
                    if (terminal.matches()) {
                        terminals.add(terminal.group(2));
                    }
                }
            }
        }

        List<String> missing = Arrays.stream(Id.values())
                .filter(id -> id.TEXT != null && !terminals.contains(id.TEXT) && !NOT_IN_BNF.containsKey(id))
                .map(id -> id.name() + " " + id)
                .toList();
        assertTrue(missing.isEmpty(), () -> "tokens that doc/bnf.x does not state: " + missing);

        List<Id> stated = NOT_IN_BNF.keySet().stream().filter(id -> terminals.contains(id.TEXT)).toList();
        assertTrue(stated.isEmpty(), () -> "tokens on the list of tokens that doc/bnf.x leaves out, which"
                + " it states: " + stated);
    }

    @Test
    public void conventionsAreChecked() {
        // a block that leaves out alternatives must say so, and keep the order of doc/bnf.x
        BnfGrammar bnf     = BnfGrammar.parse("bnf", "R\n    A\n    B\n    C\n", 1);
        Rule       partial = BnfGrammar.parse("doc", "R\n    A\n    C\n", 1).rule("R").orElseThrow();
        Rule       marked  = BnfGrammar.parse("doc", "R\n    A\n    ...\n    C\n", 1).rule("R").orElseThrow();
        Rule       swapped = BnfGrammar.parse("doc", "R\n    C\n    ...\n    A\n", 1).rule("R").orElseThrow();
        Rule       quoted  = BnfGrammar.parse("doc", "R\n    'A' # c\n", 1).rule("R").orElseThrow();
        assertTrue(compare(partial, bnf.rule("R").orElseThrow()).isPresent());
        assertFalse(compare(marked, bnf.rule("R").orElseThrow()).isPresent());
        assertTrue(compare(swapped, bnf.rule("R").orElseThrow()).isPresent());
        assertFalse(compare(quoted, BnfGrammar.parse("bnf", "R\n    \"A\"\n", 1).rule("R").orElseThrow()).isPresent());
    }

    /**
     * Compare a rule of the Javadoc with the rule of {@code doc/bnf.x}.
     *
     * @return a description of the difference, if any
     */
    private static Optional<String> compare(Rule javadoc, Rule bnf) {
        List<String> expected = bnf.alternatives().stream().map(Alternative::normalized).toList();
        List<String> stated   = javadoc.alternatives().stream().filter(alt -> !alt.isMore())
                .map(Alternative::normalized).toList();
        boolean      partial  = javadoc.alternatives().stream().anyMatch(Alternative::isMore);

        boolean matches;
        if (partial) {
            Iterator<String> remaining = expected.iterator();
            matches = stated.stream().allMatch(alt -> {
                while (remaining.hasNext()) {
                    if (remaining.next().equals(alt)) {
                        return true;
                    }
                }
                return false;
            });
        } else {
            matches = stated.equals(expected);
        }

        return matches
                ? Optional.empty()
                : Optional.of("Parser.java:" + javadoc.line() + ": " + javadoc.name()
                        + (partial ? " (partly stated)" : "") + " differs from doc/bnf.x:" + bnf.line()
                        + "\n    Parser.java: " + stated + "\n    doc/bnf.x:   " + expected);
    }

    private static BnfGrammar bnf() throws IOException {
        return BnfGrammar.parse("doc/bnf.x", Files.readString(bnfFile()), 1);
    }

    /**
     * @return the grammar blocks of the Javadoc of {@code Parser.java}
     */
    private static List<Block> javadocBlocks() throws IOException {
        List<String> lines  = Files.readAllLines(parserFile());
        List<Block>  blocks = new ArrayList<>();
        for (int i = 0; i < lines.size(); ++i) {
            if (lines.get(i).strip().equals("* <pre>{@code")) {
                int           first = i + 2;
                StringBuilder text  = new StringBuilder();
                for (++i; i < lines.size() && !lines.get(i).strip().equals("* }</pre>"); ++i) {
                    Matcher line = JAVADOC_LINE.matcher(lines.get(i));
                    if (!line.matches()) {
                        throw new IllegalStateException("Parser.java:" + (i + 1) + ": not a Javadoc line in a"
                                + " grammar block: " + lines.get(i));
                    }
                    text.append(line.group(1)).append('\n');
                }
                blocks.add(new Block(text.toString(), first));
            }
        }
        return blocks;
    }

    /**
     * @return the root of the repository, which holds the javatools project
     */
    static Path repository() {
        // the tests run in the javatools project's directory
        Path root = Path.of("..").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(root.resolve(BNF)), () -> "Missing " + root.resolve(BNF)
                + " (expected in the repository checkout, relative to the javatools project directory)");
        return root;
    }

    static Path bnfFile() {
        return repository().resolve(BNF);
    }

    static Path parserFile() {
        return repository().resolve("javatools/src/main/java/org/xvm/compiler/Parser.java");
    }

    /**
     * The comment line that starts a Javadoc grammar block that is not part of the language's.
     */
    static final String OWN_GRAMMAR = "# not part of doc/bnf.x";

    private static final String BNF = "doc/bnf.x";

    /**
     * A line of a Javadoc comment, without its leading {@code *} and the space after it.
     */
    private static final Pattern JAVADOC_LINE = Pattern.compile("\\s*\\* ?(.*)");

    private static final Set<String> MARKERS = Set.of("NoWhitespace", "Whitespace");

    /**
     * The names that {@code doc/bnf.x} uses as the Ecstasy spec defines them, without stating them.
     */
    private static final Set<String> SPEC_NAMES = Set.of("Identifier", "IntLiteral", "FPDecimalLiteral",
            "FPBinaryLiteral", "CharLiteral", "CharacterString", "Digit", "Digits", "DigitsNoUnderscores",
            "Hexits", "InputCharacter", "InputCharacters", "LineTerminator");

    /**
     * The tokens that {@code doc/bnf.x} does not state, and why.
     */
    private static final Map<Id, String> NOT_IN_BNF = Map.of(
            Id.TEMPLATE, "not a token of the lexer's own: it marks a template literal, which StringLiteral states",
            Id.ENUM_VAL, "not a token of the lexer's: the category that the compiler gives an enum value");

    /**
     * A grammar block of the Javadoc: its text, without the Javadoc's leading {@code *}, and the
     * line of its first line.
     */
    private record Block(String text, int line) {}
}
