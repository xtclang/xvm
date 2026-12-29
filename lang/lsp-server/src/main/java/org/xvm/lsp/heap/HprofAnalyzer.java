package org.xvm.lsp.heap;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.xvm.asm.Component;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.FileStructure;
import org.xvm.asm.ModuleStructure;
import org.xvm.compiler.Source;
import org.xvm.compiler.ast.AstNode;

/**
 * Analyzes a heap dump of the language server, in a JVM of its own, as {@code xtc/heapReport} asks for with a dump:
 * parsing a dump of hundreds of megabytes takes several times as much, which the server's own heap must not.
 *
 * <p>The report has the shape of the server's walk of its caches ({@link HeapWalk}): the dump holds the server's roots,
 * an instance of {@link HeapDumpRoots}, and each object counts once, for the first root that reaches it, in the roots'
 * order. Sizes here are measured, not estimated, each root has its retained size by the dump's dominator tree, and the
 * analysis follows the JDK's objects too. Then come what only a dump shows: the byte arrays by their referrer, the
 * retained size of each module and each constant pool, the duplicated byte arrays and strings, and what no root
 * reaches, by the GC root that keeps it, such as a compiling thread's stack.
 *
 * <p>Usage: {@code HprofAnalyzer [--until-input-ends] <dump.hprof> <report.txt>}. It exits with 0 when it wrote the
 * report, 2 for a wrong command line, 1 when the dump could not be read or analyzed, with why on its standard error,
 * and 3 when, started with {@value #UNTIL_INPUT_ENDS}, its input ended first.
 */
public final class HprofAnalyzer {
    /**
     * The option with which the analysis ends when its input does, as the server starts it.
     */
    public static final String UNTIL_INPUT_ENDS = "--until-input-ends";

    /**
     * The exit code of an analysis that ended as its input did.
     */
    static final int ORPHANED = 3;

    /**
     * The class of the server's roots in a dump: its single reachable instance names them.
     */
    static final Class<?> ROOTS = HeapDumpRoots.class;

    /**
     * The fields of the roots in a dump, which the analysis reads by their names.
     */
    static final HprofHeap.Field FOLDERS    = new HprofHeap.Field(ROOTS, "folders");
    static final HprofHeap.Field MODULES    = new HprofHeap.Field(ROOTS, "modules");
    static final HprofHeap.Field CACHES     = new HprofHeap.Field(ROOTS, "caches");
    static final HprofHeap.Field ENTRIES    = new HprofHeap.Field(ROOTS, "entries");
    static final HprofHeap.Field BOUNDARIES = new HprofHeap.Field(ROOTS, "boundaries");

    /**
     * Every field of the roots that the analysis reads by name.
     */
    static final List<HprofHeap.Field> READ = List.of(FOLDERS, MODULES, CACHES, ENTRIES, BOUNDARIES);

    /**
     * The classes whose instances describe the roots rather than hold them, which the dominator tree leaves out: the
     * dumping thread's frame holds them, and through them every root's objects.
     */
    static final Set<String> DESCRIPTIONS = Set.of(ROOTS.getName(), HeapRoot.class.getName());

    /**
     * The owner of an object that no root reaches.
     */
    private static final int NONE = -1;

    /**
     * The owner of the roots' own description in the dump, which counts for nothing.
     */
    private static final int MANIFEST = -2;

    /**
     * The owner of a service that owns the caches, which the walk enters only
     * where a root names it.
     */
    private static final int BOUNDARY = -3;

    private static final int TOP = 15;

    /**
     * The deepest that structures nest in their file, beyond which a parent chain is not followed.
     */
    private static final int MAX_NESTING = 200;

