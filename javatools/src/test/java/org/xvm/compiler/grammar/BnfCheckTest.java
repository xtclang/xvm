package org.xvm.compiler.grammar;

import java.io.IOException;

import java.nio.file.Files;

import java.util.BitSet;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import org.xvm.compiler.Source;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a {@link BnfCheck} over {@code doc/bnf.x} agrees with the parser on small sources,
 * in both directions: it accepts the ones that the parser accepts, which exercise what the pieces
 * of the tokens do for the grammar, and it rejects the ones that the parser rejects, which exercise
 * the grammar's spacing markers, statement ends and template expressions. {@link GrammarCorpusTest}
 * checks only the first direction, over the repository's sources; the sources here also use the
 * rules that none of those use.
 */
public class BnfCheckTest {
    @BeforeAll
    static void readGrammar() throws IOException {
        check = new BnfCheck(BnfGrammar.parse("doc/bnf.x", Files.readString(GrammarDocsTest.bnfFile()), 1));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    void acceptsWhatTheParserAccepts(String what, String code) {
        BnfCheck.Outcome outcome = check(code);
        assertTrue(outcome.parserError().isEmpty(), () -> "the parser rejects it: " + outcome.parserError().get());
        assertTrue(outcome.failures().isEmpty(), () -> "doc/bnf.x rejects it: " + outcome.failures());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejected")
    void rejectsWhatTheParserRejects(String what, String code) {
        BnfCheck.Outcome outcome = check(code);
        assertTrue(outcome.parserError().isPresent(), "the parser accepts it");
        assertFalse(outcome.failures().isEmpty(), "doc/bnf.x accepts it");
    }

    static List<Object[]> accepted() {
        return List.of(
                new Object[] {"\">>\" closes two type argument lists",
                        "module M { void f() { List<List<Int>> x = []; } }"},
                new Object[] {"\">>=\" read as its pieces",
                        "module M { void f() { List<Int>? x= Null; x>>= 1; } }"},
                new Object[] {"a ternary \"?\" after whitespace",
                        "module M { Int f(Boolean b) { return b ? 1 : 2; } }"},
                new Object[] {"a function type that names the parameter before its types",
                        "module M { void f(function Boolean test(Int)) {} }"},
                new Object[] {"the line form of TODO",
                        "module M { void f() { TODO finish it\n } }"},
                new Object[] {"an expression in a template literal",
                        "module M { String f(Int x) = $\"x={x + 1}\"; }"},
                new Object[] {"a label",
                        "module M { void f() { loop: for (Int i : 0..3) { break loop; } } }"},
                // no file of the corpus uses these
                new Object[] {"an import with a modifier and version overrides",
                        "module M { package p import embedded x.y v:1.2 allow v:1.3, v:1.4 avoid v:2; }"},
                new Object[] {"array dimensions of a type",
                        "module M { void f(Int[?, ?] a, String[] b) {} }"});
    }

    static List<Object[]> rejected() {
        return List.of(
                new Object[] {"a ternary \"?\" without whitespace before it",
                        "module M { Int f(Boolean b) { return b?1 : 2; } }"},
                new Object[] {"a statement without its \";\"",
                        "module M { void f() { Int x = 1 } }"},
                new Object[] {"a bad expression in a template literal",
                        "module M { String f(Int x) = $\"x={x +}\"; }"},
                new Object[] {"an annotation's arguments after whitespace",
                        "module M { @Deprecated (\"old\") void f() {} }"});
    }

    private static BnfCheck.Outcome check(String code) {
        return check.check(() -> new Source(code), new BitSet());
    }

    private static BnfCheck check;
}
