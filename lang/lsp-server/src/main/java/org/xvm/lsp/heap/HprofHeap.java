package org.xvm.lsp.heap;

import java.io.IOException;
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

/**
 * A HotSpot heap dump (HPROF 1.0.2), read into arrays: its objects, the references between them by field, its GC
 * roots, and the dominator tree (Lengauer-Tarjan) with each object's retained size. Shallow sizes are those of a 64-bit
 * HotSpot with compressed references and class pointers: a 12-byte header, the fields at their sizes, 8-byte alignment;
 * an array's header is 16 bytes. Every class object is a GC root, as its statics are.
 *
 * <p>The dump is mapped, not read onto the heap; the arrays take about 150 bytes for each object of the dump, which is
 * why the server runs its analysis in a JVM of its own ({@link HprofAnalyzer}).
 */
final class HprofHeap
        implements AutoCloseable {
    static final ValueLayout.OfLong  LONG  = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
    static final ValueLayout.OfInt   INT   = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
    static final ValueLayout.OfShort SHORT = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
    static final ValueLayout.OfByte  BYTE  = ValueLayout.JAVA_BYTE;

    static final byte INST = 0, OARR = 1, PARR = 2, CLASS = 3;

    /** The HPROF type of a byte, as a primitive array's element type. */
    static final int BYTE_TYPE = 8;
    static final String[] ROOT_KINDS = {"unknown", "JNI global", "JNI local", "Java frame", "native stack",
            "sticky class", "thread block", "monitor used", "thread object", "class (all classes as roots)"};

    private final Arena          arena;
    private final FileChannel    channel;
    final MemorySegment seg;
    int idSize;

    final HashMap<Long, String>     utf8               = new HashMap<>();
    final HashMap<Long, Long>       classNameIdByObj   = new HashMap<>();
    final HashMap<Integer, Long>    classNameIdBySer   = new HashMap<>();
    final HashMap<Long, long[]>     frames             = new HashMap<>();
    final HashMap<Integer, long[]>  traces             = new HashMap<>();
    final HashMap<Integer, Integer> traceOfThread      = new HashMap<>();
    final HashMap<Integer, Long>    threadObjOfSerial  = new HashMap<>();

    /** A class of the dump: its identity, its superclass, its fields and statics, and its instances' layout. */
    static final class Cls {
        long id, superId, loaderId, pdId;
        String name;
        int idx;
        int[] ftypes;
        long[] fnames;
        long[] staticVals;
        long[] staticNames;
        int[] lt, lcode;
        int jvmSize;
        Map<String, int[]> field;
        boolean xvm;
        boolean container;
    }

    final List<Cls>          classes  = new ArrayList<>();
    final HashMap<Long, Cls> classById = new HashMap<>();

    long[] oid  = new long[1 << 20];
    long[] ooff = new long[1 << 20];
    byte[] okind = new byte[1 << 20];
    int[]  ocls;
    int[]  olen = new int[1 << 20];
    int[]  osize;
    int    n;
    LongIntMap index;

    long[] rootIds    = new long[1024];
    int[]  rootKind   = new int[1024];
    int[]  rootThread = new int[1024];
    int[]  rootFrame  = new int[1024];
    int    nRoots;

    // graph
    int[] edgeStart;
    int[] edgeTo;
    int[] edgeCode;
    int[] predStart;
    int[] predFrom;
    int[] predCode;
    final List<String> codeLabels = new ArrayList<>();
    final HashMap<String, Integer> codeByLabel = new HashMap<>();
    boolean[] isRoot;
    String[] rootLabelOf;
    int[] superSucc;

    // the references that the dominator tree leaves out: those of these objects, and those of these field codes
    boolean[] cutFrom;
    boolean[] cutCode;

    // dominators, in DFS-number space; node n is the super root
    int[] dfn;
    int[] vtx;
    int[] idomD;
    long[] retD;
    int reach;
    int[] childStart;
    int[] childList;

    private HprofHeap(Arena arena, FileChannel channel, MemorySegment seg) {
        this.arena   = arena;
        this.channel = channel;
        this.seg     = seg;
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

    // ------------------------------------------------------------------ parsing

    long id(long off) {
        return idSize == 8 ? seg.get(LONG, off) : seg.get(INT, off) & 0xffffffffL;
    }

    int u4(long off) {
        return seg.get(INT, off);
    }

    int u2(long off) {
        return seg.get(SHORT, off) & 0xffff;
    }

    int u1(long off) {
        return seg.get(BYTE, off) & 0xff;
    }

    int tsize(int t) {
        return switch (t) {
            case 2 -> idSize;
            case 4, 8 -> 1;
            case 5, 9 -> 2;
            case 6, 10 -> 4;
            case 7, 11 -> 8;
            default -> throw new IllegalStateException("type " + t);
        };
    }

    static int jvmTsize(int t) {
        return switch (t) {
            case 2 -> 4;
            case 4, 8 -> 1;
            case 5, 9 -> 2;
            case 6, 10 -> 4;
            case 7, 11 -> 8;
            default -> throw new IllegalStateException("type " + t);
        };
    }

    static final String[] PRIM = {"", "", "", "", "boolean[]", "char[]", "float[]", "double[]", "byte[]", "short[]",
            "int[]", "long[]"};

    static int align8(long v) {
        return (int) ((v + 7) & ~7L);
    }

    void parse() {
        long p = 0;
        while (seg.get(BYTE, p) != 0) {
            ++p;
        }
        ++p;
        idSize = u4(p);
        p += 12;
        long size = seg.byteSize();
        while (p < size) {
            int tag = u1(p);
            long len = u4(p + 5) & 0xffffffffL;
            long body = p + 9;
            switch (tag) {
                case 0x01 -> {
                    byte[] b = new byte[(int) (len - idSize)];
                    MemorySegment.copy(seg, BYTE, body + idSize, b, 0, b.length);
                    utf8.put(id(body), new String(b, StandardCharsets.UTF_8));
                }
                case 0x02 -> {
                    int serial = u4(body);
                    long obj = id(body + 4);
                    long nameId = id(body + 8 + idSize);
                    classNameIdByObj.put(obj, nameId);
                    classNameIdBySer.put(serial, nameId);
                }
                case 0x04 -> frames.put(id(body), new long[] {id(body + idSize), u4(body + 4L * idSize)});
                case 0x05 -> {
                    int serial = u4(body);
                    int nf = u4(body + 8);
                    long[] f = new long[nf];
                    for (int i = 0; i < nf; ++i) {
                        f[i] = id(body + 12 + (long) i * idSize);
                    }
                    traces.put(serial, f);
                }
                case 0x0C, 0x1C -> heap(body, body + len);
                default -> { }
            }
            p = body + len;
        }
        ocls = new int[n];
        osize = new int[n];
        for (var c : classes) {
            c.name = className(classNameIdByObj.get(c.id));
        }
        for (var c : classes) {
            layout(c);
        }
        for (int i = 0; i < n; ++i) {
            long off = ooff[i];
            switch (okind[i]) {
                case INST -> {
                    var c = classById.get(id(off + idSize + 4));
                    ocls[i] = c.idx;
                    osize[i] = c.jvmSize;
                }
                case OARR -> {
                    var c = classById.get(id(off + idSize + 8));
                    ocls[i] = c == null ? -1 : c.idx;
                    osize[i] = align8(16 + 4L * olen[i]);
                }
                case PARR -> {
                    int t = u1(off + idSize + 8);
                    ocls[i] = t;
                    osize[i] = align8(16 + (long) jvmTsize(t) * olen[i]);
                }
                case CLASS -> osize[i] = 112;
                default -> throw new IllegalStateException();
            }
        }
        index = new LongIntMap(n);
        for (int i = 0; i < n; ++i) {
            index.put(oid[i], i);
        }
    }

    String className(Long nameId) {
        String s = nameId == null ? "?" : utf8.getOrDefault(nameId, "?");
        s = s.replace('/', '.');
        if (s.startsWith("[")) {
            int dims = 0;
            while (s.charAt(dims) == '[') {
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

    void addObj(long id, long off, byte kind, int len) {
        if (n == oid.length) {
            int cap = n * 2;
            oid = Arrays.copyOf(oid, cap);
            ooff = Arrays.copyOf(ooff, cap);
            okind = Arrays.copyOf(okind, cap);
            olen = Arrays.copyOf(olen, cap);
        }
        oid[n] = id;
        ooff[n] = off;
        okind[n] = kind;
        olen[n] = len;
        ++n;
    }

    void addRoot(long id, int kind, int thread, int frame) {
        if (nRoots == rootIds.length) {
            int cap = nRoots * 2;
            rootIds = Arrays.copyOf(rootIds, cap);
            rootKind = Arrays.copyOf(rootKind, cap);
            rootThread = Arrays.copyOf(rootThread, cap);
            rootFrame = Arrays.copyOf(rootFrame, cap);
        }
        rootIds[nRoots] = id;
        rootKind[nRoots] = kind;
        rootThread[nRoots] = thread;
        rootFrame[nRoots] = frame;
        ++nRoots;
    }

    void heap(long p, long end) {
        int is = idSize;
        while (p < end) {
            int t = u1(p++);
            switch (t) {
                case 0xFF -> { addRoot(id(p), 0, -1, -1); p += is; }
                case 0x01 -> { addRoot(id(p), 1, -1, -1); p += 2L * is; }
                case 0x02 -> { addRoot(id(p), 2, u4(p + is), u4(p + is + 4)); p += is + 8; }
                case 0x03 -> { addRoot(id(p), 3, u4(p + is), u4(p + is + 4)); p += is + 8; }
                case 0x04 -> { addRoot(id(p), 4, u4(p + is), -1); p += is + 4; }
                case 0x05 -> { addRoot(id(p), 5, -1, -1); p += is; }
                case 0x06 -> { addRoot(id(p), 6, u4(p + is), -1); p += is + 4; }
                case 0x07 -> { addRoot(id(p), 7, -1, -1); p += is; }
                case 0x08 -> {
                    long obj = id(p);
                    int ts = u4(p + is);
                    int ss = u4(p + is + 4);
                    addRoot(obj, 8, ts, -1);
                    threadObjOfSerial.put(ts, obj);
                    traceOfThread.put(ts, ss);
                    p += is + 8;
                }
                case 0x20 -> p = classDump(p);
                case 0x21 -> {
                    int nb = u4(p + 2L * is + 4);
                    addObj(id(p), p, INST, nb);
                    p += 2L * is + 8 + (nb & 0xffffffffL);
                }
                case 0x22 -> {
                    int len = u4(p + is + 4);
                    addObj(id(p), p, OARR, len);
                    p += 2L * is + 8 + (long) len * is;
                }
                case 0x23 -> {
                    int len = u4(p + is + 4);
                    int ty = u1(p + is + 8);
                    addObj(id(p), p, PARR, len);
                    p += is + 9 + (long) len * tsize(ty);
                }
                default -> throw new IllegalStateException("subtag " + t + " at " + (p - 1));
            }
        }
    }

    long classDump(long p) {
        int is = idSize;
        var c = new Cls();
        c.id = id(p);
        long start = p;
        p += is + 4;
        c.superId = id(p);
        p += is;
        c.loaderId = id(p);
        p += is;
        p += is; // signers
        c.pdId = id(p);
        p += is;
        p += 2L * is + 4;
        int ncp = u2(p);
        p += 2;
        for (int i = 0; i < ncp; ++i) {
            int ty = u1(p + 2);
            p += 3 + tsize(ty);
        }
        int nst = u2(p);
        p += 2;
        var sv = new long[nst];
        var sn = new long[nst];
        int k = 0;
        for (int i = 0; i < nst; ++i) {
            long nm = id(p);
            int ty = u1(p + is);
            if (ty == 2) {
                sv[k] = id(p + is + 1);
                sn[k] = nm;
                ++k;
            }
            p += is + 1 + tsize(ty);
        }
        c.staticVals = Arrays.copyOf(sv, k);
        c.staticNames = Arrays.copyOf(sn, k);
        int nf = u2(p);
        p += 2;
        c.ftypes = new int[nf];
        c.fnames = new long[nf];
        for (int i = 0; i < nf; ++i) {
            c.fnames[i] = id(p);
            c.ftypes[i] = u1(p + is);
            p += is + 1;
        }
        c.idx = classes.size();
        classes.add(c);
        classById.put(c.id, c);
        addObj(c.id, start, CLASS, 0);
        return p;
    }

    int code(String label) {
        return codeByLabel.computeIfAbsent(label, l -> {
            codeLabels.add(l);
            return codeLabels.size() - 1;
        });
    }

    void layout(Cls c) {
        var types = new ArrayList<Integer>();
        var codes = new ArrayList<Integer>();
        var field = new HashMap<String, int[]>();
        int off = 0;
        long jvm = 12;
        for (Cls k = c; k != null; k = classById.get(k.superId)) {
            for (int i = 0; i < k.ftypes.length; ++i) {
                int ty = k.ftypes[i];
                String fname = utf8.getOrDefault(k.fnames[i], "?");
                types.add(ty);
                codes.add(ty == 2 ? code(k.name + "." + fname) : -1);
                field.putIfAbsent(fname, new int[] {off, ty});
                off += tsize(ty);
                jvm += jvmTsize(ty);
            }
        }
        c.lt = types.stream().mapToInt(Integer::intValue).toArray();
        c.lcode = codes.stream().mapToInt(Integer::intValue).toArray();
        c.field = field;
        c.jvmSize = align8(jvm);
        c.xvm = c.name.startsWith("org.xvm.");
        c.container = c.name.startsWith("java.util.") || c.name.startsWith("java.lang.ref.")
                || c.name.endsWith("[]");
    }

    // ------------------------------------------------------------------ graph

    void buildGraph() {
        var to = new IntBuf(n * 3);
        var cd = new IntBuf(n * 3);
        edgeStart = new int[n + 1];
        int is = idSize;
        for (int i = 0; i < n; ++i) {
            edgeStart[i] = to.size;
            long off = ooff[i];
            switch (okind[i]) {
                case INST -> {
                    var c = classes.get(ocls[i]);
                    long data = off + 2L * is + 8;
                    long pos = data;
                    for (int f = 0; f < c.lt.length; ++f) {
                        int ty = c.lt[f];
                        if (ty == 2) {
                            long v = id(pos);
                            if (v != 0) {
                                int j = index.get(v);
                                if (j >= 0) {
                                    to.add(j);
                                    cd.add(c.lcode[f]);
                                }
                            }
                        }
                        pos += tsize(ty);
                    }
                }
                case OARR -> {
                    int code = code((ocls[i] < 0 ? "?[]" : classes.get(ocls[i]).name) + "[*]");
                    long data = off + 2L * is + 8;
                    for (int k = 0; k < olen[i]; ++k) {
                        long v = id(data + (long) k * is);
                        if (v != 0) {
                            int j = index.get(v);
                            if (j >= 0) {
                                to.add(j);
                                cd.add(code);
                            }
                        }
                    }
                }
                case CLASS -> {
                    var c = classById.get(oid[i]);
                    for (int k = 0; k < c.staticVals.length; ++k) {
                        int j = index.get(c.staticVals[k]);
                        if (j >= 0) {
                            to.add(j);
                            cd.add(code("static " + c.name + "." + utf8.getOrDefault(c.staticNames[k], "?")));
                        }
                    }
                    for (long v : new long[] {c.loaderId, c.pdId}) {
                        int j = v == 0 ? -1 : index.get(v);
                        if (j >= 0) {
                            to.add(j);
                            cd.add(code("<class loader or protection domain>"));
                        }
                    }
                }
                default -> { }
            }
        }
        edgeStart[n] = to.size;
        edgeTo = to.toArray();
        edgeCode = cd.toArray();
        predStart = new int[n + 1];
        for (int t : edgeTo) {
            predStart[t + 1]++;
        }
        for (int i = 0; i < n; ++i) {
            predStart[i + 1] += predStart[i];
        }
        predFrom = new int[edgeTo.length];
        predCode = new int[edgeTo.length];
        int[] cur = Arrays.copyOf(predStart, n);
        for (int i = 0; i < n; ++i) {
            for (int e = edgeStart[i]; e < edgeStart[i + 1]; ++e) {
                int t = edgeTo[e];
                int at = cur[t]++;
                predFrom[at] = i;
                predCode[at] = edgeCode[e];
            }
        }
        // roots: the dump's, and every class object
        isRoot = new boolean[n];
        rootLabelOf = new String[n];
        var succ = new IntBuf(nRoots + classes.size());
        for (int r = 0; r < nRoots; ++r) {
            int j = index.get(rootIds[r]);
            if (j >= 0 && !isRoot[j]) {
                isRoot[j] = true;
                rootLabelOf[j] = rootLabel(r);
                succ.add(j);
            }
        }
        for (var c : classes) {
            int j = index.get(c.id);
            if (j >= 0 && !isRoot[j]) {
                isRoot[j] = true;
                rootLabelOf[j] = ROOT_KINDS[9];
                succ.add(j);
            }
        }
        superSucc = succ.toArray();
    }

    String rootLabel(int r) {
        int kind = rootKind[r];
        String s = ROOT_KINDS[kind];
        if (kind == 2 || kind == 3) {
            int ts = rootThread[r];
            String thread = threadName(ts);
            Integer trace = traceOfThread.get(ts);
            String method = "?";
            if (trace != null && traces.containsKey(trace)) {
                long[] f = traces.get(trace);
                int depth = rootFrame[r];
                if (depth >= 0 && depth < f.length && frames.containsKey(f[depth])) {
                    long[] fr = frames.get(f[depth]);
                    String cn = className(classNameIdBySer.get((int) fr[1]));
                    method = shortName(cn) + "." + utf8.getOrDefault(fr[0], "?");
                }
            }
            s += " " + thread + " #" + rootFrame[r] + " " + method;
        }
        return s;
    }

    String threadName(int serial) {
        Long obj = threadObjOfSerial.get(serial);
        if (obj == null) {
            return "thread" + serial;
        }
        int t = index.get(obj);
        if (t < 0) {
            return "thread" + serial;
        }
        int nm = refField(t, "name");
        String s = nm >= 0 ? stringValue(nm) : null;
        return s == null ? "thread" + serial : "'" + s + "'";
    }

    // ------------------------------------------------------------------ dominators

    /**
     * Leave out of the dominator tree the references of the instances of the {@code detached} classes, and the fields
     * of {@code java.lang.ref.Reference}.
     */
    void detach(Set<String> detached) {
        cutFrom = new boolean[n];
        for (int i = 0; i < n; ++i) {
            cutFrom[i] = okind[i] == INST && detached.contains(classes.get(ocls[i]).name);
        }
        cutCode = new boolean[codeLabels.size()];
        for (int code = 0; code < cutCode.length; ++code) {
            cutCode[code] = codeLabels.get(code).startsWith("java.lang.ref.Reference.");
        }
    }

    /** Whether the dominator tree follows the reference {@code e}, of the object {@code from}. */
    private boolean follows(int from, int e) {
        return !cutFrom[from] && !cutCode[edgeCode[e]];
    }

    void dominators() {
        int total = n + 1;
        int sr = n;
        dfn = new int[total];
        Arrays.fill(dfn, -1);
        vtx = new int[total];
        int[] parent = new int[total];
        int[] stackNode = new int[total];
        int[] stackEdge = new int[total];
        int sp = 0;
        int count = 0;
        dfn[sr] = count;
        vtx[count] = sr;
        parent[count] = -1;
        ++count;
        stackNode[sp] = sr;
        stackEdge[sp] = 0;
        ++sp;
        while (sp > 0) {
            int v = stackNode[sp - 1];
            int e = stackEdge[sp - 1];
            int lim = v == sr ? superSucc.length : edgeStart[v + 1] - edgeStart[v];
            if (e < lim) {
                stackEdge[sp - 1] = e + 1;
                if (v != sr && !follows(v, edgeStart[v] + e)) {
                    continue;
                }
                int w = v == sr ? superSucc[e] : edgeTo[edgeStart[v] + e];
                if (dfn[w] < 0) {
                    dfn[w] = count;
                    vtx[count] = w;
                    parent[count] = dfn[v];
                    ++count;
                    stackNode[sp] = w;
                    stackEdge[sp] = 0;
                    ++sp;
                }
            } else {
                --sp;
            }
        }
        reach = count;
        int[] semi = new int[count];
        int[] idom = new int[count];
        int[] ancestor = new int[count];
        int[] label = new int[count];
        int[] bucketHead = new int[count];
        int[] bucketNext = new int[count];
        int[] cstack = new int[count];
        for (int i = 0; i < count; ++i) {
            semi[i] = i;
            label[i] = i;
            ancestor[i] = -1;
            bucketHead[i] = -1;
        }
        for (int w = count - 1; w >= 1; --w) {
            int node = vtx[w];
            if (isRoot[node]) {
                // the super root, dfn 0
                semi[w] = 0;
            }
            for (int e = predStart[node]; e < predStart[node + 1]; ++e) {
                int v = dfn[predFrom[e]];
                if (v < 0 || cutFrom[predFrom[e]] || cutCode[predCode[e]]) {
                    continue;
                }
                int u = eval(v, ancestor, label, semi, cstack);
                if (semi[u] < semi[w]) {
                    semi[w] = semi[u];
                }
            }
            bucketNext[w] = bucketHead[semi[w]];
            bucketHead[semi[w]] = w;
            int pw = parent[w];
            ancestor[w] = pw;
            for (int v = bucketHead[pw]; v >= 0; v = bucketNext[v]) {
                int u = eval(v, ancestor, label, semi, cstack);
                idom[v] = semi[u] < semi[v] ? u : pw;
            }
            bucketHead[pw] = -1;
        }
        for (int w = 1; w < count; ++w) {
            if (idom[w] != semi[w]) {
                idom[w] = idom[idom[w]];
            }
        }
        idom[0] = -1;
        idomD = idom;
        retD = new long[count];
        for (int i = 0; i < count; ++i) {
            int node = vtx[i];
            retD[i] = node == sr ? 0 : osize[node];
        }
        for (int i = count - 1; i >= 1; --i) {
            retD[idom[i]] += retD[i];
        }
        childStart = new int[count + 1];
        for (int i = 1; i < count; ++i) {
            childStart[idom[i] + 1]++;
        }
        for (int i = 0; i < count; ++i) {
            childStart[i + 1] += childStart[i];
        }
        childList = new int[Math.max(0, count - 1)];
        int[] cur = Arrays.copyOf(childStart, count);
        for (int i = 1; i < count; ++i) {
            childList[cur[idom[i]]++] = i;
        }
    }

    static int eval(int v, int[] ancestor, int[] label, int[] semi, int[] stack) {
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

    // ------------------------------------------------------------------ object helpers

    String cname(int i) {
        if (i == n) {
            return "<GC roots>";
        }
        return switch (okind[i]) {
            case INST, CLASS -> okind[i] == CLASS ? "class " + classes.get(classById.get(oid[i]).idx).name
                    : classes.get(ocls[i]).name;
            case OARR -> ocls[i] < 0 ? "?[]" : classes.get(ocls[i]).name;
            case PARR -> PRIM[ocls[i]];
            default -> "?";
        };
    }

    boolean isXvmInstance(int i) {
        return i < n && okind[i] == INST && classes.get(ocls[i]).xvm;
    }

    boolean isContainer(int i) {
        if (i >= n) {
            return false;
        }
        return switch (okind[i]) {
            case OARR -> true;
            case INST -> classes.get(ocls[i]).container;
            default -> false;
        };
    }

    boolean isByteArray(int i) {
        return okind[i] == PARR && ocls[i] == BYTE_TYPE;
    }

    /**
     * Which classes are {@code name} or extend it, by class index.
     *
     * @param name  a class's name, as in {@code org.xvm.asm.Component}
     *
     * @return a flag for each class of the dump
     */
    boolean[] subclassesOf(String name) {
        boolean[] is = new boolean[classes.size()];
        for (var c : classes) {
            for (Cls k = c; k != null; k = classById.get(k.superId)) {
                if (k.name.equals(name)) {
                    is[c.idx] = true;
                    break;
                }
            }
        }
        return is;
    }

    /**
     * The instances of exactly the class {@code name}, reachable or not, by object index.
     *
     * @param name  a class's name
     *
     * @return their indexes, in the dump's order
     */
    int[] instancesOf(String name) {
        var buf = new IntBuf(16);
        for (var c : classes) {
            if (c.name.equals(name)) {
                for (int i = 0; i < n; ++i) {
                    if (okind[i] == INST && ocls[i] == c.idx) {
                        buf.add(i);
                    }
                }
            }
        }
        return buf.toArray();
    }

    /**
     * The value of an instance's {@code int} field, or -1 when it has none of that name.
     */
    int intField(int i, String name) {
        if (okind[i] != INST) {
            return -1;
        }
        int[] f = classes.get(ocls[i]).field.get(name);
        if (f == null || f[1] != 10) {
            return -1;
        }
        return u4(ooff[i] + 2L * idSize + 8 + f[0]);
    }

    /**
     * The elements of an object array, by object index, -1 for a null.
     */
    int[] elements(int i) {
        if (okind[i] != OARR) {
            return new int[0];
        }
        int[] out = new int[olen[i]];
        long data = ooff[i] + 2L * idSize + 8;
        for (int k = 0; k < out.length; ++k) {
            long v = id(data + (long) k * idSize);
            out[k] = v == 0 ? -1 : index.get(v);
        }
        return out;
    }

    /**
     * The class object of the class an index names in {@link #classes}, as an object index.
     */
    int classObject(Cls c) {
        return index.get(c.id);
    }

    int refField(int i, String name) {
        if (okind[i] != INST) {
            return -1;
        }
        var c = classes.get(ocls[i]);
        int[] f = c.field.get(name);
        if (f == null || f[1] != 2) {
            return -1;
        }
        long v = id(ooff[i] + 2L * idSize + 8 + f[0]);
        return v == 0 ? -1 : index.get(v);
    }

    int byteField(int i, String name) {
        var c = classes.get(ocls[i]);
        int[] f = c.field.get(name);
        if (f == null) {
            return -1;
        }
        return u1(ooff[i] + 2L * idSize + 8 + f[0]);
    }

    long arrayData(int i) {
        return ooff[i] + idSize + 9;
    }

    byte[] bytes(int i, int max) {
        int len = Math.min(olen[i], max);
        byte[] b = new byte[len];
        MemorySegment.copy(seg, BYTE, arrayData(i), b, 0, len);
        return b;
    }

    String stringValue(int s) {
        int v = refField(s, "value");
        if (v < 0 || !isByteArray(v)) {
            return null;
        }
        int coder = byteField(s, "coder");
        byte[] b = bytes(v, olen[v]);
        return new String(b, coder == 1 ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1);
    }

    String moduleNameOfConstant(int mc) {
        if (mc < 0) {
            return null;
        }
        int sc = refField(mc, "m_constName");
        if (sc < 0) {
            return null;
        }
        int s = refField(sc, "m_sVal");
        return s < 0 ? null : stringValue(s);
    }

    long retained(int i) {
        return dfn[i] < 0 ? 0 : retD[dfn[i]];
    }

    int idomNode(int i) {
        int d = dfn[i];
        return d <= 0 ? -1 : vtx[idomD[d]];
    }

    static String shortName(String cn) {
        return cn.replace("org.xvm.", "").replace("java.util.concurrent.", "j.u.c.").replace("java.util.", "j.u.")
                .replace("java.lang.", "j.l.");
    }

    String lbl(int code) {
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
        for (int depth = 0; depth < 12; ++depth) {
            int ps = predStart[cur];
            int pe = predStart[cur + 1];
            if (ps == pe) {
                String r = isRoot[cur] ? "root: " + rootLabelOf[cur] : "unreferenced";
                return outer == null ? r : r + " via " + outer;
            }
            int p = predFrom[ps];
            String l = lbl(predCode[ps]);
            if (!isContainer(p)) {
                if (outer == null) {
                    return l;
                }
                return l + " via " + outer + " (" + first + ")";
            }
            if (first == null) {
                first = l;
            }
            outer = shortName(cname(p));
            cur = p;
        }
        return "deep via " + outer;
    }

    String immediate(int obj) {
        var set = new TreeSet<String>();
        for (int e = predStart[obj]; e < predStart[obj + 1]; ++e) {
            set.add(lbl(predCode[e]));
            if (set.size() > 3) {
                break;
            }
        }
        if (set.isEmpty()) {
            return isRoot[obj] ? "root: " + rootLabelOf[obj] : "unreferenced";
        }
        return String.join(" | ", set);
    }

    // ------------------------------------------------------------------ small collections

    static final class IntBuf {
        int[] a;
        int size;

        IntBuf(int cap) {
            a = new int[Math.max(16, cap)];
        }

        void add(int v) {
            if (size == a.length) {
                a = Arrays.copyOf(a, size * 2);
            }
            a[size++] = v;
        }

        int[] toArray() {
            return Arrays.copyOf(a, size);
        }
    }

    static final class LongIntMap {
        final long[] keys;
        final int[] vals;
        final int mask;

        LongIntMap(int expected) {
            int cap = Integer.highestOneBit(Math.max(16, expected * 2)) << 1;
            keys = new long[cap];
            vals = new int[cap];
            mask = cap - 1;
        }

        static int mix(long k) {
            k *= 0x9E3779B97F4A7C15L;
            return (int) (k >>> 32) ^ (int) k;
        }

        void put(long k, int v) {
            int h = mix(k) & mask;
            while (keys[h] != 0 && keys[h] != k) {
                h = (h + 1) & mask;
            }
            keys[h] = k;
            vals[h] = v;
        }

        int get(long k) {
            int h = mix(k) & mask;
            while (keys[h] != 0) {
                if (keys[h] == k) {
                    return vals[h];
                }
                h = (h + 1) & mask;
            }
            return -1;
        }
    }
}
