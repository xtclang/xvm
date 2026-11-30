package org.xvm.lsp.heap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Analyzes a heap dump of the language server, in a JVM of its own, as {@code xtc/heapReport} asks for with a dump:
 * parsing a dump of hundreds of megabytes takes about as much again, which the server's own heap must not.
 *
 * <p>The report has the shape of the server's walk of its caches ({@link HeapWalk}): the dump holds the server's roots,
 * an instance of {@link HeapDumpRoots}, and each object counts once, for the first root that reaches it, in the roots'
 * order. Sizes here are measured, not estimated, each root has its retained size by the dump's dominator tree, and the
 * analysis follows the JDK's objects too. Then come what only a dump shows: the byte arrays by their referrer, the
 * retained size of each module and each constant pool, the duplicated byte arrays and strings, and what no root
 * reaches, by the GC root that keeps it, such as a compiling thread's stack.
 *
 * <p>Usage: {@code HprofAnalyzer <dump.hprof> <report.txt>}. It exits with 0 when it wrote the report, 2 for a wrong
 * command line, and 1 when the dump could not be read or analyzed, with why on its standard error.
 */
public final class HprofAnalyzer {
    /** The option with which the analysis ends when its input does, as the server starts it. */
    public static final String UNTIL_INPUT_ENDS = "--until-input-ends";

    /** The exit code of an analysis that ended as its input did. */
    static final int ORPHANED = 3;

    /** The class of the server's roots in a dump: its single reachable instance names them. */
    static final String ROOTS = "org.xvm.lsp.heap.HeapDumpRoots";

    /**
     * The classes whose instances describe the roots rather than hold them, which the dominator tree leaves out: the
     * dumping thread's frame holds them, and through them every root's objects.
     */
    static final Set<String> DESCRIPTIONS = Set.of(ROOTS, "org.xvm.lsp.heap.HeapRoot");

    /** The owner of an object that no root reaches. */
    private static final int NONE = -1;

    /** The owner of the roots' own description in the dump, which counts for nothing. */
    private static final int MANIFEST = -2;

    /** The owner of a service that owns the caches, which the walk enters only where a root names it. */
    private static final int BOUNDARY = -3;

    private static final int TOP = 15;

    private final HprofHeap heap;
    private final int[]     owner;
    private final boolean[] skipEdge;
    private final boolean[] skipClass;
    private final boolean[] component;
    private final boolean[] astNode;
    private final boolean[] pool;
    private final boolean[] source;

    HprofAnalyzer(HprofHeap heap) {
        this.heap = heap;
        owner     = new int[heap.n];
        Arrays.fill(owner, NONE);
        skipEdge = new boolean[heap.codeLabels.size()];
        for (int code = 0; code < skipEdge.length; ++code) {
            String label = heap.codeLabels.get(code);
            skipEdge[code] = label.startsWith("java.lang.ref.Reference.") || label.startsWith("<class loader");
        }
        skipClass = or(heap.subclassesOf("java.lang.ClassLoader"), heap.subclassesOf("java.lang.Thread"),
                heap.subclassesOf("java.lang.Enum"));
        component = heap.subclassesOf("org.xvm.asm.Component");
        astNode   = heap.subclassesOf("org.xvm.compiler.ast.AstNode");
        pool      = heap.subclassesOf("org.xvm.asm.ConstantPool");
        source    = heap.subclassesOf("org.xvm.compiler.Source");
    }

    /**
     * Writes the report of the dump to the report's file: {@code [--until-input-ends] <dump.hprof> <report.txt>}. With
     * {@value #UNTIL_INPUT_ENDS}, as the server starts it, it also ends, with exit code 3, when its standard input ends,
     * as when the server that started it is gone.
     *
     * @param args  the option, the dump, and the report's file
     */
    public static void main(String[] args) {
        var files = new ArrayList<>(List.of(args));
        boolean watch = files.remove(UNTIL_INPUT_ENDS);
        if (files.size() != 2) {
            System.err.println("usage: HprofAnalyzer [" + UNTIL_INPUT_ENDS + "] <dump.hprof> <report.txt>");
            System.exit(2);
        }
        if (watch) {
            Thread.ofPlatform().daemon().name("input").start(HprofAnalyzer::untilInputEnds);
        }
        long start = System.nanoTime();
        try (var heap = read(Path.of(files.get(0)))) {
            System.err.printf("read %,d objects, %,d reachable, in %.1f s%n", heap.n, heap.reach - 1,
                    (System.nanoTime() - start) / 1e9);
            Files.writeString(Path.of(files.get(1)), new HprofAnalyzer(heap).report());
            System.err.printf("analyzed in %.1f s%n", (System.nanoTime() - start) / 1e9);
        } catch (IOException | RuntimeException e) {
            System.err.println("cannot analyze " + files.get(0) + ": " + e);
            e.printStackTrace();
            System.exit(1);
        }
    }

