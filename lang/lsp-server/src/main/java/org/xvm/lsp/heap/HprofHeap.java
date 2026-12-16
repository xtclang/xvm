package org.xvm.lsp.heap;

import java.io.IOException;
import java.io.Serial;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.xvm.asm.Component;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.FileStructure;
import org.xvm.asm.XvmStructure;
import org.xvm.asm.constants.ModuleConstant;
import org.xvm.asm.constants.StringConstant;
import org.xvm.compiler.ast.AstNode;

/**
 * A HotSpot heap dump (HPROF 1.0.2), read into arrays: its objects, the references between them by field, its GC
 * roots, and the dominator tree (Lengauer-Tarjan) with each object's retained size. Shallow sizes are those of a 64-bit
 * HotSpot with compressed references and class pointers: a 12-byte header, the fields at their sizes, 8-byte alignment;
 * an array's header is 16 bytes. Every class object is a GC root, as its statics are.
 *
 * <p>The dump is mapped, not read onto the heap; the arrays take about 150 bytes for each object of the dump, which is
 * why the server runs its analysis in a JVM of its own ({@link HprofAnalyzer}). A dump that is not well formed, as a
 * truncated one, fails its reading with a {@link Malformed} that says where.
 *
 * <p>An object is named by its index, from 0 to {@link #objects()}; the parallel arrays of their properties stay
 * primitive, for memory.
 */