    /**
     * The order of the tallies in a table: the largest first.
     */
    private static final Comparator<Map.Entry<String, Tally>> LARGEST_FIRST =
            Map.Entry.comparingByValue(Comparator.comparingLong(Tally::bytes).reversed());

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
        owner     = new int[heap.objects()];
        Arrays.fill(owner, NONE);
        skipEdge = new boolean[heap.fieldCodes()];
        for (int code = 0; code < skipEdge.length; ++code) {
            String field = heap.fieldName(code);
            skipEdge[code] = field.startsWith("java.lang.ref.Reference.") || field.startsWith("<class loader");
        }
        skipClass = or(heap.subclassesOf(ClassLoader.class), heap.subclassesOf(Thread.class), heap.subclassesOf(Enum.class));
        component = heap.subclassesOf(Component.class);
        astNode   = heap.subclassesOf(AstNode.class);
        pool      = heap.subclassesOf(ConstantPool.class);
        source    = heap.subclassesOf(Source.class);
    }

    /**
     * Writes the report of the dump to the report's file: {@code [--until-input-ends] <dump.hprof> <report.txt>}. With
     * {@value #UNTIL_INPUT_ENDS}, as the server starts it, it also ends, with exit code 3, when its standard input ends,
     * as when the server that started it is gone.
     *
     * @param args  the option, the dump, and the report's file
     */
    static void main(String[] args) {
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
        try (var heap = read(Path.of(files.getFirst()))) {
            System.err.printf(Locale.ROOT, "read %,d objects, %,d reachable, in %.1f s%n", heap.objects(), heap.reachable(),
                    (System.nanoTime() - start) / 1e9);
            Files.writeString(Path.of(files.get(1)), new HprofAnalyzer(heap).report());
            System.err.printf(Locale.ROOT, "analyzed in %.1f s%n", (System.nanoTime() - start) / 1e9);
        } catch (IOException | RuntimeException e) {
            System.err.println("cannot analyze " + files.getFirst() + ": " + e);
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    /**
     * Reads the standard input to its end, which no one writes, then ends the JVM:
     * its parent is gone.
     */
    private static void untilInputEnds() {
        try {
            // nothing is sent; the end is what counts
            System.in.transferTo(OutputStream.nullOutputStream());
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
     * The roots' tallies of the dump at {@code dump}, with which {@link #report()} starts.
     *
     * @param dump  a dump that the server took
     *
     * @return the roots' report
     *
     * @throws IOException  if the dump cannot be read
     */
    public static HeapReport roots(Path dump) throws IOException {
        try (var heap = read(dump)) {
            return new HprofAnalyzer(heap).roots();
        }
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
            notes.add("The dump holds no roots (" + ROOTS.getName() + "): only its heap-wide sections follow.");
            return new HeapReport("Heap report: an analysis of a heap dump", notes, List.of(), List.of());
        }
        int folderNames = heap.refField(manifest, FOLDERS);
        int moduleNames = heap.refField(manifest, MODULES);
        int cacheNames  = heap.refField(manifest, CACHES);
        int entries     = heap.refField(manifest, ENTRIES);
        int services    = heap.refField(manifest, BOUNDARIES);
        String[] folders = strings(folderNames);
        String[] modules = strings(moduleNames);
        String[] caches  = strings(cacheNames);
        owner[manifest] = MANIFEST;
        for (int array : new int[] {folderNames, moduleNames, cacheNames, entries, services}) {
            if (array >= 0) {
                owner[array] = MANIFEST;
            }
        }
        for (int service : elementsOf(services)) {
            if (service >= 0) {
                owner[service] = BOUNDARY;
            }
        }
        int[] lists   = elementsOf(entries);
        var   classes = new HashMap<String, Tally>();
        var   tallies = new ArrayList<RootTally>();
        for (int r = 0; r < lists.length; ++r) {
            int[] objects = elementsOf(lists[r]);
            if (lists[r] >= 0) {
                owner[lists[r]] = MANIFEST;
            }
            tallies.add(walk(r, folders[r], modules[r], caches[r], objects, classes));
        }
        var top = top(classes, TOP).stream()
                .map(e -> new ClassTally(e.getKey(), e.getValue().count(), e.getValue().bytes()))
                .toList();
        return new HeapReport("Heap report: an analysis of the language server's heap dump", notes, tallies, top);
    }

    /**
     * The instance of the roots in the dump: the reachable one, which the dumping thread holds.
     */
    private int manifest() {
        return Arrays.stream(heap.instancesOf(ROOTS)).filter(heap::isReachable).findFirst().orElse(-1);
    }

    private String[] strings(int array) {
        return Arrays.stream(elementsOf(array))
                .mapToObj(s -> s < 0 ? "" : String.valueOf(heap.stringValue(s)))
                .toArray(String[]::new);
    }

    /**
     * The elements of object array {@code array}, by object index; none for a null field's -1.
     */
    private int[] elementsOf(int array) {
        return array < 0 ? new int[0] : heap.elements(array);
    }

    /**
     * Walks root {@code r} from its {@code entries}: a class stands for its static fields, and a service that owns the
     * caches is entered only where a root names it.
     */
    private RootTally walk(int r, String folder, String module, String cache, int[] entries,
                           Map<String, Tally> classes) {
        var counts  = new Counts();
        var pending = new HprofHeap.IntBuf(64);
        for (int e : entries) {
            if (e < 0) {
                continue;
            }
            if (heap.isClass(e)) {
                follow(e, r, pending, counts);
            } else {
                if (owner[e] == BOUNDARY) {
                    owner[e] = NONE;
                }
                reach(e, r, pending, counts);
            }
        }
        while (!pending.isEmpty()) {
            int v = pending.pop();
            count(v, counts, classes);
            follow(v, r, pending, counts);
        }
        return new RootTally(folder, module, cache, counts.objects, counts.bytes, retained(r, entries), counts.pools,
                counts.constants, counts.structures, counts.astNodes, counts.astTrees, counts.sources,
                counts.byteArrays, counts.byteArrayBytes, counts.shares);
    }

    /**
     * Reaches what object {@code v} refers to, but by the references that no root follows.
     */
    private void follow(int v, int r, HprofHeap.IntBuf pending, Counts counts) {
        for (int e = heap.firstReference(v); e < heap.endReference(v); ++e) {
            if (!skipEdge[heap.referenceField(e)]) {
                reach(heap.referenced(e), r, pending, counts);
            }
        }
    }

    private void reach(int w, int r, HprofHeap.IntBuf pending, Counts counts) {
        if (heap.isClass(w) || heap.isInstance(w) && skipClass[heap.classIndex(w)]) {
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

    private void count(int v, Counts counts, Map<String, Tally> classes) {
        counts.objects++;
        counts.bytes += heap.size(v);
        add(classes, heap.className(v), heap.size(v));
        if (heap.isByteArray(v)) {
            counts.byteArrays++;
            counts.byteArrayBytes += heap.size(v);
        } else if (heap.isInstance(v)) {
            int c = heap.classIndex(v);
            if (pool[c]) {
                counts.pools++;
                counts.constants += constants(v);
            }
            if (component[c]) {
                String name = heap.nameOfClass(c);
                counts.structures.merge(name.substring(name.lastIndexOf('.') + 1), 1L, Long::sum);
            }
            if (astNode[c]) {
                counts.astNodes++;
                if (heap.refField(v, HprofHeap.AST_PARENT) < 0) {
                    counts.astTrees++;
                }
            }
            if (source[c]) {
                counts.sources++;
            }
        }
    }

    /**
     * The number of constants in constant pool {@code pool}, as {@code ConstantPool.size()} has it.
     */
    private int constants(int pool) {
        int list = heap.refField(pool, HprofHeap.POOL_CONSTANTS);
        return list < 0 ? 0 : Math.max(0, heap.listSize(list));
    }

    /**
     * What root {@code r}'s entries alone keep alive: each entry's retained size, but for an entry that another one
     * dominates, and for one that an earlier root holds.
     */
    private long retained(int r, int[] entries) {
        var set = new LinkedHashSet<Integer>();
        Arrays.stream(entries)
                .filter(e -> e >= 0 && heap.isReachable(e) && (owner[e] == r || heap.isClass(e)))
                .forEach(set::add);
        long sum = 0;
        for (int e : set) {
            if (!dominatedByAny(e, set)) {
                sum += heap.retained(e);
            }
        }
        return sum;
    }

    /**
     * Whether one of {@code objects} dominates object {@code e}, up the dominator tree.
     */
    private boolean dominatedByAny(int e, Set<Integer> objects) {
        for (int d = heap.dominator(e); d >= 0; d = heap.dominator(d)) {
            if (objects.contains(d)) {
                return true;
            }
        }
        return false;
    }

    /**
     * How many objects, and their size in bytes.
     */
    private static final class Tally {
        private long count;
        private long bytes;

        void add(long size) {
            ++count;
            bytes += size;
        }

        long count() {
            return count;
        }

        long bytes() {
            return bytes;
        }
    }

    /**
     * What one root holds so far.
     */
    private static final class Counts {
        private long objects, bytes, pools, constants, astNodes, astTrees, sources, byteArrays, byteArrayBytes;
        private final Map<String, Long>  structures = new TreeMap<>();
        private final Map<Integer, Long> shares     = new TreeMap<>();
    }

    // ----- what only a dump shows ---------------------------------------------------------------

    private void overview(StringBuilder out) {
        long reachable = 0;
        long bytes     = 0;
        long held      = 0;
        long garbage   = 0;
        for (int i = 0; i < heap.objects(); ++i) {
            if (heap.isClass(i)) {
                continue;
            }
            if (!heap.isReachable(i)) {
                garbage += heap.size(i);
            } else {
                ++reachable;
                bytes += heap.size(i);
                if (owner[i] >= 0) {
                    held += heap.size(i);
                }
            }
        }
        out.append("\nThe dump: ").append(count(heap.objects())).append(" objects, of which ").append(count(reachable))
                .append(" reachable, ").append(size(bytes)).append(", the roots above holding ").append(size(held))
                .append("; ").append(size(garbage)).append(" that no GC root the dump records reaches.\n");
    }

    /**
     * The reachable objects that no root reaches, by the GC root that keeps them: a thread's stack frame keeps what a
     * running compile holds, a class what its statics hold.
     */
    private void unreached(StringBuilder out) {
        var byRoot  = new HashMap<String, Tally>();
        var byClass = new HashMap<String, Tally>();
        for (int i = 0; i < heap.objects(); ++i) {
            if (!heap.isReachable(i) || owner[i] != NONE || heap.isClass(i)) {
                continue;
            }
            int    top   = heap.topDominator(i);
            String label = heap.gcRootLabel(top);
            add(byRoot, (label == null ? "reachable from several GC roots" : label) + ": " +
                    HprofHeap.shortName(heap.className(top)), heap.size(i));
            add(byClass, heap.className(i), heap.size(i));
        }
        long objects = byClass.values().stream().mapToLong(Tally::count).sum();
        long bytes   = byClass.values().stream().mapToLong(Tally::bytes).sum();
        out.append("\nWhat no root reaches: ").append(count(objects)).append(" objects, ").append(size(bytes))
                .append(", by the GC root whose dominator subtree holds them\n");
        var table = new Table("<GC root: its object", "objects", "size");
        top(byRoot, TOP).forEach(e -> table.row(e.getKey(), e.getValue()));
        table.render(out);
        out.append("\n  and by class\n");
        var classes = new Table("<class", "objects", "size");
        top(byClass, TOP).forEach(e -> classes.row(e.getKey(), e.getValue()));
        classes.render(out);
    }

    private void byteArrays(StringBuilder out) {
        var byReferrer = new HashMap<String, Tally>();
        var largest    = new ArrayList<Integer>();
        long total = 0;
        long bytes = 0;
        for (int i = 0; i < heap.objects(); ++i) {
            if (!heap.isReachable(i) || !heap.isByteArray(i)) {
                continue;
            }
            ++total;
            bytes += heap.size(i);
            add(byReferrer, heap.immediate(i), heap.size(i));
            largest.add(i);
        }
        out.append("\nByte arrays: ").append(count(total)).append(", ").append(size(bytes))
                .append(", by their referrer's field (several joined by |)\n");
        var table = new Table("<referrer", "arrays", "size", "average");
        top(byReferrer, TOP).forEach(e -> table.row(e.getKey(), count(e.getValue().count()), size(e.getValue().bytes()),
                size(e.getValue().bytes() / Math.max(1, e.getValue().count()))));
        table.render(out);
        largest.sort(Comparator.comparingInt(i -> -heap.length(i)));
        out.append("\n  the largest, with what holds each\n");
        var big = new Table("length", "<holder");
        largest.stream().limit(10).forEach(i -> big.row(count(heap.length(i)), heap.holder(i)));
        big.render(out);
    }

    /**
     * The retained size of each module's structures, by module name, and of each constant pool, with its file's module.
     */
    private void modules(StringBuilder out) {
        var byName = new TreeMap<String, Tally>();
        for (int m : heap.instancesOf(ModuleStructure.class)) {
            if (heap.isReachable(m)) {
                add(byName, String.valueOf(heap.moduleName(heap.refField(m, HprofHeap.COMPONENT_IDENTITY))), heap.retained(m));
            }
        }
        out.append("\nRetained by module: each ModuleStructure's retained size, summed by module name\n");
        var table = new Table("<module", "structures", "retained");
        byName.entrySet().stream()
                .sorted(LARGEST_FIRST)
                .forEach(e -> table.row(e.getKey(), e.getValue()));
        table.render(out);
        var pools = Arrays.stream(heap.instancesOf(ConstantPool.class))
                .filter(heap::isReachable)
                .boxed()
                .sorted(Comparator.comparingLong(p -> -heap.retained(p)))
                .toList();
        out.append("\nRetained by constant pool: ").append(count(pools.size())).append(" pools, the largest ")
                .append(Math.min(pools.size(), TOP * 2)).append('\n');
        var byPool = new Table("<file's module", "constants", "retained", "<dominated by", "<root");
        for (int p : pools.subList(0, Math.min(pools.size(), TOP * 2))) {
            int file      = owningFile(p);
            int dominator = heap.dominator(p);
            byPool.row(file < 0 ? "?" : String.valueOf(heap.moduleName(heap.refField(file, HprofHeap.FILE_MODULE))),
                    count(constants(p)), size(heap.retained(p)),
                    dominator < 0 ? "<GC roots>" : HprofHeap.shortName(heap.className(dominator)),
                    owner[p] >= 0 ? "#" + owner[p] : "none");
        }
        byPool.render(out);
    }

    /**
     * The FileStructure that a structure or a constant pool is in, by their parents.
     */
    private int owningFile(int x) {
        int cur = x;
        for (int k = 0; k < MAX_NESTING && cur >= 0; ++k) {
            if (heap.className(cur).equals(FileStructure.class.getName())) {
                return cur;
            }
            cur = heap.refField(cur, HprofHeap.STRUCTURE_PARENT);
        }
        return -1;
    }

    /**
     * Byte arrays and strings with equal contents: what a copy of each beyond the first takes.
     */
    private void duplicates(StringBuilder out) {
        var groups = new HashMap<Long, List<Integer>>();
        for (int i = 0; i < heap.objects(); ++i) {
            if (heap.isReachable(i) && heap.isByteArray(i) && heap.length(i) > 0) {
                groups.computeIfAbsent(heap.contentHash(i), _ -> new ArrayList<>()).add(i);
            }
        }
        var copied = groups.values().stream().filter(g -> g.size() > 1)
                .sorted(Comparator.comparingLong(g -> -extraSize(g)))
                .toList();
        long extra = copied.stream().mapToLong(this::extraSize).sum();
        out.append("\nDuplicates: byte arrays with equal contents (by a 64-bit hash), ")
                .append(count(copied.stream().mapToLong(g -> g.size() - 1).sum())).append(" copies beyond the first, ")
                .append(size(extra)).append('\n');
        var table = new Table("length", "copies", "extra", "<holders");
        copied.stream().limit(10).forEach(g -> table.row(count(heap.length(g.getFirst())), count(g.size()),
                size(extraSize(g)),
                String.join(" ; ", g.stream().limit(3).map(heap::holder).collect(Collectors.toCollection(LinkedHashSet::new)))));
        table.render(out);

        var strings = new HashMap<String, List<Integer>>();
        for (int s : heap.instancesOf(String.class)) {
            String value = heap.isReachable(s) ? heap.stringValue(s) : null;
            if (value != null) {
                strings.computeIfAbsent(value, _ -> new ArrayList<>()).add(s);
            }
        }
        var byHolder = new HashMap<String, Tally>();
        long copies = 0;
        long wasted = 0;
        for (var group : strings.values()) {
            int first = heap.refField(group.getFirst(), HprofHeap.STRING_VALUE);
            for (int s : group.subList(1, group.size())) {
                int  value = heap.refField(s, HprofHeap.STRING_VALUE);
                long b     = heap.size(s) + (value >= 0 && value != first ? heap.size(value) : 0);
                ++copies;
                wasted += b;
                add(byHolder, heap.holder(s), b);
            }
        }
        out.append("\n  strings with equal contents: ").append(count(copies)).append(" copies beyond the first, ")
                .append(size(wasted)).append(" with their unshared arrays, by what holds the copies\n");
        var holders = new Table("<holder", "copies", "size");
        top(byHolder, 10).forEach(e -> holders.row(e.getKey(), e.getValue()));
        holders.render(out);
    }

    /**
     * What the copies in a group of equal byte arrays take beyond the first.
     */
    private long extraSize(List<Integer> group) {
        return (long) (group.size() - 1) * heap.size(group.getFirst());
    }

    private void gcRoots(StringBuilder out) {
        out.append("\nLargest GC roots by retained size\n");
        var table = new Table("retained", "<GC root", "<object", "<root");
        Arrays.stream(heap.dominatedByRoots()).boxed().sorted(Comparator.comparingLong(i -> -heap.retained(i))).limit(TOP).forEach(i -> {
            String label = heap.gcRootLabel(i);
            table.row(size(heap.retained(i)), label == null ? "reachable from several GC roots" : label,
                    HprofHeap.shortName(heap.className(i)), owner[i] >= 0 ? "#" + owner[i] : "none");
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

    private static void add(Map<String, Tally> tallies, String key, long bytes) {
        tallies.computeIfAbsent(key, _ -> new Tally()).add(bytes);
    }

    private static List<Map.Entry<String, Tally>> top(Map<String, Tally> tallies, int limit) {
        return tallies.entrySet().stream().sorted(LARGEST_FIRST).limit(limit).toList();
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
        private static final int MAX_CELL = 110;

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

        /**
         * A row of a tally's key, its objects and their size.
         */
        void row(String key, Tally tally) {
            row(key, count(tally.count()), size(tally.bytes()));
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
    }
}