    /** Reads the standard input to its end, which no one writes, then ends the JVM: its parent is gone. */
    private static void untilInputEnds() {
        try {
            while (System.in.read() >= 0) {
                // nothing is sent; the end is what counts
            }
        } catch (IOException e) {
            // an input that fails is gone as well
        }
        System.err.println("the input ended, as the server that started the analysis is gone: ending it");
        System.exit(ORPHANED);
    }

    /**
     * The dump at {@code path}, with the roots' descriptions left out of its dominator tree ({@link #DESCRIPTIONS}).
     *
     * @param path  the dump
     *
     * @return the heap, which maps the file until it is closed
     *
     * @throws IOException  if the file cannot be read
     */
    static HprofHeap read(Path path) throws IOException {
        return HprofHeap.read(path, DESCRIPTIONS);
    }

    /**
     * The report: the roots' table and lists, as the cache walk's, then the sections that only a dump has.
     */
    String report() {
        var out = new StringBuilder(roots().text());
        overview(out);
        unreached(out);
        byteArrays(out);
        modules(out);
        duplicates(out);
        gcRoots(out);
        return out.toString();
    }

    // ----- the roots ----------------------------------------------------------------------------

    /**
     * Each root's objects, as the cache walk counts them, from the dump's roots: none when the dump has none.
     */
    HeapReport roots() {
        var notes = new ArrayList<>(List.of(
                "Each object counts once, for the first root below that reaches it; a later root lists its references into it.",
                "Sizes are measured in the dump: 12-byte headers, the fields, 8-byte alignment (64-bit HotSpot, compressed references).",
                "Retained is what a root's objects alone keep alive, by the dump's dominator tree: what another root or",
                "  a GC root outside the caches, such as a thread or a class's statics, also reaches is retained by neither.",
                "The analysis follows the JDK's objects too, which the cache walk counts by their own fields only.",
                "Class objects, enum constants, class loaders, threads and weak and soft referents count for no root."));
        int manifest = manifest();
        if (manifest < 0) {
            notes.add("The dump holds no roots (" + ROOTS + "): only its heap-wide sections follow.");
            return new HeapReport("Heap report: an analysis of a heap dump", notes, List.of(), List.of());
        }
        String[] folders  = strings(heap.refField(manifest, "folders"));
        String[] modules  = strings(heap.refField(manifest, "modules"));
        String[] caches   = strings(heap.refField(manifest, "caches"));
        int      entries  = heap.refField(manifest, "entries");
        int      services = heap.refField(manifest, "boundaries");
        owner[manifest] = MANIFEST;
        for (int array : new int[] {heap.refField(manifest, "folders"), heap.refField(manifest, "modules"),
                heap.refField(manifest, "caches"), entries, services}) {
            if (array >= 0) {
                owner[array] = MANIFEST;
            }
        }
        for (int service : heap.elements(services)) {
            if (service >= 0) {
                owner[service] = BOUNDARY;
            }
        }
        int[] lists = heap.elements(entries);
        var classes = new HashMap<String, long[]>();
        var tallies = new ArrayList<RootTally>();
        for (int r = 0; r < lists.length; ++r) {
            int[] objects = lists[r] < 0 ? new int[0] : heap.elements(lists[r]);
            if (lists[r] >= 0) {
                owner[lists[r]] = MANIFEST;
            }
            tallies.add(walk(r, folders[r], modules[r], caches[r], objects, classes));
        }
        var top = classes.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> -e.getValue()[1]))
                .limit(TOP)
                .map(e -> new ClassTally(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .toList();
        return new HeapReport("Heap report: an analysis of the language server's heap dump", notes, tallies, top);
    }

    /**
     * The instance of the roots in the dump: the reachable one, which the dumping thread holds.
     */
    private int manifest() {
        for (int m : heap.instancesOf(ROOTS)) {
            if (heap.dfn[m] >= 0) {
                return m;
            }
        }
        return -1;
    }

    private String[] strings(int array) {
        return Arrays.stream(array < 0 ? new int[0] : heap.elements(array))
                .mapToObj(s -> s < 0 ? "" : String.valueOf(heap.stringValue(s)))
                .toArray(String[]::new);
    }

    /**
     * Walks root {@code r} from its {@code entries}: a class stands for its static fields, and a service that owns the
     * caches is entered only where a root names it.
     */
    private RootTally walk(int r, String folder, String module, String cache, int[] entries, Map<String, long[]> classes) {
        var counts  = new Counts();
        var pending = new HprofHeap.IntBuf(64);
        for (int e : entries) {
            if (e < 0) {
                continue;
            }
            if (heap.okind[e] == HprofHeap.CLASS) {
                for (int edge = heap.edgeStart[e]; edge < heap.edgeStart[e + 1]; ++edge) {
                    if (!skipEdge[heap.edgeCode[edge]]) {
                        reach(heap.edgeTo[edge], r, pending, counts);
                    }
                }
            } else {
                if (owner[e] == BOUNDARY) {
                    owner[e] = NONE;
                }
                reach(e, r, pending, counts);
            }
        }
        while (pending.size > 0) {
            int v = pending.a[--pending.size];
            count(v, counts, classes);
            for (int edge = heap.edgeStart[v]; edge < heap.edgeStart[v + 1]; ++edge) {
                if (!skipEdge[heap.edgeCode[edge]]) {
                    reach(heap.edgeTo[edge], r, pending, counts);
                }
            }
        }
        return new RootTally(folder, module, cache, counts.objects, counts.bytes, retained(r, entries), counts.pools,
                counts.constants, counts.structures, counts.astNodes, counts.astTrees, counts.sources,
                counts.byteArrays, counts.byteArrayBytes, counts.shares);
    }

    private void reach(int w, int r, HprofHeap.IntBuf pending, Counts counts) {
        if (heap.okind[w] == HprofHeap.CLASS || heap.okind[w] == HprofHeap.INST && skipClass[heap.ocls[w]]) {
            return;
        }
        int was = owner[w];
        if (was == NONE) {
            owner[w] = r;
            pending.add(w);
        } else if (was >= 0 && was != r) {
            counts.shares.merge(was, 1L, Long::sum);
        }
    }

    private void count(int v, Counts counts, Map<String, long[]> classes) {
        counts.objects++;
        counts.bytes += heap.osize[v];
        long[] tally = classes.computeIfAbsent(heap.cname(v), k -> new long[2]);
        tally[0]++;
        tally[1] += heap.osize[v];
        if (heap.isByteArray(v)) {
            counts.byteArrays++;
            counts.byteArrayBytes += heap.osize[v];
        } else if (heap.okind[v] == HprofHeap.INST) {
            int c = heap.ocls[v];
            if (pool[c]) {
                counts.pools++;
                int list = heap.refField(v, "f_listConst");
                counts.constants += list < 0 ? 0 : Math.max(0, heap.intField(list, "size"));
            }
            if (component[c]) {
                String name = heap.classes.get(c).name;
                counts.structures.merge(name.substring(name.lastIndexOf('.') + 1), 1L, Long::sum);
            }
            if (astNode[c]) {
                counts.astNodes++;
                if (heap.refField(v, "m_parent") < 0) {
                    counts.astTrees++;
                }
            }
            if (source[c]) {
                counts.sources++;
            }
        }
    }

    /**
     * What root {@code r}'s entries alone keep alive: each entry's retained size, but for an entry that another one
     * dominates, and for one that an earlier root holds.
     */
    private long retained(int r, int[] entries) {
        var set = new LinkedHashSet<Integer>();
        Arrays.stream(entries)
                .filter(e -> e >= 0 && heap.dfn[e] >= 0 && (owner[e] == r || heap.okind[e] == HprofHeap.CLASS))
                .forEach(set::add);
        long sum = 0;
        for (int e : set) {
            boolean dominated = false;
            for (int d = heap.idomD[heap.dfn[e]]; d > 0 && !dominated; d = heap.idomD[d]) {
                dominated = set.contains(heap.vtx[d]);
            }
            if (!dominated) {
                sum += heap.retained(e);
            }
        }
        return sum;
    }

    /** What one root holds so far. */
    private static final class Counts {
        long objects, bytes, pools, constants, astNodes, astTrees, sources, byteArrays, byteArrayBytes;
        final Map<String, Long>  structures = new TreeMap<>();
        final Map<Integer, Long> shares     = new TreeMap<>();
    }

    // ----- what only a dump shows ---------------------------------------------------------------

    private void overview(StringBuilder out) {
        long reachable = 0;
        long bytes     = 0;
        long held      = 0;
        long garbage   = 0;
        for (int i = 0; i < heap.n; ++i) {
            if (heap.okind[i] == HprofHeap.CLASS) {
                continue;
            }
            if (heap.dfn[i] < 0) {
                garbage += heap.osize[i];
            } else {
                ++reachable;
                bytes += heap.osize[i];
                if (owner[i] >= 0) {
                    held += heap.osize[i];
                }
            }
        }
        out.append("\nThe dump: ").append(count(heap.n)).append(" objects, of which ").append(count(reachable))
                .append(" reachable, ").append(size(bytes)).append(", the roots above holding ").append(size(held))
                .append("; ").append(size(garbage)).append(" that no GC root the dump records reaches.\n");
    }

    /**
     * The reachable objects that no root reaches, by the GC root that keeps them: a thread's stack frame keeps what a
     * running compile holds, a class what its statics hold.
     */
    private void unreached(StringBuilder out) {
        int[] top = new int[heap.reach];
        for (int d = 1; d < heap.reach; ++d) {
            top[d] = heap.idomD[d] == 0 ? d : top[heap.idomD[d]];
        }
        var byRoot  = new HashMap<String, long[]>();
        var byClass = new HashMap<String, long[]>();
        for (int i = 0; i < heap.n; ++i) {
            if (heap.dfn[i] < 0 || owner[i] != NONE || heap.okind[i] == HprofHeap.CLASS) {
                continue;
            }
            int    node  = heap.vtx[top[heap.dfn[i]]];
            String label = (heap.rootLabelOf[node] == null ? "reachable from several GC roots" : heap.rootLabelOf[node])
                    + ": " + HprofHeap.shortName(heap.cname(node));
            add(byRoot, label, heap.osize[i]);
            add(byClass, heap.cname(i), heap.osize[i]);
        }
        long[] sum = byClass.values().stream().reduce(new long[2], (a, b) -> new long[] {a[0] + b[0], a[1] + b[1]});
        out.append("\nWhat no root reaches: ").append(count(sum[0])).append(" objects, ").append(size(sum[1]))
                .append(", by the GC root whose dominator subtree holds them\n");
        var table = new Table("<GC root: its object", "objects", "size");
        top(byRoot, TOP).forEach(e -> table.row(e.getKey(), count(e.getValue()[0]), size(e.getValue()[1])));
        table.render(out);
        out.append("\n  and by class\n");
        var classes = new Table("<class", "objects", "size");
        top(byClass, TOP).forEach(e -> classes.row(e.getKey(), count(e.getValue()[0]), size(e.getValue()[1])));
        classes.render(out);
    }

    private void byteArrays(StringBuilder out) {
        var byReferrer = new HashMap<String, long[]>();
        var largest    = new ArrayList<Integer>();
        long total = 0;
        long bytes = 0;
        for (int i = 0; i < heap.n; ++i) {
            if (heap.dfn[i] < 0 || !heap.isByteArray(i)) {
                continue;
            }
            ++total;
            bytes += heap.osize[i];
            add(byReferrer, heap.immediate(i), heap.osize[i]);
            largest.add(i);
        }
        out.append("\nByte arrays: ").append(count(total)).append(", ").append(size(bytes))
                .append(", by their referrer's field (several joined by |)\n");
        var table = new Table("<referrer", "arrays", "size", "average");
        top(byReferrer, TOP).forEach(e -> table.row(e.getKey(), count(e.getValue()[0]), size(e.getValue()[1]),
                size(e.getValue()[1] / Math.max(1, e.getValue()[0]))));
        table.render(out);
        largest.sort(Comparator.comparingInt(i -> -heap.olen[i]));
        out.append("\n  the largest, with what holds each\n");
        var big = new Table("length", "<holder");
        largest.stream().limit(10).forEach(i -> big.row(count(heap.olen[i]), heap.holder(i)));
        big.render(out);
    }

    /**
     * The retained size of each module's structures, by module name, and of each constant pool, with its file's module.
     */
    private void modules(StringBuilder out) {
        var byName = new TreeMap<String, long[]>();
        for (int m : heap.instancesOf("org.xvm.asm.ModuleStructure")) {
            if (heap.dfn[m] >= 0) {
                add(byName, String.valueOf(heap.moduleNameOfConstant(heap.refField(m, "m_constId"))), heap.retained(m));
            }
        }
        out.append("\nRetained by module: each ModuleStructure's retained size, summed by module name\n");
        var table = new Table("<module", "structures", "retained");
        byName.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> -e.getValue()[1]))
                .forEach(e -> table.row(e.getKey(), count(e.getValue()[0]), size(e.getValue()[1])));
        table.render(out);
        var pools = Arrays.stream(heap.instancesOf("org.xvm.asm.ConstantPool"))
                .filter(p -> heap.dfn[p] >= 0)
                .boxed()
                .sorted(Comparator.comparingLong(p -> -heap.retained(p)))
                .toList();
        out.append("\nRetained by constant pool: ").append(count(pools.size())).append(" pools, the largest ")
                .append(Math.min(pools.size(), TOP * 2)).append('\n');
        var byPool = new Table("<file's module", "constants", "retained", "<dominated by", "<root");
        for (int p : pools.subList(0, Math.min(pools.size(), TOP * 2))) {
            int file = owningFile(p);
            int list = heap.refField(p, "f_listConst");
            int idom = heap.idomNode(p);
            byPool.row(file < 0 ? "?" : String.valueOf(heap.moduleNameOfConstant(heap.refField(file, "m_idModule"))),
                    count(list < 0 ? 0 : heap.intField(list, "size")), size(heap.retained(p)),
                    idom < 0 ? "-" : HprofHeap.shortName(heap.cname(idom)), owner[p] >= 0 ? "#" + owner[p] : "none");
        }
        byPool.render(out);
    }

    /** The FileStructure that a structure or a constant pool is in, by the structures' parents and the pool's file. */
    private int owningFile(int x) {
        int cur = x;
        for (int k = 0; k < 200 && cur >= 0; ++k) {
            if (heap.cname(cur).equals("org.xvm.asm.FileStructure")) {
                return cur;
            }
            int parent = heap.refField(cur, "m_xsParent");
            cur = parent < 0 ? heap.refField(cur, "f_struct") : parent;
        }
        return -1;
    }

    /** Byte arrays and strings with equal contents: what a copy of each beyond the first takes. */
    private void duplicates(StringBuilder out) {
        var groups = new HashMap<Long, List<Integer>>();
        for (int i = 0; i < heap.n; ++i) {
            if (heap.dfn[i] < 0 || !heap.isByteArray(i) || heap.olen[i] == 0) {
                continue;
            }
            long hash = 1125899906842597L ^ heap.olen[i];
            long base = heap.arrayData(i);
            for (int k = 0; k < heap.olen[i]; ++k) {
                hash = 31 * hash + heap.seg.get(HprofHeap.BYTE, base + k);
            }
            groups.computeIfAbsent(hash, x -> new ArrayList<>()).add(i);
        }
        var copied = groups.values().stream().filter(g -> g.size() > 1)
                .sorted(Comparator.comparingLong(g -> -(long) (g.size() - 1) * heap.osize[g.getFirst()]))
                .toList();
        long extra = copied.stream().mapToLong(g -> (long) (g.size() - 1) * heap.osize[g.getFirst()]).sum();
        out.append("\nDuplicates: byte arrays with equal contents (by a 64-bit hash), ")
                .append(count(copied.stream().mapToLong(g -> g.size() - 1).sum())).append(" copies beyond the first, ")
                .append(size(extra)).append('\n');
        var table = new Table("length", "copies", "extra", "<holders");
        copied.stream().limit(10).forEach(g -> table.row(count(heap.olen[g.getFirst()]), count(g.size()),
                size((long) (g.size() - 1) * heap.osize[g.getFirst()]),
                String.join(" ; ", g.stream().limit(3).map(heap::holder).collect(Collectors.toCollection(LinkedHashSet::new)))));
        table.render(out);

        var strings = new HashMap<String, List<Integer>>();
        for (int s : heap.instancesOf("java.lang.String")) {
            String value = heap.dfn[s] < 0 ? null : heap.stringValue(s);
            if (value != null) {
                strings.computeIfAbsent(value, x -> new ArrayList<>()).add(s);
            }
        }
        var byHolder = new HashMap<String, long[]>();
        long copies = 0;
        long wasted = 0;
        for (var group : strings.values()) {
            int first = group.isEmpty() ? -1 : heap.refField(group.getFirst(), "value");
            for (int s : group.subList(1, group.size())) {
                int  value = heap.refField(s, "value");
                long b     = heap.osize[s] + (value >= 0 && value != first ? heap.osize[value] : 0);
                ++copies;
                wasted += b;
                add(byHolder, heap.holder(s), b);
            }
        }
        out.append("\n  strings with equal contents: ").append(count(copies)).append(" copies beyond the first, ")
                .append(size(wasted)).append(" with their unshared arrays, by what holds the copies\n");
        var holders = new Table("<holder", "copies", "size");
        top(byHolder, 10).forEach(e -> holders.row(e.getKey(), count(e.getValue()[0]), size(e.getValue()[1])));
        holders.render(out);
    }

    private void gcRoots(StringBuilder out) {
        int[] kids = Arrays.copyOfRange(heap.childList, heap.childStart[0], heap.childStart[1]);
        out.append("\nLargest GC roots by retained size\n");
        var table = new Table("retained", "<GC root", "<object", "<root");
        Arrays.stream(kids).boxed().sorted(Comparator.comparingLong(d -> -heap.retD[d])).limit(TOP).forEach(d -> {
            int node = heap.vtx[d];
            table.row(size(heap.retD[d]), heap.rootLabelOf[node] == null ? "reachable from several GC roots" : heap.rootLabelOf[node],
                    HprofHeap.shortName(heap.cname(node)), node < heap.n && owner[node] >= 0 ? "#" + owner[node] : "none");
        });
        table.render(out);
    }

    // ----- helpers ------------------------------------------------------------------------------

    private static boolean[] or(boolean[]... flags) {
        boolean[] any = new boolean[flags[0].length];
        for (boolean[] each : flags) {
            for (int i = 0; i < any.length; ++i) {
                any[i] |= each[i];
            }
        }
        return any;
    }

    private static void add(Map<String, long[]> tallies, String key, long bytes) {
        long[] tally = tallies.computeIfAbsent(key, k -> new long[2]);
        tally[0]++;
        tally[1] += bytes;
    }

    private static List<Map.Entry<String, long[]>> top(Map<String, long[]> tallies, int limit) {
        return tallies.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> -e.getValue()[1]))
                .limit(limit)
                .toList();
    }

    private static String count(long number) {
        return HeapReport.count(number);
    }

    private static String size(long bytes) {
        return HeapReport.size(bytes);
    }

    /**
     * A plain-text table: its columns as wide as their widest cell, a header that starts with {@code <} left-aligned,
     * as its cells are, and the others right-aligned.
     */
    static final class Table {
        private final String[]       headers;
        private final boolean[]      left;
        private final List<String[]> rows = new ArrayList<>();

        Table(String... headers) {
            this.headers = new String[headers.length];
            this.left    = new boolean[headers.length];
            for (int i = 0; i < headers.length; ++i) {
                left[i]         = headers[i].startsWith("<");
                this.headers[i] = left[i] ? headers[i].substring(1) : headers[i];
            }
        }

        void row(String... cells) {
            rows.add(cells);
        }

        void render(StringBuilder out) {
            int[] width = new int[headers.length];
            for (int i = 0; i < headers.length; ++i) {
                width[i] = headers[i].length();
                for (String[] row : rows) {
                    width[i] = Math.max(width[i], Math.min(row[i].length(), MAX_CELL));
                }
            }
            line(out, headers, width);
            rows.forEach(row -> line(out, row, width));
        }

        private void line(StringBuilder out, String[] cells, int[] width) {
            var line = new StringBuilder("  ");
            for (int i = 0; i < cells.length; ++i) {
                String cell = cells[i].length() > MAX_CELL ? cells[i].substring(0, MAX_CELL - 3) + "..." : cells[i];
                String pad  = " ".repeat(width[i] - cell.length());
                line.append(i == 0 ? "" : "  ").append(left[i] ? cell + (i == cells.length - 1 ? "" : pad) : pad + cell);
            }
            out.append(line).append('\n');
        }

        private static final int MAX_CELL = 110;
    }
}
