package org.xvm.compiler.grammar;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;

import org.xvm.compiler.Token.Id;

import org.xvm.compiler.grammar.BnfGrammar.Alternative;
import org.xvm.compiler.grammar.BnfGrammar.Rule;

/**
 * The syntax of a {@link BnfGrammar}, compiled into productions over {@link Piece pieces} of
 * tokens for the {@link Earley} recognizer.
 *
 * <p>The grammar describes some rules at the level of characters, such as the literals that the
 * lexer turns into single tokens. Those are the token rules: each one is given as the set of token
 * identities that the lexer produces for it, and its alternatives are lexical, and not compiled,
 * along with every rule that only they reach. A mixed rule is a token rule that also has
 * alternatives made of several tokens, such as {@code "$" NoWhitespace File}: those alternatives
 * are compiled too. Every alternative of a rule that the syntax reaches must be made of tokens;
 * {@link #problems()} lists the ones that are not.
 */
public final class TokenGrammar {
    private TokenGrammar(List<String> names, List<Production> productions, List<Predicate<Piece>> terminals,
                         Set<String> reached, List<String> problems) {
        this.names       = names;
        this.productions = productions;
        this.terminals   = terminals;
        this.reached     = reached;
        this.problems    = problems;

        int count = names.size();
        List<List<Integer>> byLhs = new ArrayList<>();
        for (int i = 0; i < count; ++i) {
            byLhs.add(new ArrayList<>());
        }
        for (int i = 0; i < productions.size(); ++i) {
            byLhs.get(productions.get(i).lhs()).add(i);
        }
        productionsOf = byLhs.stream()
                .map(list -> list.stream().mapToInt(Integer::intValue).toArray())
                .toArray(int[][]::new);

        nullable = new boolean[count];
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Production production : productions) {
                if (!nullable[production.lhs()]
                        && Arrays.stream(production.symbols()).allMatch(sym -> sym >= 0 && nullable[sym])) {
                    nullable[production.lhs()] = true;
                    changed = true;
                }
            }
        }
    }

    /**
     * Compile the syntax of a grammar.
     *
     * @param bnf         the grammar
     * @param tokenRules  the token rules, by name, each with the token identities that the lexer
     *                    produces for it; a token rule need not be stated in the grammar
     * @param mixedRules  the names of the token rules whose alternatives that are made of tokens
     *                    are compiled
     * @param starts      the names of the rules that the syntax starts with
     *
     * @return the compiled syntax
     */
    public static TokenGrammar compile(BnfGrammar bnf, Map<String, Set<Id>> tokenRules, Set<String> mixedRules,
                                       Collection<String> starts) {
        // the readable alternatives of each rule, and which rules they refer to
        Map<String, List<Read>>        readable = new LinkedHashMap<>();
        Map<String, List<Alternative>> unread   = new LinkedHashMap<>();
        for (Rule rule : bnf.rules().values()) {
            boolean    lexical = tokenRules.containsKey(rule.name()) && !mixedRules.contains(rule.name());
            List<Read> alts    = new ArrayList<>();
            for (Alternative alt : rule.alternatives()) {
                Optional<List<Element>> elements = lexical ? Optional.empty() : read(alt, bnf, tokenRules);
                elements.ifPresentOrElse(e -> alts.add(new Read(alt, e)),
                        () -> unread.computeIfAbsent(rule.name(), _ -> new ArrayList<>()).add(alt));
            }
            readable.put(rule.name(), alts);
        }

        // the rules that the syntax reaches
        Set<String>   reached = new LinkedHashSet<>();
        Deque<String> pending = new ArrayDeque<>(starts);
        while (!pending.isEmpty()) {
            String name = pending.removeFirst();
            if (reached.add(name)) {
                for (Read alt : readable.getOrDefault(name, List.of())) {
                    alt.elements().stream().map(Element::rule).filter(r -> r != null && !reached.contains(r))
                            .forEach(pending::addLast);
                }
            }
        }

        List<String> problems = new ArrayList<>();
        for (String name : reached) {
            if (!tokenRules.containsKey(name)) {
                if (bnf.rule(name).isEmpty()) {
                    problems.add("rule " + name + " is not stated");
                } else {
                    for (Alternative alt : unread.getOrDefault(name, List.of())) {
                        problems.add("line " + alt.line() + ": an alternative of " + name
                                + " is not made of tokens: " + alt.normalized());
                    }
                }
            }
        }

        List<String>         names   = List.copyOf(reached);
        Map<String, Integer> indexes = new HashMap<>();
        for (int i = 0; i < names.size(); ++i) {
            indexes.put(names.get(i), i);
        }

        List<Predicate<Piece>> terminals = new ArrayList<>();
        Map<Predicate<Piece>, Integer> terminalIndexes = new HashMap<>();
        List<Production> productions = new ArrayList<>();
        for (String name : names) {
            int lhs = indexes.get(name);
            Set<Id> ids = tokenRules.get(name);
            if (ids != null) {
                Predicate<Piece> matcher = new ClassMatcher(name, Set.copyOf(ids));
                productions.add(new Production(lhs, new int[] {terminal(matcher, terminals, terminalIndexes)},
                        new byte[] {ANY}, productions.size(), 0));
            }
            for (Read alt : readable.getOrDefault(name, List.of())) {
                expand(lhs, alt.alternative().line(), alt.elements(), 0, new ArrayList<>(), new ArrayList<>(),
                        indexes, terminals, terminalIndexes, productions);
            }
        }

        return new TokenGrammar(names, productions, terminals, reached, problems);
    }

    /**
     * Read an alternative as tokens.
     *
     * @return the elements of the alternative, or empty if it is not made of tokens
     */
    private static Optional<List<Element>> read(Alternative alt, BnfGrammar bnf, Map<String, Set<Id>> tokenRules) {
        List<Element> elements = new ArrayList<>();
        byte          spacing  = ANY;
        for (String symbol : alt.symbols()) {
            switch (symbol) {
            case "NoWhitespace" -> {
                spacing = NONE;
                continue;
            }
            case "Whitespace" -> {
                spacing = SOME;
                continue;
            }
            default -> {}
            }

            Matcher terminal  = BnfGrammar.TERMINAL.matcher(symbol);
            Matcher reference = BnfGrammar.REFERENCE.matcher(symbol);
            if (terminal.matches()) {
                Optional<List<Predicate<Piece>>> pieces = pieces(terminal.group(2));
                if (pieces.isEmpty()) {
                    return Optional.empty();
                }
                elements.add(new Element(null, pieces.get(), terminal.group(3) != null, spacing));
            } else if (reference.matches()
                    && (bnf.rule(reference.group(1)).isPresent() || tokenRules.containsKey(reference.group(1)))) {
                elements.add(new Element(reference.group(1), null, reference.group(2) != null, spacing));
            } else {
                return Optional.empty();
            }
            spacing = ANY;
        }
        if (spacing != ANY) {
            throw new IllegalArgumentException("line " + alt.line() + ": a spacing marker ends the alternative");
        }
        return Optional.of(elements);
    }

    /**
     * The pieces that a terminal stands for.
     *
     * @param text  the text of a quoted terminal
     *
     * @return the matchers of the terminal's pieces, or empty if the terminal is not a token
     */
    static Optional<List<Predicate<Piece>>> pieces(String text) {
        Optional<Id> token = Arrays.stream(Id.values()).filter(id -> text.equals(id.TEXT)).findFirst();
        if (token.isPresent() && PEELABLE.containsKey(token.get())) {
            return Optional.of(PEELABLE.get(token.get()).stream().<Predicate<Piece>>map(IdMatcher::new).toList());
        }

        if (Character.isLetter(text.charAt(0)) || text.charAt(0) == '_') {
            Id reserved = Id.valueByText(text);
            if (reserved != null) {
                return Optional.of(List.of(new IdMatcher(reserved)));
            }
            if (text.matches("[A-Za-z_][A-Za-z0-9_]*") || Id.valueByContextSensitiveText(text) != null) {
                // a context-sensitive keyword, or a name that the grammar spells out; the lexer
                // reports both as names
                return Optional.of(List.of(new WordMatcher(text)));
            }
            return Optional.empty();
        }

        return token.map(id -> List.of(new IdMatcher(id)));
    }

    private static void expand(int lhs, int line, List<Element> alt, int of, List<Integer> symbols,
                               List<Byte> spacings, Map<String, Integer> indexes, List<Predicate<Piece>> terminals,
                               Map<Predicate<Piece>, Integer> terminalIndexes, List<Production> productions) {
        if (of == alt.size()) {
            int[]  rhs     = symbols.stream().mapToInt(Integer::intValue).toArray();
            byte[] spacing = new byte[spacings.size()];
            for (int i = 0; i < spacing.length; ++i) {
                spacing[i] = spacings.get(i);
            }
            productions.add(new Production(lhs, rhs, spacing, productions.size(), line));
            return;
        }

        Element element = alt.get(of);
        if (element.optional()) {
            expand(lhs, line, alt, of + 1, symbols, spacings, indexes, terminals, terminalIndexes, productions);
        }

        int size = symbols.size();
        if (element.rule() != null) {
            symbols.add(indexes.get(element.rule()));
            spacings.add(element.spacing());
        } else {
            for (int i = 0; i < element.pieces().size(); ++i) {
                symbols.add(terminal(element.pieces().get(i), terminals, terminalIndexes));
                spacings.add(i == 0 ? element.spacing() : NONE);
            }
        }
        expand(lhs, line, alt, of + 1, symbols, spacings, indexes, terminals, terminalIndexes, productions);
        symbols.subList(size, symbols.size()).clear();
        spacings.subList(size, spacings.size()).clear();
    }

    private static int terminal(Predicate<Piece> matcher, List<Predicate<Piece>> terminals,
                                Map<Predicate<Piece>, Integer> terminalIndexes) {
        return terminalIndexes.computeIfAbsent(matcher, m -> {
            terminals.add(m);
            return terminals.size() - 1;
        }) * -1 - 1;
    }

    /**
     * @return the names of the nonterminals, by index
     */
    public List<String> names() {
        return names;
    }

    /**
     * @return the productions, by index
     */
    public List<Production> productions() {
        return productions;
    }

    /**
     * @param nonterminal  the index of a nonterminal
     *
     * @return the indexes of its productions
     */
    int[] productionsOf(int nonterminal) {
        return productionsOf[nonterminal];
    }

    /**
     * @param nonterminal  the index of a nonterminal
     *
     * @return true iff it derives the empty sequence
     */
    boolean nullable(int nonterminal) {
        return nullable[nonterminal];
    }

    /**
     * @param symbol  a terminal symbol, which is negative
     *
     * @return its matcher
     */
    Predicate<Piece> terminal(int symbol) {
        return terminals.get(-1 - symbol);
    }

    /**
     * @param name  the name of a rule
     *
     * @return the index of its nonterminal
     */
    public int nonterminal(String name) {
        int index = names.indexOf(name);
        if (index < 0) {
            throw new IllegalArgumentException("not a rule of the syntax: " + name);
        }
        return index;
    }

    /**
     * @return the names of the rules that the syntax reaches from its start rules
     */
    public Set<String> reached() {
        return reached;
    }

    /**
     * @return the alternatives of reached rules that are not made of tokens, and reached rules
     *         that are not stated
     */
    public List<String> problems() {
        return problems;
    }

    /**
     * No requirement on the whitespace before a symbol.
     */
    static final byte ANY = 0;

    /**
     * No whitespace before a symbol.
     */
    static final byte NONE = 1;

    /**
     * Whitespace before a symbol.
     */
    static final byte SOME = 2;

    /**
     * The tokens that the parser can peel a {@code ">"} or a {@code "<"} off, with their pieces.
     */
    static final Map<Id, List<Id>> PEELABLE = Map.of(
            Id.SHR,       List.of(Id.COMP_GT, Id.COMP_GT),
            Id.USHR,      List.of(Id.COMP_GT, Id.COMP_GT, Id.COMP_GT),
            Id.COMP_GTEQ, List.of(Id.COMP_GT, Id.ASN),
            Id.SHR_ASN,   List.of(Id.COMP_GT, Id.COMP_GT, Id.ASN),
            Id.USHR_ASN,  List.of(Id.COMP_GT, Id.COMP_GT, Id.COMP_GT, Id.ASN),
            Id.SHL,       List.of(Id.COMP_LT, Id.COMP_LT),
            Id.SHL_ASN,   List.of(Id.COMP_LT, Id.COMP_LTEQ));

    private final List<String>           names;
    private final List<Production>       productions;
    private final List<Predicate<Piece>> terminals;
    private final Set<String>            reached;
    private final List<String>           problems;
    private final int[][]                productionsOf;
    private final boolean[]              nullable;

    /**
     * A production: a nonterminal and the symbols it derives. A symbol is a nonterminal's index, or
     * a terminal's index {@code i} as {@code -1 - i}.
     *
     * @param lhs      the nonterminal
     * @param symbols  the symbols
     * @param spacing  for each symbol, the whitespace required before it: {@link #ANY},
     *                 {@link #NONE} or {@link #SOME}
     * @param index    the production's index
     * @param line     the line of the alternative that the production comes from, or 0 for the
     *                 production of a token rule's tokens
     */
    public record Production(int lhs, int[] symbols, byte[] spacing, int index, int line) {}

    /**
     * An alternative that is made of tokens, and its elements.
     */
    private record Read(Alternative alternative, List<Element> elements) {}

    /**
     * A symbol of an alternative: a rule or a terminal of one or more pieces.
     */
    private record Element(String rule, List<Predicate<Piece>> pieces, boolean optional, byte spacing) {}

    /**
     * A piece of a token with a given identity.
     */
    record IdMatcher(Id id) implements Predicate<Piece> {
        @Override
        public boolean test(Piece piece) {
            return piece.id() == id;
        }

        @Override
        public String toString() {
            return id.toString();
        }
    }

    /**
     * A name with a given spelling, as the lexer reports context-sensitive keywords.
     */
    record WordMatcher(String word) implements Predicate<Piece> {
        @Override
        public boolean test(Piece piece) {
            return word.equals(piece.word());
        }

        @Override
        public String toString() {
            return '"' + word + '"';
        }
    }

    /**
     * A token of a token rule.
     */
    record ClassMatcher(String name, Set<Id> ids) implements Predicate<Piece> {
        @Override
        public boolean test(Piece piece) {
            return ids.contains(piece.id());
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
