package org.xvm.tool;

import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElseGet;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import static javax.xml.stream.XMLStreamConstants.END_ELEMENT;
import static javax.xml.stream.XMLStreamConstants.START_ELEMENT;

import org.xvm.util.ConstOrdinalList;

/**
 * Using the raw information from {@code ./resources/unicode/*.zip}, build the Unicode data tables
 * used by the Char class.
 */
public class BuildUnicodeTables {
    public static final boolean TEST = false;

    private static final String UCD_NAMESPACE = "http://www.unicode.org/ns/2003/ucd/1.0";
    private static final String UCD_ALL_FLAT_ZIP = "ucd.all.flat.zip";
    private static final String UCD_ALL_FLAT_XML = "ucd.all.flat.xml";
    private static final File OUTPUT_DIR = new File("./build/resources/unicode/");
    private static final int BUF_SIZE = 256;

    private final String[] asArgs;

    /**
     * @param asArgs the Launcher's command-line arguments
     */
    public BuildUnicodeTables(final String[] asArgs) {
        this.asArgs = asArgs;
    }

    /**
     * Entry point from the OS.
     *
     * @param asArgs command line arguments
     */
    static void main(final String[] asArgs) throws IOException, XMLStreamException {
        new BuildUnicodeTables(asArgs).run();
    }

    /**
     * Execute the Launcher tool.
     */
    public void run() throws IOException, XMLStreamException {
        out("Locating Unicode raw data ...");
        final List<CharData> listRaw = loadData();

        int nHigh = -1;
        for (final CharData cd : listRaw) {
            final int n = cd.lastIndex();
            if (n > nHigh) {
                nHigh = n;
            }
        }
        final int cAll = nHigh + 1;

        out("Processing Unicode codepoints 0.." + nHigh);

        // various data collections
        final int[] cats = new int[cAll];
        Arrays.fill(cats, new CharData().cat());
        // String[] labels = new String[cAll];
        final int[] decs = new int[cAll];
        Arrays.fill(decs, 10); // 10 is illegal; use as "null"
        final String[] nums = new String[cAll];
        final int[] cccs = new int[cAll];
        Arrays.fill(cccs, 255); // 255 is illegal; use as "null"
        final int[] lowers = new int[cAll];
        final int[] uppers = new int[cAll];
        final int[] titles = new int[cAll];
        final String[] blocks = new String[cAll];

        for (final CharData cd : listRaw) {
            for (int codepoint = cd.firstIndex(), iLast = cd.lastIndex(); codepoint <= iLast; ++codepoint) {
                cats[codepoint] = cd.cat();
                // labels[codepoint] = cd.label();
                decs[codepoint] = cd.dec();
                nums[codepoint] = cd.num();
                cccs[codepoint] = cd.combo();
                lowers[codepoint] = cd.lower();
                uppers[codepoint] = cd.upper();
                titles[codepoint] = cd.title();
                blocks[codepoint] = cd.block();
            }
        }

        writeResult("Cats", cats);
        // writeResult("Labels", labels);
        writeResult("Decs", decs);
        writeResult("Nums", nums);
        writeResult("CCCs", cccs);
        writeResult("Lowers", lowers);
        writeResult("Uppers", uppers);
        writeResult("Titles", titles);
        writeResult("Blocks", blocks);
    }

    public List<CharData> loadData() throws IOException, XMLStreamException {
        if (TEST) {
            ClassLoader loader = requireNonNullElseGet(BuildUnicodeTables.class.getClassLoader(),
                    ClassLoader::getSystemClassLoader);
            try (InputStream in = requireNonNull(loader.getResourceAsStream("test.xml"))) {
                return readRepertoire(in);
            }
        }

        try (ZipFile zip = getZipFile()) {
            ZipEntry entry = zip.getEntry(UCD_ALL_FLAT_XML);
            if (entry == null) {
                throw new IOException("Missing " + UCD_ALL_FLAT_XML + " in " + zip.getName());
            }

            try (InputStream in = zip.getInputStream(entry)) {
                return readRepertoire(in);
            }
        }
    }

