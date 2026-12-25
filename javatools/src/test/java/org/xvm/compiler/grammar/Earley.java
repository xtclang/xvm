package org.xvm.compiler.grammar;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.xvm.compiler.grammar.TokenGrammar.Production;

/**
 * An Earley recognizer over the pieces of a token stream: it decides whether a {@link TokenGrammar}
 * derives the pieces from a start rule. Earley's algorithm accepts any context-free grammar,
 * including left-recursive and ambiguous ones, which the grammar is.
 *
 * <p>Nullable nonterminals follow Aycock and Horspool: predicting one also moves past it. An item
 * is a production, a position in it, and the position in the input where it started, packed into a
 * {@code long}.
 */
public final class Earley {
    /**
     * @param grammar  the syntax to recognize
     */
    public Earley(TokenGrammar grammar) {
        this.grammar = grammar;
    }

    /**
     * Recognize the pieces as a start rule.
     *
     * @param start   the index of the start rule's nonterminal
     * @param pieces  the input
     *
     * @return the outcome
     */
    public Result recognize(int start, List<Piece> pieces) {
        int       count     = pieces.size();
        int       symbols   = grammar.names().size();
        long[][]  waiting   = new long[count + 1][];
        int[][]   keys      = new int[count + 1][];
        int[][]   offsets   = new int[count + 1][];
        BitSet    completed = new BitSet(grammar.productions().size());
        boolean[] predicted = new boolean[symbols];
        ItemSet   current   = new ItemSet();
        ItemSet   next      = new ItemSet();

        for (int production : grammar.productionsOf(start)) {
            current.add(item(production, 0, 0));
        }

        for (int i = 0; i <= count; ++i) {
            Arrays.fill(predicted, false);
            Piece piece = i < count ? pieces.get(i) : null;
            for (int of = 0; of < current.size(); ++of) {
                long       item       = current.get(of);
                Production production = grammar.productions().get(production(item));
                int        dot        = dot(item);
                int        origin     = origin(item);
                if (dot < production.symbols().length) {
                    if (!spaced(production.spacing()[dot], piece)) {
                        continue;
                    }
                    int symbol = production.symbols()[dot];
                    if (symbol >= 0) {
                        if (!predicted[symbol]) {
                            predicted[symbol] = true;
                            for (int predict : grammar.productionsOf(symbol)) {
                                current.add(item(predict, 0, i));
                            }
                        }
                        if (grammar.nullable(symbol)) {
                            current.add(item(production.index(), dot + 1, origin));
                        }
                    } else if (piece != null && grammar.terminal(symbol).test(piece)) {
                        next.add(item(production.index(), dot + 1, origin));
                    }
                } else {
                    completed.set(production.index());
                    if (origin < i) {
                        // an item that started here has derived nothing, and predicting its
                        // nullable nonterminal already moved past it
                        int lhs   = production.lhs();
                        int found = Arrays.binarySearch(keys[origin], lhs);
                        if (found >= 0) {
                            long[] list = waiting[origin];
                            for (int k = offsets[origin][found], end = offsets[origin][found + 1]; k < end; ++k) {
                                long parent = list[k];
                                current.add(item(production(parent), dot(parent) + 1, origin(parent)));
                            }
                        }
                    }
                }
            }

            index(i, current, piece, waiting, keys, offsets);

            if (i < count && next.size() == 0) {
                return new Result(false, i, expected(current, piece), completed);
            }
            if (i == count) {
                for (int of = 0; of < current.size(); ++of) {
                    long       item       = current.get(of);
                    Production production = grammar.productions().get(production(item));
                    if (production.lhs() == start && origin(item) == 0
                            && dot(item) == production.symbols().length) {
                        return new Result(true, count, Set.of(), completed);
                    }
                }
                return new Result(false, count, expected(current, null), completed);
            }

            ItemSet done = current;
            current = next;
            next    = done;
            next.clear();
        }
        throw new IllegalStateException();
    }

