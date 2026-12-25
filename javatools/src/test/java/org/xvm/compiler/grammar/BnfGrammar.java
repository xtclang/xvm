package org.xvm.compiler.grammar;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rules of a grammar in the format of {@code doc/bnf.x}, which the grammar blocks of the
 * parser's Javadoc share.
 *
 * <p>The format: a rule's name starts at column 0, and each of its alternatives is an indented line
 * of symbols that are separated by whitespace. A symbol is a rule's name, a quoted terminal such as
 * {@code "if"} or {@code '"'}, or one of the markers {@code NoWhitespace} and {@code Whitespace},
 * which state the spacing before the symbol that follows them. A suffix {@code -opt} makes a symbol
 * optional; when that symbol is absent, a marker in front of it states nothing. A {@code #} or a
 * {@code //} outside of quotes starts a comment, which runs to the end of the line; lines that hold
 * only a comment are ignored. Lexical rules describe characters, so their alternatives may hold
 * other text, such as {@code "0".."9"}; those alternatives are kept as written.
 *
 * <p>A grammar block in the Javadoc may state only some alternatives of a rule; it says so with an
 * alternative that is just {@link #MORE}.
 *
 * @param origin  where the text comes from, for messages
 * @param rules   the rules, by name, in the order of the text
 */
public record BnfGrammar(String origin, Map<String, Rule> rules) {
    /**
     * Read the rules of a text in the {@code doc/bnf.x} format.
     *
     * @param origin     where the text comes from, for messages
     * @param text       the text
     * @param firstLine  the line number of the text's first line
     *
     * @return the grammar
     *
     * @throws IllegalArgumentException if the text is not in the format, or states a rule twice
     */
    public static BnfGrammar parse(String origin, String text, int firstLine) {
        Map<String, Rule> rules = new LinkedHashMap<>();
        String            name  = null;
        int               start = 0;
        List<Alternative> alts  = new ArrayList<>();
        String[]          lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; ++i) {
            int          lineNumber = firstLine + i;
            String       line       = lines[i];
            List<String> symbols    = symbols(line, origin, lineNumber);
            if (symbols.isEmpty()) {
                continue;
            }

            if (Character.isWhitespace(line.charAt(0))) {
                if (name == null) {
                    throw new IllegalArgumentException(origin + ":" + lineNumber
                            + ": an alternative before any rule: " + line.strip());
                }
                alts.add(new Alternative(List.copyOf(symbols), lineNumber));
            } else {
                if (symbols.size() != 1 || !NAME.matcher(symbols.getFirst()).matches()) {
                    throw new IllegalArgumentException(origin + ":" + lineNumber
                            + ": a rule's name must be a single name at column 0: " + line.strip());
                }
                add(rules, origin, name, start, alts);
                name  = symbols.getFirst();
                start = lineNumber;
                alts  = new ArrayList<>();
            }
        }
        add(rules, origin, name, start, alts);
        return new BnfGrammar(origin, rules);
    }

    private static void add(Map<String, Rule> rules, String origin, String name, int line,
                            List<Alternative> alts) {
        if (name != null) {
            Rule prior = rules.putIfAbsent(name, new Rule(name, List.copyOf(alts), line));
            if (prior != null) {
                throw new IllegalArgumentException(origin + ":" + line + ": rule " + name
                        + " is already stated at line " + prior.line());
            }
        }
    }

    /**
     * Split a line into its symbols, without its comment.
     */
    private static List<String> symbols(String line, String origin, int lineNumber) {
        List<String>  symbols = new ArrayList<>();
        StringBuilder symbol  = new StringBuilder();
        char          quote   = 0;
        for (int of = 0; of < line.length(); ++of) {
            char ch = line.charAt(of);
            if (quote != 0) {
                symbol.append(ch);
                if (ch == quote) {
                    quote = 0;
                }
            } else if (Character.isWhitespace(ch)) {
                if (!symbol.isEmpty()) {
                    symbols.add(symbol.toString());
                    symbol.setLength(0);
                }
            } else if (symbol.isEmpty() && (ch == '#' || line.startsWith("//", of))) {
                break;
            } else {
                symbol.append(ch);
                if (ch == '"' || ch == '\'') {
                    quote = ch;
                }
            }
        }
        if (quote != 0) {
            throw new IllegalArgumentException(origin + ":" + lineNumber + ": unterminated quote: "
                    + line.strip());
        }
        if (!symbol.isEmpty()) {
            symbols.add(symbol.toString());
        }
        return symbols;
    }

    /**
     * @param name  the name of a rule
     *
     * @return the rule, if the grammar states it
     */
    public Optional<Rule> rule(String name) {
        return Optional.ofNullable(rules.get(name));
    }

    /**
     * The alternative that stands for alternatives that a Javadoc grammar block leaves out.
     */
    public static final String MORE = "...";

    /**
     * A rule's name, which is also the form of a symbol that refers to a rule.
     */
    static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9]*");

    /**
     * A quoted terminal, possibly optional.
     */
    static final Pattern TERMINAL = Pattern.compile("([\"'])((?:(?!\\1).)+)\\1(-opt)?");

    /**
     * A reference to a rule, possibly optional.
     */
    static final Pattern REFERENCE = Pattern.compile("([A-Za-z][A-Za-z0-9]*)(-opt)?");

    /**
     * A rule of the grammar.
     *
     * @param name          the rule's name
     * @param alternatives  its alternatives, in order
     * @param line          the line that states its name
     */
    public record Rule(String name, List<Alternative> alternatives, int line) {}

    /**
     * An alternative of a rule.
     *
     * @param symbols  its symbols as written, without comments
     * @param line     its line
     */
    public record Alternative(List<String> symbols, int line) {
        /**
         * @return the symbols with every terminal in double quotes, separated by single spaces
         */
        public String normalized() {
            return String.join(" ", symbols.stream().map(Alternative::normalize).toList());
        }

        /**
         * @return true iff this is the alternative that stands for alternatives left out
         */
        public boolean isMore() {
            return symbols.equals(List.of(MORE));
        }

        private static String normalize(String symbol) {
            Matcher terminal = TERMINAL.matcher(symbol);
            if (terminal.matches() && terminal.group(1).equals("'") && !terminal.group(2).contains("\"")) {
                return '"' + terminal.group(2) + '"' + (terminal.group(3) == null ? "" : "-opt");
            }
            return symbol;
        }
    }
}