    private static List<CharData> readRepertoire(InputStream in) throws XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);

        XMLStreamReader reader = factory.createXMLStreamReader(in);
        try {
            reader.nextTag();
            reader.require(START_ELEMENT, UCD_NAMESPACE, "ucd");

            List<CharData> repertoire   = new ArrayList<>();
            int            depth        = 1;
            boolean        inRepertoire = false;
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == START_ELEMENT) {
                    ++depth;
                    boolean isUcd = UCD_NAMESPACE.equals(reader.getNamespaceURI());
                    if (depth == 2) {
                        inRepertoire = isUcd && reader.getLocalName().equals("repertoire");
                    } else if (depth == 3 && inRepertoire && isUcd) {
                        // flat UCD entries appear directly under repertoire
                        switch (reader.getLocalName()) {
                        case "char", "noncharacter", "surrogate", "reserved":
                            repertoire.add(readCharData(reader));
                            break;
                        }
                    }
                } else if (event == END_ELEMENT) {
                    --depth;
                }
            }
            return repertoire;
        } finally {
            reader.close();
        }
    }

    private static CharData readCharData(XMLStreamReader reader) {
        CharData data = new CharData();
        data.codepoint      = reader.getAttributeValue("", "cp");
        data.codepointStart = reader.getAttributeValue("", "first-cp");
        data.codepointEnd   = reader.getAttributeValue("", "last-cp");
        data.name           = reader.getAttributeValue("", "na");
        data.gc             = reader.getAttributeValue("", "gc");
        data.nt             = reader.getAttributeValue("", "nt");
        data.nv             = reader.getAttributeValue("", "nv");
        data.ccc            = reader.getAttributeValue("", "ccc");
        data.slc            = reader.getAttributeValue("", "slc");
        data.suc            = reader.getAttributeValue("", "suc");
        data.stc            = reader.getAttributeValue("", "stc");
        data.blk            = reader.getAttributeValue("", "blk");
        return data;
    }

    private File resolveArgumentAsFile() {
        if (0 < asArgs.length) {
            final File ucdZip = new File(asArgs[0]);
            out(getClass().getSimpleName() + " UCD zip file: " + ucdZip.getAbsolutePath());
            return ucdZip;
        }
        return null;
    }

    private File resolveArgumentAsDestinationDir() {
        if (1 < asArgs.length) {
            final File destDir = new File(asArgs[1]);
            out(getClass().getSimpleName() + " destination directory: " + destDir.getAbsolutePath());
            return destDir;
        }
        return OUTPUT_DIR;
    }

    private ZipFile getZipFile() throws IOException {
        final var file = requireNonNullElseGet(resolveArgumentAsFile(), () -> new File(UCD_ALL_FLAT_ZIP));
        if (!(file.exists() && file.isFile() && file.canRead())) {
            final ClassLoader loader = requireNonNullElseGet(BuildUnicodeTables.class.getClassLoader(), ClassLoader::getSystemClassLoader);
            final var resource = loader.getResource(UCD_ALL_FLAT_ZIP);
            if (null == resource) {
                throw new IOException("Cannot find resources for unicode file: " + UCD_ALL_FLAT_ZIP);
            }
            return new ZipFile(resource.getFile());
        }
        out("Reverting to zip file: " + file.getAbsolutePath());
        return new ZipFile(file);
    }

    void writeResult(final String name, final String[] array) throws IOException {
        // collect and sort the values
        final var map = Arrays.stream(array)
            .filter(Objects::nonNull)
            .collect(Collectors.groupingBy(
                Function.identity(),
                TreeMap::new,
                Collectors.summingInt(_ -> 1)));

        final var sb = new StringBuilder();
        sb.append(name).append(": [index] \"str\" (freq) \n--------------------");
        int index = 0;
        for (final var entry : map.entrySet()) {
            sb.append("\n[").append(index).append("] \"").append(entry.getKey()).append("\" (").append(entry.getValue()).append("x)");
            entry.setValue(index++);
        }

        final int indexNull = index;
        sb.append("\n\ndefault=").append(indexNull);

        writeDetails(name, sb.toString());

        // assign indexes to each
        final int[] an = new int[array.length];
        for (int i = 0; i < array.length; ++i) {
            final String s = array[i];
            an[i] = null == s ? indexNull : map.get(s);
        }

        writeResult(name, an);
    }

    void writeResult(final String name, final int[] array) throws IOException {
        // TODO:
        //        if (name.equals("Cats")) {
        //            out("cats:");
        //            for (int i = 0; i < 128; ++i) {
        //                out("[" + i + "]=" + array[i]);
        //            }
        //        }

        writeResult(name, ConstOrdinalList.compress(array, BUF_SIZE));

    }

    private File resolveOutput(final String name, final String extension) throws IOException {
        final var filename = "Char" + name + '.' + extension;
        final var dir = resolveArgumentAsDestinationDir();
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Could not access or create dir: '" + dir.getAbsolutePath() + '\'');
        }
        assert dir.canWrite();
        return new File(dir, filename);
    }

    void writeResult(final String name, final byte[] data) throws IOException {
        try (var out = new FileOutputStream(resolveOutput(name, "dat"))) {
            out.write(data);
        }
    }

    void writeDetails(final String name, final String details) throws IOException {
        try (var out = new FileWriter(resolveOutput(name, "txt"))) {
            out.write(details);
        }
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * Print a blank line to the terminal.
     */
    public static void out() {
        out("");
    }

    /**
     * Print the String value of some object to the terminal.
     */
    public static void out(final Object o) {
        System.out.println(o);
    }

    /**
     * Print a blank line to the terminal.
     */
    @SuppressWarnings("unused")
    public static void err() {
        err("");
    }

    /**
     * Print the String value of some object to the terminal.
     */
    public static void err(final Object o) {
        System.err.println(o);
    }

    // ----- inner classes -------------------------------------------------------------------------

    public static class CharData {
        String codepoint;

        String codepointStart;

        String codepointEnd;

        String name;

        String gc;

        String nt;

        String nv;

        String ccc;

        String slc;

        String suc;

        String stc;

        String blk;

        int cat() {
            if (null == gc) {
                return 29;
            }

            return switch (gc) {
            case "Lu" -> 0;
            case "Ll" -> 1;
            case "Lt" -> 2;
            case "Lm" -> 3;
            case "Lo" -> 4;
            case "Mn" -> 5;
            case "Mc" -> 6;
            case "Me" -> 7;
            case "Nd" -> 8;
            case "Nl" -> 9;
            case "No" -> 10;
            case "Pc" -> 11;
            case "Pd" -> 12;
            case "Ps" -> 13;
            case "Pe" -> 14;
            case "Pi" -> 15;
            case "Pf" -> 16;
            case "Po" -> 17;
            case "Sm" -> 18;
            case "Sc" -> 19;
            case "Sk" -> 20;
            case "So" -> 21;
            case "Zs" -> 22;
            case "Zl" -> 23;
            case "Zp" -> 24;
            case "Cc" -> 25;
            case "Cf" -> 26;
            case "Cs" -> 27;
            case "Co" -> 28;
            default -> 29;
            };
        }

        int firstIndex() {
            return null == codepoint || codepoint.isEmpty() ? Integer.parseInt(codepointStart, 16) : Integer.parseInt(codepoint, 16);
        }

        int lastIndex() {
            return null == codepoint || codepoint.isEmpty() ? Integer.parseInt(codepointEnd, 16) : Integer.parseInt(codepoint, 16);
        }

        int dec() {
            if ("De".equals(nt)) {
                assert null != nv;
                assert !nv.isEmpty();
                assert !"NaN".equals(nv);
                return Integer.parseInt(nv);
            }

            return 10; // illegal value
        }

        String num() {
            return null == nt || nt.isEmpty() || "None".equals(nt) || null == nv || nv.isEmpty() || "NaN".equals(nv) ? null : nv;
        }

        int combo() {
            return null == ccc || ccc.isEmpty() ? 255 : Integer.parseInt(ccc);
        }

        int lower() {
            return null == slc || slc.isEmpty() || "#".equals(slc) ? 0 : Integer.parseInt(slc, 16);
        }

        int upper() {
            return null == suc || suc.isEmpty() || "#".equals(suc) ? 0 : Integer.parseInt(suc, 16);
        }

        int title() {
            return null == stc || stc.isEmpty() || "#".equals(stc) ? 0 : Integer.parseInt(stc, 16);
        }

        String block() {
            return null == blk || blk.isEmpty() ? null : blk;
        }

        @Override
        public String toString() {
            return getClass().getSimpleName().toLowerCase()
                + " codepoint="
                + (null == codepoint || codepoint.isEmpty() ? codepointStart + ".." + codepointEnd : codepoint)
                + (null != name && !name.isEmpty()
                ? ", name=\"" + name + "\"" : "") + ", gen-cat=" + gc + (null != blk && !blk.isEmpty()
                ? ", block=\"" + blk + "\"" : "") + (null != nt && !nt.isEmpty() && !"None".equals(nt)
                ? ", num-type=\"" + nt + "\"" : "") + (null != nv && !nv.isEmpty() && !"NaN".equals(nv)
                ? ", num-val=\"" + nv + "\"" : "") + (null == suc || suc.isEmpty() || "#".equals(suc)
                ? "" : ", suc=" + suc) + (null == slc || slc.isEmpty() || "#".equals(slc) ? "" : ", slc=" + slc)
                + (null == stc || stc.isEmpty() || "#".equals(stc) ? "" : ", stc=" + stc);
            //   + (bidiClass != null && bidiClass.length() > 0 ? ", bidiClass=\"" + bidiClass + "\"" : "")
            //   + (bidiMirrored != null && bidiMirrored.equals("Y") ? ", bidiMirrored=\"" + bidiMirrored + "\"" : "")
            //   + (bidiMirrorImage != null && bidiMirrorImage.length() > 0 ? ", bidiMirrorImage=\"" + bidiMirrorImage + "\"" : "")
            //   + (bidiControl != null && bidiControl.equals("Y") ? ", bidiControl=\"" + bidiControl + "\"" : "")
            //   + (bidiPairedBracketType != null && bidiPairedBracketType.length() > 0 ? ", bidiPairedBracketType=\"" + bidiPairedBracketType + "\"" : "")
            //   + (bidiPairedBracket != null && bidiPairedBracket.length() > 0 ? ", bidiPairedBracket=\"" + bidiPairedBracket + "\"" : "")
        }
    }
}