    /**
     * Index the items of a finished set that wait for a nonterminal, by that nonterminal.
     */
    private void index(int i, ItemSet set, Piece piece, long[][] waiting, int[][] keys, int[][] offsets) {
        int    size  = set.size();
        long[] items = new long[size];
        int    count = 0;
        for (int of = 0; of < size; ++of) {
            long       item       = set.get(of);
            Production production = grammar.productions().get(production(item));
            int        dot        = dot(item);
            if (dot < production.symbols().length && production.symbols()[dot] >= 0
                    && spaced(production.spacing()[dot], piece)) {
                items[count++] = ((long) production.symbols()[dot] << 48) | (item & ((1L << 48) - 1)) ;
            }
        }
        items = Arrays.copyOf(items, count);
        Arrays.sort(items);

        int[] key    = new int[count];
        int[] offset = new int[count + 1];
        int   unique = 0;
        for (int k = 0; k < count; ++k) {
            int symbol = (int) (items[k] >>> 48);
            if (unique == 0 || key[unique - 1] != symbol) {
                key[unique]    = symbol;
                offset[unique] = k;
                ++unique;
            }
            items[k] &= (1L << 48) - 1;
        }
        offset[unique] = count;
        waiting[i]     = items;
        keys[i]        = Arrays.copyOf(key, unique);
        offsets[i]     = Arrays.copyOf(offset, unique + 1);
    }

    private Set<String> expected(ItemSet set, Piece piece) {
        Set<String> expected = new TreeSet<>();
        for (int of = 0; of < set.size(); ++of) {
            long       item       = set.get(of);
            Production production = grammar.productions().get(production(item));
            int        dot        = dot(item);
            if (dot < production.symbols().length && production.symbols()[dot] < 0
                    && spaced(production.spacing()[dot], piece)) {
                expected.add(grammar.terminal(production.symbols()[dot]).toString());
            }
        }
        return expected;
    }

    /**
     * @return true iff the piece meets the spacing that a symbol requires before it
     */
    private static boolean spaced(byte spacing, Piece piece) {
        return piece == null || switch (spacing) {
            case TokenGrammar.NONE -> !piece.spaced();
            case TokenGrammar.SOME -> piece.spaced();
            default                -> true;
        };
    }

    // an item: 16 bits of production, 8 bits of dot, 24 bits of origin; the index of waiting items
    // uses the 16 bits above them for the nonterminal

    private static long item(int production, int dot, int origin) {
        assert production < (1 << 16) && dot < (1 << 8) && origin < (1 << 24);
        return ((long) production << 32) | ((long) dot << 24) | origin;
    }

    private static int production(long item) {
        return (int) (item >>> 32) & 0xFFFF;
    }

    private static int dot(long item) {
        return (int) (item >>> 24) & 0xFF;
    }

    private static int origin(long item) {
        return (int) item & 0xFFFFFF;
    }

    private final TokenGrammar grammar;

    /**
     * The outcome of recognizing an input.
     *
     * @param accepted   true iff the grammar derives the input
     * @param at         the index of the first piece that no item could read, or the input's size
     * @param expected   what the items at that point could have read
     * @param completed  the productions that matched a part of the input
     */
    public record Result(boolean accepted, int at, Set<String> expected, BitSet completed) {}

    /**
     * An Earley set: its items in the order they were added, without repeats.
     */
    private static final class ItemSet {
        int size() {
            return size;
        }

        long get(int of) {
            return items[of];
        }

        void add(long item) {
            if (size * 2 >= table.length) {
                grow();
            }
            int mask = table.length - 1;
            int slot = hash(item) & mask;
            while (table[slot] != EMPTY) {
                if (table[slot] == item) {
                    return;
                }
                slot = (slot + 1) & mask;
            }
            table[slot] = item;
            if (size == items.length) {
                items = Arrays.copyOf(items, size * 2);
                slots = Arrays.copyOf(slots, size * 2);
            }
            slots[size]   = slot;
            items[size++] = item;
        }

        void clear() {
            for (int of = 0; of < size; ++of) {
                table[slots[of]] = EMPTY;
            }
            size = 0;
        }

        private void grow() {
            table = new long[table.length * 2];
            Arrays.fill(table, EMPTY);
            int mask = table.length - 1;
            for (int of = 0; of < size; ++of) {
                long item = items[of];
                int  slot = hash(item) & mask;
                while (table[slot] != EMPTY) {
                    slot = (slot + 1) & mask;
                }
                table[slot] = item;
                slots[of]   = slot;
            }
        }

        private static int hash(long item) {
            long h = item * 0x9E3779B97F4A7C15L;
            return (int) (h ^ (h >>> 32));
        }

        private static final long EMPTY = -1L;

        private long[] items = new long[256];
        private int[]  slots = new int[256];
        private long[] table = newTable();
        private int    size;

        private static long[] newTable() {
            long[] table = new long[1024];
            Arrays.fill(table, EMPTY);
            return table;
        }
    }
}