final class HprofHeap
        implements AutoCloseable {
    /**
     * A field that the analysis reads by its name, with the class that declares it,
     * which a test checks.
     */
    record Field(Class<?> owner, String name) {}

    static final Field STRING_VALUE          = new Field(String.class, "value");
    static final Field STRING_CODER          = new Field(String.class, "coder");
    static final Field THREAD_NAME           = new Field(Thread.class, "name");
    static final Field LIST_SIZE             = new Field(ArrayList.class, "size");
    static final Field POOL_CONSTANTS        = new Field(ConstantPool.class, "f_listConst");
    static final Field COMPONENT_IDENTITY    = new Field(Component.class, "m_constId");
    static final Field FILE_MODULE           = new Field(FileStructure.class, "m_idModule");
    static final Field MODULE_NAME           = new Field(ModuleConstant.class, "m_constName");
    static final Field STRING_CONSTANT_VALUE = new Field(StringConstant.class, "m_sVal");
    static final Field STRUCTURE_PARENT      = new Field(XvmStructure.class, "m_xsParent");
    static final Field AST_PARENT            = new Field(AstNode.class, "m_parent");

    /**
     * Every field that this class and {@link HprofAnalyzer} read by name.
     */
    static final List<Field> READ = List.of(STRING_VALUE, STRING_CODER, THREAD_NAME, LIST_SIZE, POOL_CONSTANTS,
            COMPONENT_IDENTITY, FILE_MODULE, MODULE_NAME, STRING_CONSTANT_VALUE, STRUCTURE_PARENT, AST_PARENT);

    /**
     * A heap dump that is not well formed.
     */
    static final class Malformed
            extends IllegalStateException {
        @Serial
        private static final long serialVersionUID = 1L;

        Malformed(String message) {
            super("malformed heap dump: " + message);
        }
    }

    // ----- state --------------------------------------------------------------------------------

    /**
     * The kinds of the dump's objects.
     */
    static final byte INSTANCE        = 0;
    static final byte OBJECT_ARRAY    = 1;
    static final byte PRIMITIVE_ARRAY = 2;
    static final byte CLASS           = 3;

    private static final ValueLayout.OfLong  LONG  = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
    private static final ValueLayout.OfInt   INT   = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
    private static final ValueLayout.OfShort SHORT = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
    private static final ValueLayout.OfByte  BYTE  = ValueLayout.JAVA_BYTE;

    /**
     * The HPROF basic types of a reference, an int and a byte.
     */
    private static final int OBJECT_TYPE = 2;
    private static final int BYTE_TYPE   = 8;
    private static final int INT_TYPE    = 10;
    private static final String[] PRIMITIVE_ARRAYS = {"", "", "", "", "boolean[]", "char[]", "float[]", "double[]",
            "byte[]", "short[]", "int[]", "long[]"};
    private static final String[] ROOT_KINDS = {"unknown", "JNI global", "JNI local", "Java frame", "native stack",
            "sticky class", "thread block", "monitor used", "thread object", "class (all classes as roots)"};
    private static final int JNI_LOCAL_ROOT = 2;
    private static final int FRAME_ROOT     = 3;
    private static final int CLASS_ROOT     = 9;

    /**
     * The size counted for a class object, which the dump does not give.
     */
    private static final int CLASS_OBJECT_SIZE = 112;

    /**
     * The longest array a JVM makes, beyond which a length is not a real one.
     */
    private static final long MAX_ARRAY = Integer.MAX_VALUE - 16;

    /**
     * How far the header's name may run before its end.
     */
    private static final int HEADER_LIMIT = 64;

    /**
     * How many collections and arrays {@link #holder} follows up to what holds them.
     */
    private static final int HOLDER_DEPTH = 12;

    private final Arena         arena;
    private final FileChannel   channel;
    private final MemorySegment segment;
    private final int           idSize;
    private final long          start;

    private final Map<Long, String>      utf8                = new HashMap<>();
    private final Map<Long, Long>        classNameIdByObj    = new HashMap<>();
    private final Map<Integer, Long>     classNameIdBySerial = new HashMap<>();
    private final Map<Long, FrameRecord> frames              = new HashMap<>();
    private final Map<Integer, long[]>   traces              = new HashMap<>();
    private final Map<Integer, Integer>  traceOfThread       = new HashMap<>();
    private final Map<Integer, Long>     threadObjOfSerial   = new HashMap<>();
    private final List<RawClass>         rawClasses          = new ArrayList<>();
    private final Map<Long, Cls>         classById           = new HashMap<>();
    private final List<String>           codeLabels          = new ArrayList<>();
    private final Map<String, Integer>   codeByLabel         = new HashMap<>();
    private List<Cls>                    classes;

    // the objects, by index: their ids, their records' offsets, kinds, classes, shallow sizes and lengths
    private long[] ids     = new long[1 << 20];
    private long[] offsets = new long[1 << 20];
    private byte[] kinds   = new byte[1 << 20];
    private int[]  lengths = new int[1 << 20];
    private int[]  classIndexes;
    private int[]  sizes;
    private int    count;
    private LongIntMap index;

    // the GC roots, as the dump lists them
    private long[] rootIds     = new long[1024];
    private int[]  rootKinds   = new int[1024];
    private int[]  rootThreads = new int[1024];
    private int[]  rootFrames  = new int[1024];
    private int    rootCount;

    // the references, from each object and to each object, with their field codes
    private int[]     edgeStart;
    private int[]     edgeTo;
    private int[]     edgeCode;
    private int[]     predStart;
    private int[]     predFrom;
    private int[]     predCode;
    private boolean[] isRoot;
    private String[]  rootLabelOf;
    private int[]     rootSuccessors;

    // the references that the dominator tree leaves out: those of these objects, and those of these field codes
    private boolean[] cutFrom;
    private boolean[] cutCode;

    // the dominator tree, in DFS-number space, where number 0 is the super root above the GC roots
    private int[]  dfsNumber;
    private int[]  nodeAt;
    private int[]  idom;
    private long[] retainedAt;
    private int    reached;
    private int[]  childStart;
    private int[]  childList;
    private int[]  topOf;

    private HprofHeap(Arena arena, FileChannel channel, MemorySegment segment) {
        this.arena   = arena;
        this.channel = channel;
        this.segment = segment;
        this.start   = headerEnd(segment);
        need(start, 4, segment.byteSize(), "the header");
        int size = segment.get(INT, start);
        if (size != 4 && size != 8) {
            throw new Malformed("an identifier size of " + size + "; HotSpot writes 4 or 8");
        }
        this.idSize = size;
    }

    /**
     * Read the dump at {@code path}: its objects, the graph of their references and its dominator tree. The tree leaves
     * out the references of the instances of the {@code detached} classes, which describe the heap rather than hold it,
     * and the fields of {@code java.lang.ref.Reference}, whose referent a weak or soft reference does not keep alive.
     *
     * @param path      an HPROF file, as {@code HotSpotDiagnosticMXBean.dumpHeap} or {@code jcmd GC.heap_dump} writes it
     * @param detached  the names of the classes whose instances' references the dominator tree leaves out
     *
     * @return the heap, which maps the file until it is closed
     *
     * @throws IOException  if the file cannot be read
     * @throws Malformed    if it is not a well-formed dump
     */
    static HprofHeap read(Path path, Set<String> detached) throws IOException {
        var channel = FileChannel.open(path, StandardOpenOption.READ);
        var arena   = Arena.ofConfined();
        try {
            var heap = new HprofHeap(arena, channel, channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size(), arena));
            heap.parse();
            heap.buildGraph();
            heap.detach(detached);
            heap.dominators();
            return heap;
        } catch (IOException | RuntimeException e) {
            arena.close();
            channel.close();
            throw e;
        }
    }

    @Override
    public void close() throws IOException {
        arena.close();
        channel.close();
    }

    // ----- objects ------------------------------------------------------------------------------

    /**
     * The number of objects in the dump, class objects among them.
     */
    int objects() {
        return count;
    }

    /**
     * Whether object {@code i} is an instance of a class, rather than an array or a class object.
     */
    boolean isInstance(int i) {
        return kinds[i] == INSTANCE;
    }

    /**
     * Whether object {@code i} is a class object.
     */
    boolean isClass(int i) {
        return kinds[i] == CLASS;
    }

    boolean isByteArray(int i) {
        return kinds[i] == PRIMITIVE_ARRAY && classIndexes[i] == BYTE_TYPE;
    }

    /**
     * The index of the class of instance or object array {@code i} in the dump's classes,
     * -1 for a class unknown.
     */
    int classIndex(int i) {
        return kinds[i] == INSTANCE || kinds[i] == OBJECT_ARRAY ? classIndexes[i] : -1;
    }

    /**
     * The name of the class of index {@code index}.
     */
    String nameOfClass(int index) {
        return classes.get(index).name();
    }

    /**
     * The shallow size of object {@code i}, in bytes.
     */
    int size(int i) {
        return sizes[i];
    }

    /**
     * The length of array {@code i}.
     */
    int length(int i) {
        return lengths[i];
    }

    /**
     * The name of the class of object {@code i}: {@code byte[]} for a byte array,
     * {@code class X} for class object X.
     */
    String className(int i) {
        if (i == count) {
            return "<GC roots>";
        }
        return switch (kinds[i]) {
            case INSTANCE -> classes.get(classIndexes[i]).name();
            case CLASS -> "class " + classById.get(ids[i]).name();
            case OBJECT_ARRAY -> classIndexes[i] < 0 ? "?[]" : classes.get(classIndexes[i]).name();
            case PRIMITIVE_ARRAY -> PRIMITIVE_ARRAYS[classIndexes[i]];
            default -> "?";
        };
    }

    /**
     * Which classes are {@code type} or extend it, by class index; it fails on a superclass cycle, which no well-formed
     * dump has.
     */
    boolean[] subclassesOf(Class<?> type) {
        String name = type.getName();
        boolean[] is = new boolean[classes.size()];
        for (var c : classes) {
            is[c.index()] = superclasses(c).stream().anyMatch(k -> k.name().equals(name));
        }
        return is;
    }

    /**
     * The instances of exactly the class {@code type}, reachable or not, by object index.
     */
    int[] instancesOf(Class<?> type) {
        return instancesOf(type.getName());
    }

    /**
     * The instances of exactly the class named {@code name}, reachable or not, by object index.
     */
    int[] instancesOf(String name) {
        var found = new IntBuf(16);
        for (var c : classes) {
            if (c.name().equals(name)) {
                for (int i = 0; i < count; ++i) {
                    if (kinds[i] == INSTANCE && classIndexes[i] == c.index()) {
                        found.add(i);
                    }
                }
            }
        }
        return found.toArray();
    }

    /**
     * The object that instance {@code i}'s reference field {@code field} holds,
     * or -1 for none or a null.
     */
    int refField(int i, Field field) {
        FieldLayout f = layoutOf(i, field);
        if (f == null || f.type() != OBJECT_TYPE) {
            return -1;
        }
        long v = id(objectData(i) + f.offset());
        return v == 0 ? -1 : index.get(v);
    }

    /**
     * The size of ArrayList {@code list}, its {@link #LIST_SIZE},
     * or -1 when it has no such {@code int} field.
     */
    int listSize(int list) {
        FieldLayout f = layoutOf(list, LIST_SIZE);
        return f == null || f.type() != INT_TYPE ? -1 : u4(objectData(list) + f.offset());
    }

    /**
     * The coder of String {@code s}, its {@link #STRING_CODER}, or -1 when it has no such field.
     */
    private int stringCoder(int s) {
        FieldLayout f = layoutOf(s, STRING_CODER);
        return f == null ? -1 : u1(objectData(s) + f.offset());
    }

    private FieldLayout layoutOf(int i, Field field) {
        return kinds[i] == INSTANCE ? classes.get(classIndexes[i]).fields().get(field.name()) : null;
    }

    /**
     * The elements of object array {@code i}, by object index, -1 for a null.
     */
    int[] elements(int i) {
        if (kinds[i] != OBJECT_ARRAY) {
            return new int[0];
        }
        int[] out = new int[lengths[i]];
        long base = objectData(i);
        for (int k = 0; k < out.length; ++k) {
            long v = id(base + (long) k * idSize);
            out[k] = v == 0 ? -1 : index.get(v);
        }
        return out;
    }

    /**
     * The text of String {@code s}, or null where its value is not a byte array.
     */
    String stringValue(int s) {
        int v = refField(s, STRING_VALUE);
        if (v < 0 || !isByteArray(v)) {
            return null;
        }
        byte[] b = bytes(v, lengths[v]);
        return new String(b, stringCoder(s) == 1 ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1);
    }

    /**
     * The name of module constant {@code constant}, or null.
     */
    String moduleName(int constant) {
        if (constant < 0) {
            return null;
        }
        int name = refField(constant, MODULE_NAME);
        int text = name < 0 ? -1 : refField(name, STRING_CONSTANT_VALUE);
        return text < 0 ? null : stringValue(text);
    }

    /**
     * A 64-bit hash of byte array {@code i}'s contents.
     */
    long contentHash(int i) {
        long hash = 1125899906842597L ^ lengths[i];
        long base = arrayData(i);
        for (int k = 0; k < lengths[i]; ++k) {
            hash = 31 * hash + segment.get(BYTE, base + k);
        }
        return hash;
    }

    // ----- references ---------------------------------------------------------------------------

    /**
     * The first of object {@code i}'s references, which run to {@link #endReference}.
     */
    int firstReference(int i) {
        return edgeStart[i];
    }

    int endReference(int i) {
        return edgeStart[i + 1];
    }

    /**
     * The object that reference {@code e} refers to.
     */
    int referenced(int e) {
        return edgeTo[e];
    }

    /**
     * The field of reference {@code e}, as a code that {@link #fieldName} names.
     */
    int referenceField(int e) {
        return edgeCode[e];
    }

    /**
     * The number of field codes.
     */
    int fieldCodes() {
        return codeLabels.size();
    }

    /**
     * The field of code {@code code}: its declaring class and its name,
     * as {@code java.lang.String.value}.
     */
    String fieldName(int code) {
        return codeLabels.get(code);
    }

    /**
     * The field of code {@code code}, its class's name shortened ({@link #shortName}).
     */
    String fieldLabel(int code) {
        return shortName(codeLabels.get(code));
    }

    /**
     * What holds an object: the first referrer's field, followed up through JDK collections and
     * arrays to the first object that is neither.
     */
    String holder(int obj) {
        int cur = obj;
        String first = null;
        String outer = null;
        for (int depth = 0; depth < HOLDER_DEPTH; ++depth) {
            int ps = predStart[cur];
            int pe = predStart[cur + 1];
            if (ps == pe) {
                String r = isRoot[cur] ? "root: " + rootLabelOf[cur] : "unreferenced";
                return outer == null ? r : r + " via " + outer;
            }
            int p = predFrom[ps];
            String l = fieldLabel(predCode[ps]);
            if (!isContainer(p)) {
                if (outer == null) {
                    return l;
                }
                return l + " via " + outer + " (" + first + ")";
            }
            if (first == null) {
                first = l;
            }
            outer = shortName(className(p));
            cur = p;
        }
        return "deep via " + outer;
    }

    /**
     * The fields of the objects that refer to {@code obj}, up to four of them joined by {@code |}.
     */
    String immediate(int obj) {
        var set = new TreeSet<String>();
        for (int e = predStart[obj]; e < predStart[obj + 1]; ++e) {
            set.add(fieldLabel(predCode[e]));
            if (set.size() > 3) {
                break;
            }
        }
        if (set.isEmpty()) {
            return isRoot[obj] ? "root: " + rootLabelOf[obj] : "unreferenced";
        }
        return String.join(" | ", set);
    }

    static String shortName(String name) {
        return name.replace("org.xvm.", "").replace("java.util.concurrent.", "j.u.c.").replace("java.util.", "j.u.")
                .replace("java.lang.", "j.l.");
    }

    private boolean isContainer(int i) {
        if (i >= count) {
            return false;
        }
        return switch (kinds[i]) {
            case OBJECT_ARRAY -> true;
            case INSTANCE -> classes.get(classIndexes[i]).container();
            default -> false;
        };
    }

    // ----- roots and dominators -----------------------------------------------------------------

    /**
     * Whether a GC root reaches object {@code i}, by the references that
     * the dominator tree follows.
     */
    boolean isReachable(int i) {
        return dfsNumber[i] >= 0;
    }

    /**
     * The number of reachable objects.
     */
    int reachable() {
        return reached - 1;
    }

    /**
     * What object {@code i} alone keeps alive, itself included, in bytes;
     * 0 for one that is not reachable.
     */
    long retained(int i) {
        return dfsNumber[i] < 0 ? 0 : retainedAt[dfsNumber[i]];
    }

    /**
     * The immediate dominator of object {@code i}, or -1 for one that the GC roots dominate,
     * or not reachable.
     */
    int dominator(int i) {
        int d = dfsNumber[i];
        if (d <= 0 || idom[d] <= 0) {
            return -1;
        }
        return nodeAt[idom[d]];
    }

    /**
     * The objects that the GC roots dominate directly, each the top of a subtree.
     */
    int[] dominatedByRoots() {
        return Arrays.stream(childList, childStart[0], childStart[1]).map(d -> nodeAt[d]).toArray();
    }

    /**
     * The object that the GC roots dominate directly whose subtree holds
     * reachable object {@code i}.
     */
    int topDominator(int i) {
        if (topOf == null) {
            topOf = new int[reached];
            for (int d = 1; d < reached; ++d) {
                topOf[d] = idom[d] == 0 ? d : topOf[idom[d]];
            }
        }
        return nodeAt[topOf[dfsNumber[i]]];
    }

    /**
     * How object {@code i} is a GC root, as a thread's frame or a class,
     * or null when it is not one.
     */
    String gcRootLabel(int i) {
        return i < count ? rootLabelOf[i] : null;
    }

    // ----- reading ------------------------------------------------------------------------------

    private long id(long off) {
        return idSize == 8 ? segment.get(LONG, off) : segment.get(INT, off) & 0xffffffffL;
    }

    private int u4(long off) {
        return segment.get(INT, off);
    }

    private long unsigned4(long off) {
        return u4(off) & 0xffffffffL;
    }

    private int u2(long off) {
        return segment.get(SHORT, off) & 0xffff;
    }

    private int u1(long off) {
        return segment.get(BYTE, off) & 0xff;
    }

    /**
     * The size of a value of HPROF basic type {@code t} in the dump.
     */
    private int typeSize(int t) {
        return t == OBJECT_TYPE ? idSize : jvmTypeSize(t);
    }

    /**
     * The size of a field of HPROF basic type {@code t} in a JVM with compressed references.
     */
    private static int jvmTypeSize(int t) {
        return switch (t) {
            case 4, 8 -> 1;
            case 5, 9 -> 2;
            case OBJECT_TYPE, 6, 10 -> 4;
            case 7, 11 -> 8;
            default -> throw new Malformed("basic type " + t);
        };
    }

    private static int align8(long v) {
        return (int) ((v + 7) & ~7L);
    }

    /**
     * {@code at}, where {@code bytes} more must fit before {@code end}; fails where they do not.
     */
    private long need(long at, long bytes, long end, String what) {
        if (bytes < 0 || at + bytes > end) {
            throw new Malformed(what + " at offset " + at + " ends past " + (end == segment.byteSize() ? "the file's end" : "its record's end"));
        }
        return at;
    }

    /**
     * An array's length, read unsigned, which must fit a Java array.
     */
    private int arrayLength(long off) {
        long length = unsigned4(off);
        if (length > MAX_ARRAY) {
            throw new Malformed("an array of " + length + " elements at offset " + off);
        }
        return (int) length;
    }

    private static int headerEnd(MemorySegment segment) {
        int limit = (int) Math.min(segment.byteSize(), HEADER_LIMIT);
        for (int p = 0; p < limit; ++p) {
            if (segment.get(BYTE, p) == 0) {
                byte[] name = new byte[p];
                MemorySegment.copy(segment, BYTE, 0, name, 0, p);
                if (!new String(name, StandardCharsets.US_ASCII).startsWith("JAVA PROFILE 1.0.")) {
                    throw new Malformed("no HPROF header");
                }
                return p + 1;
            }
        }
        throw new Malformed("no HPROF header");
    }

    private void parse() {
        long size = segment.byteSize();
        long p = need(start, 12, size, "the header") + 12;
        while (p < size) {
            need(p, 9, size, "a record");
            int tag = u1(p);
            long len = unsigned4(p + 5);
            long body = p + 9;
            need(body, len, size, "a record of tag " + tag);
            switch (tag) {
                case 0x01 -> {
                    need(body, idSize, body + len, "a string");
                    byte[] b = new byte[(int) (len - idSize)];
                    MemorySegment.copy(segment, BYTE, body + idSize, b, 0, b.length);
                    utf8.put(id(body), new String(b, StandardCharsets.UTF_8));
                }
                case 0x02 -> {
                    need(body, 8 + 2L * idSize, body + len, "a class load");
                    long obj = id(body + 4);
                    long nameId = id(body + 8 + idSize);
                    classNameIdByObj.put(obj, nameId);
                    classNameIdBySerial.put(u4(body), nameId);
                }
                case 0x04 -> {
                    need(body, 4L * idSize + 8, body + len, "a stack frame");
                    frames.put(id(body), new FrameRecord(id(body + idSize), u4(body + 4L * idSize)));
                }
                case 0x05 -> {
                    need(body, 12, body + len, "a stack trace");
                    long frameCount = unsigned4(body + 8);
                    need(body + 12, frameCount * idSize, body + len, "a stack trace's frames");
                    long[] f = new long[(int) frameCount];
                    for (int i = 0; i < f.length; ++i) {
                        f[i] = id(body + 12 + (long) i * idSize);
                    }
                    traces.put(u4(body), f);
                }
                case 0x0C, 0x1C -> heap(body, body + len);
                default -> { }
            }
            p = body + len;
        }
        classIndexes = new int[count];
        sizes = new int[count];
        var rawById = new HashMap<Long, RawClass>();
        rawClasses.forEach(raw -> rawById.put(raw.id(), raw));
        classes = new ArrayList<>(rawClasses.size());
        for (var raw : rawClasses) {
            String name = className(classNameIdByObj.get(raw.id()));
            classes.add(layout(raw, name, classes.size(), rawById));
        }
        classes.forEach(c -> classById.put(c.id(), c));
        for (int i = 0; i < count; ++i) {
            long off = offsets[i];
            switch (kinds[i]) {
                case INSTANCE -> {
                    var c = classById.get(id(off + idSize + 4));
                    if (c == null) {
                        throw new Malformed("an instance of an unknown class at offset " + off);
                    }
                    classIndexes[i] = c.index();
                    sizes[i] = c.size();
                }
                case OBJECT_ARRAY -> {
                    var c = classById.get(id(off + idSize + 8));
                    classIndexes[i] = c == null ? -1 : c.index();
                    sizes[i] = align8(16 + 4L * lengths[i]);
                }
                case PRIMITIVE_ARRAY -> {
                    int t = u1(off + idSize + 8);
                    classIndexes[i] = t;
                    sizes[i] = align8(16 + (long) jvmTypeSize(t) * lengths[i]);
                }
                case CLASS -> sizes[i] = CLASS_OBJECT_SIZE;
                default -> throw new IllegalStateException();
            }
        }
        index = new LongIntMap(count);
        for (int i = 0; i < count; ++i) {
            index.put(ids[i], i);
        }
    }

    private String className(Long nameId) {
        String s = nameId == null ? "?" : utf8.getOrDefault(nameId, "?");
        s = s.replace('/', '.');
        if (s.startsWith("[")) {
            int dims = 0;
            while (dims < s.length() && s.charAt(dims) == '[') {
                ++dims;
            }
            String e = s.substring(dims);
            String base = switch (e) {
                case "B" -> "byte";
                case "C" -> "char";
                case "I" -> "int";
                case "J" -> "long";
                case "S" -> "short";
                case "Z" -> "boolean";
                case "F" -> "float";
                case "D" -> "double";
                default -> e.startsWith("L") && e.endsWith(";") ? e.substring(1, e.length() - 1) : e;
            };
            s = base + "[]".repeat(dims);
        }
        return s;
    }

    private void addObject(long id, long off, byte kind, int len) {
        if (count == ids.length) {
            int cap = count * 2;
            ids = Arrays.copyOf(ids, cap);
            offsets = Arrays.copyOf(offsets, cap);
            kinds = Arrays.copyOf(kinds, cap);
            lengths = Arrays.copyOf(lengths, cap);
        }
        ids[count] = id;
        offsets[count] = off;
        kinds[count] = kind;
        lengths[count] = len;
        ++count;
    }

    private void addRoot(long id, int kind, int thread, int frame) {
        if (rootCount == rootIds.length) {
            int cap = rootCount * 2;
            rootIds = Arrays.copyOf(rootIds, cap);
            rootKinds = Arrays.copyOf(rootKinds, cap);
            rootThreads = Arrays.copyOf(rootThreads, cap);
            rootFrames = Arrays.copyOf(rootFrames, cap);
        }
        rootIds[rootCount] = id;
        rootKinds[rootCount] = kind;
        rootThreads[rootCount] = thread;
        rootFrames[rootCount] = frame;
        ++rootCount;
    }

    private void heap(long p, long end) {
        int is = idSize;
        while (p < end) {
            int t = u1(p++);
            switch (t) {
                case 0xFF -> { addRoot(id(need(p, is, end, "a root")), 0, -1, -1); p += is; }
                case 0x01 -> { addRoot(id(need(p, 2L * is, end, "a JNI global")), 1, -1, -1); p += 2L * is; }
                case 0x02, 0x03 -> {
                    need(p, is + 8, end, "a root in a frame");
                    addRoot(id(p), t, u4(p + is), u4(p + is + 4));
                    p += is + 8;
                }
                case 0x04, 0x06 -> {
                    need(p, is + 4, end, "a root of a thread");
                    addRoot(id(p), t, u4(p + is), -1);
                    p += is + 4;
                }
                case 0x05, 0x07 -> { addRoot(id(need(p, is, end, "a root")), t, -1, -1); p += is; }
                case 0x08 -> {
                    need(p, is + 8, end, "a thread object");
                    long obj = id(p);
                    int serial = u4(p + is);
                    addRoot(obj, 8, serial, -1);
                    threadObjOfSerial.put(serial, obj);
                    traceOfThread.put(serial, u4(p + is + 4));
                    p += is + 8;
                }
                case 0x20 -> p = classDump(p, end);
                case 0x21 -> {
                    need(p, 2L * is + 8, end, "an instance");
                    long fieldBytes = unsigned4(p + 2L * is + 4);
                    need(p, 2L * is + 8 + fieldBytes, end, "an instance's fields");
                    addObject(id(p), p, INSTANCE, (int) Math.min(fieldBytes, Integer.MAX_VALUE));
                    p += 2L * is + 8 + fieldBytes;
                }
                case 0x22 -> {
                    need(p, 2L * is + 8, end, "an object array");
                    int len = arrayLength(p + is + 4);
                    need(p, 2L * is + 8 + (long) len * is, end, "an object array's elements");
                    addObject(id(p), p, OBJECT_ARRAY, len);
                    p += 2L * is + 8 + (long) len * is;
                }
                case 0x23 -> {
                    need(p, is + 9, end, "a primitive array");
                    int len = arrayLength(p + is + 4);
                    long bytes = (long) len * typeSize(u1(p + is + 8));
                    need(p, is + 9 + bytes, end, "a primitive array's elements");
                    addObject(id(p), p, PRIMITIVE_ARRAY, len);
                    p += is + 9 + bytes;
                }
                default -> throw new Malformed("sub-record " + t + " at offset " + (p - 1));
            }
        }
    }

    private long classDump(long p, long end) {
        int is = idSize;
        long start = p;
        need(p, 7L * is + 8 + 2, end, "a class");
        long id = id(p);
        p += is + 4;
        long superId = id(p);
        p += is;
        long loaderId = id(p);
        p += 2L * is; // and the signers
        long domainId = id(p);
        p += is;
        p += 2L * is + 4;
        int constants = u2(p);
        p += 2;
        for (int i = 0; i < constants; ++i) {
            need(p, 3, end, "a class's constant");
            int type = u1(p + 2);
            p = need(p, 3L + typeSize(type), end, "a class's constant") + 3 + typeSize(type);
        }
        int statics = u2(need(p, 2, end, "a class's statics"));
        p += 2;
        var staticValues = new long[statics];
        var staticNames = new long[statics];
        int references = 0;
        for (int i = 0; i < statics; ++i) {
            need(p, is + 1, end, "a class's static");
            long name = id(p);
            int type = u1(p + is);
            need(p, is + 1L + typeSize(type), end, "a class's static");
            if (type == OBJECT_TYPE) {
                staticValues[references] = id(p + is + 1);
                staticNames[references] = name;
                ++references;
            }
            p += is + 1 + typeSize(type);
        }
        int fields = u2(need(p, 2, end, "a class's fields"));
        p += 2;
        need(p, (long) fields * (is + 1), end, "a class's fields");
        var fieldTypes = new int[fields];
        var fieldNames = new long[fields];
        for (int i = 0; i < fields; ++i) {
            fieldNames[i] = id(p);
            fieldTypes[i] = u1(p + is);
            typeSize(fieldTypes[i]);
            p += is + 1;
        }
        rawClasses.add(new RawClass(id, superId, loaderId, domainId, Arrays.copyOf(staticValues, references),
                Arrays.copyOf(staticNames, references), fieldTypes, fieldNames));
        addObject(id, start, CLASS, 0);
        return p;
    }

    private int code(String label) {
        return codeByLabel.computeIfAbsent(label, l -> {
            codeLabels.add(l);
            return codeLabels.size() - 1;
        });
    }

    /**
     * The class {@code raw}, named {@code name}, with its instances' layout, its superclasses' fields after its own,
     * which {@code rawById} finds by their identifiers.
     */
    private Cls layout(RawClass raw, String name, int index, Map<Long, RawClass> rawById) {
        var types = new IntBuf(16);
        var codes = new IntBuf(16);
        var fields = new HashMap<String, FieldLayout>();
        int off = 0;
        long jvm = 12;
        int depth = 0;
        // the class itself, then each superclass the dump has
        RawClass k = raw;
        do {
            if (++depth > rawClasses.size()) {
                throw new Malformed("a superclass cycle at class " + name);
            }
            String owner = className(classNameIdByObj.get(k.id()));
            for (int i = 0; i < k.fieldTypes().length; ++i) {
                int type = k.fieldTypes()[i];
                String field = utf8.getOrDefault(k.fieldNames()[i], "?");
                types.add(type);
                codes.add(type == OBJECT_TYPE ? code(owner + "." + field) : -1);
                fields.putIfAbsent(field, new FieldLayout(off, type));
                off += typeSize(type);
                jvm += jvmTypeSize(type);
            }
            k = rawById.get(k.superId());
        } while (k != null);
        boolean container = name.startsWith("java.util.") || name.startsWith("java.lang.ref.") || name.endsWith("[]");
        return new Cls(raw.id(), raw.superId(), raw.loaderId(), raw.domainId(), name, index, raw.staticValues(),
                raw.staticNames(), types.toArray(), codes.toArray(), Map.copyOf(fields), align8(jvm), container);
    }

    /**
     * {@code c} and its superclasses, up the chain; fails on a cycle.
     */
    private List<Cls> superclasses(Cls c) {
        var chain = new ArrayList<Cls>();
        for (Cls k = c; k != null; k = classById.get(k.superId())) {
            if (chain.size() > classes.size()) {
                throw new Malformed("a superclass cycle at class " + c.name());
            }
            chain.add(k);
        }
        return chain;
    }

    // ----- graph --------------------------------------------------------------------------------

    private void buildGraph() {
        var to = new IntBuf(count * 3);
        var fields = new IntBuf(count * 3);
        edgeStart = new int[count + 1];
        int is = idSize;
        for (int i = 0; i < count; ++i) {
            edgeStart[i] = to.size();
            long off = offsets[i];
            switch (kinds[i]) {
                case INSTANCE -> {
                    var c = classes.get(classIndexes[i]);
                    long pos = off + 2L * is + 8;
                    long end = pos + lengths[i];
                    for (int f = 0; f < c.layoutTypes().length; ++f) {
                        int type = c.layoutTypes()[f];
                        if (pos + typeSize(type) > end) {
                            throw new Malformed("an instance of " + c.name() + " at offset " + off + " shorter than its class's fields");
                        }
                        if (type == OBJECT_TYPE) {
                            long v = id(pos);
                            int j = v == 0 ? -1 : index.get(v);
                            if (j >= 0) {
                                to.add(j);
                                fields.add(c.layoutCodes()[f]);
                            }
                        }
                        pos += typeSize(type);
                    }
                }
                case OBJECT_ARRAY -> {
                    int code = code((classIndexes[i] < 0 ? "?[]" : classes.get(classIndexes[i]).name()) + "[*]");
                    long data = off + 2L * is + 8;
                    for (int k = 0; k < lengths[i]; ++k) {
                        long v = id(data + (long) k * is);
                        int j = v == 0 ? -1 : index.get(v);
                        if (j >= 0) {
                            to.add(j);
                            fields.add(code);
                        }
                    }
                }
                case CLASS -> {
                    var c = classById.get(ids[i]);
                    for (int k = 0; k < c.staticValues().length; ++k) {
                        int j = index.get(c.staticValues()[k]);
                        if (j >= 0) {
                            to.add(j);
                            fields.add(code("static " + c.name() + "." + utf8.getOrDefault(c.staticNames()[k], "?")));
                        }
                    }
                    for (long v : new long[] {c.loaderId(), c.domainId()}) {
                        int j = v == 0 ? -1 : index.get(v);
                        if (j >= 0) {
                            to.add(j);
                            fields.add(code("<class loader or protection domain>"));
                        }
                    }
                }
                default -> { }
            }
        }
        edgeStart[count] = to.size();
        edgeTo = to.toArray();
        edgeCode = fields.toArray();
        predStart = new int[count + 1];
        for (int t : edgeTo) {
            predStart[t + 1]++;
        }
        for (int i = 0; i < count; ++i) {
            predStart[i + 1] += predStart[i];
        }
        predFrom = new int[edgeTo.length];
        predCode = new int[edgeTo.length];
        int[] cur = Arrays.copyOf(predStart, count);
        for (int i = 0; i < count; ++i) {
            for (int e = edgeStart[i]; e < edgeStart[i + 1]; ++e) {
                int t = edgeTo[e];
                int at = cur[t]++;
                predFrom[at] = i;
                predCode[at] = edgeCode[e];
            }
        }
        // roots: the dump's, and every class object
        isRoot = new boolean[count];
        rootLabelOf = new String[count];
        var succ = new IntBuf(rootCount + classes.size());
        for (int r = 0; r < rootCount; ++r) {
            int j = index.get(rootIds[r]);
            if (j >= 0 && !isRoot[j]) {
                isRoot[j] = true;
                rootLabelOf[j] = rootLabel(r);
                succ.add(j);
            }
        }
        for (var c : classes) {
            int j = index.get(c.id());
            if (j >= 0 && !isRoot[j]) {
                isRoot[j] = true;
                rootLabelOf[j] = ROOT_KINDS[CLASS_ROOT];
                succ.add(j);
            }
        }
        rootSuccessors = succ.toArray();
    }

    private String rootLabel(int r) {
        int kind = rootKinds[r];
        String s = ROOT_KINDS[kind];
        if (kind == JNI_LOCAL_ROOT || kind == FRAME_ROOT) {
            int serial = rootThreads[r];
            Integer trace = traceOfThread.get(serial);
            long[] f = trace == null ? null : traces.get(trace);
            int depth = rootFrames[r];
            FrameRecord frame = f != null && depth >= 0 && depth < f.length ? frames.get(f[depth]) : null;
            String method = "?";
            if (frame != null) {
                String owner = className(classNameIdBySerial.get(frame.classSerial()));
                method = shortName(owner) + "." + utf8.getOrDefault(frame.methodNameId(), "?");
            }
            s += " " + threadName(serial) + " #" + rootFrames[r] + " " + method;
        }
        return s;
    }

    private String threadName(int serial) {
        Long obj = threadObjOfSerial.get(serial);
        int t = obj == null ? -1 : index.get(obj);
        int name = t < 0 ? -1 : refField(t, THREAD_NAME);
        String s = name >= 0 ? stringValue(name) : null;
        return s == null ? "thread" + serial : "'" + s + "'";
    }

    // ----- dominators ---------------------------------------------------------------------------

    /**
     * Leave out of the dominator tree the references of the instances of the {@code detached} classes, and the fields
     * of {@code java.lang.ref.Reference}.
     */
    private void detach(Set<String> detached) {
        cutFrom = new boolean[count];
        for (int i = 0; i < count; ++i) {
            cutFrom[i] = kinds[i] == INSTANCE && detached.contains(classes.get(classIndexes[i]).name());
        }
        cutCode = new boolean[codeLabels.size()];
        for (int code = 0; code < cutCode.length; ++code) {
            cutCode[code] = codeLabels.get(code).startsWith("java.lang.ref.Reference.");
        }
    }

    /**
     * Whether the dominator tree follows the reference {@code e}, of the object {@code from}.
     */
    private boolean follows(int from, int e) {
        return !cutFrom[from] && !cutCode[edgeCode[e]];
    }

    private void dominators() {
        int total = count + 1;
        int superRoot = count;
        dfsNumber = new int[total];
        Arrays.fill(dfsNumber, -1);
        nodeAt = new int[total];
        int[] parent = new int[total];
        int[] stackNode = new int[total];
        int[] stackEdge = new int[total];
        int sp = 0;
        int numbered = 0;
        dfsNumber[superRoot] = numbered;
        nodeAt[numbered] = superRoot;
        parent[numbered] = -1;
        ++numbered;
        stackNode[sp] = superRoot;
        stackEdge[sp] = 0;
        ++sp;
        while (sp > 0) {
            int v = stackNode[sp - 1];
            int e = stackEdge[sp - 1];
            int lim = v == superRoot ? rootSuccessors.length : edgeStart[v + 1] - edgeStart[v];
            if (e < lim) {
                stackEdge[sp - 1] = e + 1;
                if (v != superRoot && !follows(v, edgeStart[v] + e)) {
                    continue;
                }
                int w = v == superRoot ? rootSuccessors[e] : edgeTo[edgeStart[v] + e];
                if (dfsNumber[w] < 0) {
                    dfsNumber[w] = numbered;
                    nodeAt[numbered] = w;
                    parent[numbered] = dfsNumber[v];
                    ++numbered;
                    stackNode[sp] = w;
                    stackEdge[sp] = 0;
                    ++sp;
                }
            } else {
                --sp;
            }
        }
        reached = numbered;
        int[] semi = new int[numbered];
        int[] dominators = new int[numbered];
        int[] ancestor = new int[numbered];
        int[] label = new int[numbered];
        int[] bucketHead = new int[numbered];
        int[] bucketNext = new int[numbered];
        int[] evalStack = new int[numbered];
        for (int i = 0; i < numbered; ++i) {
            semi[i] = i;
            label[i] = i;
            ancestor[i] = -1;
            bucketHead[i] = -1;
        }
        for (int w = numbered - 1; w >= 1; --w) {
            int node = nodeAt[w];
            if (isRoot[node]) {
                // the super root, number 0
                semi[w] = 0;
            }
            for (int e = predStart[node]; e < predStart[node + 1]; ++e) {
                int v = dfsNumber[predFrom[e]];
                if (v < 0 || cutFrom[predFrom[e]] || cutCode[predCode[e]]) {
                    continue;
                }
                int u = eval(v, ancestor, label, semi, evalStack);
                if (semi[u] < semi[w]) {
                    semi[w] = semi[u];
                }
            }
            bucketNext[w] = bucketHead[semi[w]];
            bucketHead[semi[w]] = w;
            int pw = parent[w];
            ancestor[w] = pw;
            for (int v = bucketHead[pw]; v >= 0; v = bucketNext[v]) {
                int u = eval(v, ancestor, label, semi, evalStack);
                dominators[v] = semi[u] < semi[v] ? u : pw;
            }
            bucketHead[pw] = -1;
        }
        for (int w = 1; w < numbered; ++w) {
            if (dominators[w] != semi[w]) {
                dominators[w] = dominators[dominators[w]];
            }
        }
        dominators[0] = -1;
        idom = dominators;
        retainedAt = new long[numbered];
        for (int i = 0; i < numbered; ++i) {
            int node = nodeAt[i];
            retainedAt[i] = node == superRoot ? 0 : sizes[node];
        }
        for (int i = numbered - 1; i >= 1; --i) {
            retainedAt[dominators[i]] += retainedAt[i];
        }
        childStart = new int[numbered + 1];
        for (int i = 1; i < numbered; ++i) {
            childStart[dominators[i] + 1]++;
        }
        for (int i = 0; i < numbered; ++i) {
            childStart[i + 1] += childStart[i];
        }
        childList = new int[Math.max(0, numbered - 1)];
        int[] cur = Arrays.copyOf(childStart, numbered);
        for (int i = 1; i < numbered; ++i) {
            childList[cur[dominators[i]]++] = i;
        }
    }

    private static int eval(int v, int[] ancestor, int[] label, int[] semi, int[] stack) {
        if (ancestor[v] < 0) {
            return v;
        }
        int sp = 0;
        int x = v;
        while (ancestor[ancestor[x]] >= 0) {
            stack[sp++] = x;
            x = ancestor[x];
        }
        while (sp > 0) {
            x = stack[--sp];
            int a = ancestor[x];
            if (semi[label[a]] < semi[label[x]]) {
                label[x] = label[a];
            }
            ancestor[x] = ancestor[a];
        }
        return label[v];
    }

    /**
     * Where the fields of instance {@code i}, or the elements of object array {@code i},
     * start in the dump.
     */
    private long objectData(int i) {
        return offsets[i] + 2L * idSize + 8;
    }

    /**
     * Where the elements of primitive array {@code i} start in the dump.
     */
    private long arrayData(int i) {
        return offsets[i] + idSize + 9;
    }

    private byte[] bytes(int i, int max) {
        int len = Math.min(lengths[i], max);
        byte[] b = new byte[len];
        MemorySegment.copy(segment, BYTE, arrayData(i), b, 0, len);
        return b;
    }

    // ----- small collections --------------------------------------------------------------------

    /**
     * A growing array of ints.
     */
    static final class IntBuf {
        private int[] values;
        private int size;

        IntBuf(int capacity) {
            values = new int[Math.max(16, capacity)];
        }

        void add(int v) {
            if (size == values.length) {
                values = Arrays.copyOf(values, size * 2);
            }
            values[size++] = v;
        }

        boolean isEmpty() {
            return size == 0;
        }

        /**
         * The last value added, which it removes.
         */
        int pop() {
            return values[--size];
        }

        int size() {
            return size;
        }

        int[] toArray() {
            return Arrays.copyOf(values, size);
        }
    }

    /**
     * A map from object ids to object indexes, by open addressing.
     */
    private static final class LongIntMap {
        private final long[] keys;
        private final int[] values;
        private final int mask;

        LongIntMap(int expected) {
            int cap = Integer.highestOneBit(Math.max(16, expected * 2)) << 1;
            keys = new long[cap];
            values = new int[cap];
            mask = cap - 1;
        }

        private static int mix(long k) {
            k *= 0x9E3779B97F4A7C15L;
            return (int) (k >>> 32) ^ (int) k;
        }

        void put(long k, int v) {
            int h = mix(k) & mask;
            while (keys[h] != 0 && keys[h] != k) {
                h = (h + 1) & mask;
            }
            keys[h] = k;
            values[h] = v;
        }

        int get(long k) {
            int h = mix(k) & mask;
            while (keys[h] != 0) {
                if (keys[h] == k) {
                    return values[h];
                }
                h = (h + 1) & mask;
            }
            return -1;
        }
    }

    /**
     * A class as its dump record has it, before the classes are named and laid out.
     */
    private record RawClass(long id, long superId, long loaderId, long domainId, long[] staticValues,
                            long[] staticNames, int[] fieldTypes, long[] fieldNames) {}

    /**
     * A class of the dump: its identity and superclass, its index in {@link #classes}, its references in statics, and
     * its instances' layout, its own fields first: the type and field code of each, each field's offset and type by
     * name, and the instances' size.
     */
    private record Cls(long id, long superId, long loaderId, long domainId, String name, int index, long[] staticValues,
                       long[] staticNames, int[] layoutTypes, int[] layoutCodes, Map<String, FieldLayout> fields,
                       int size, boolean container) {}

    /**
     * Where a field is in its instances' record, from their first field's offset,
     * and its HPROF basic type.
     */
    private record FieldLayout(int offset, int type) {}

    /**
     * A stack frame as its dump record has it: the identifier of its method's name
     * and its class's serial number.
     */
    private record FrameRecord(long methodNameId, int classSerial) {}
}
