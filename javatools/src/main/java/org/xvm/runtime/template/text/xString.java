package org.xvm.runtime.template.text;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.StringConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.CallChain;
import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.GenericHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;
import org.xvm.runtime.TypeComposition;
import org.xvm.runtime.Utils;

import org.xvm.runtime.template.IndexSupport;
import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xConst;
import org.xvm.runtime.template.xException;
import org.xvm.runtime.template.xNullable;
import org.xvm.runtime.template.xOrdered;

import org.xvm.runtime.template.collections.xArray;
import org.xvm.runtime.template.collections.xArray.ArrayHandle;
import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template.numbers.xInt64;

import org.xvm.runtime.template._native.collections.arrays.xRTCharDelegate;
import org.xvm.runtime.template._native.collections.arrays.xRTCharDelegate.CharArrayHandle;
import org.xvm.runtime.template._native.collections.arrays.xRTDelegate.DelegateHandle;
import org.xvm.runtime.template._native.collections.arrays.xRTSlicingDelegate.SliceHandle;

import static org.xvm.util.Handy.compareCodePoints;
import static org.xvm.util.Handy.quotedString;

/**
 * Native String implementation.
 */
public class xString
        extends xConst
        implements IndexSupport {
    public static xString INSTANCE;

    public xString(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void initNative() {
        ConstantPool pool    = pool();
        TypeConstant typeArg = pool.ensureClassTypeConstant(
                pool.ensureEcstasyClassConstant("Appender"), null,
                pool.typeChar());

        EMPTY_STRING     = new StringHandle(getCanonicalClass(), "", 0);
        EMPTY_ARRAY      = makeHandle("[]");
        ZERO             = makeHandle("0");
        ONE              = makeHandle("1");
        METHOD_APPEND_TO = getStructure().findMethod("appendTo", 1, typeArg);

        markNativeProperty("size");
        markNativeProperty("chars");

        markNativeMethod("construct", new String[]{"collections.Array<text.Char>"}, VOID);
        markNativeMethod("construct", STRING, VOID);
        markNativeMethod("indexOf", new String[]{"text.Char", "numbers.Int64"},
                                    new String[]{"Boolean", "numbers.Int64"});
        markNativeMethod("indexOf", new String[]{"text.String", "numbers.Int64"},
                                    new String[]{"Boolean", "numbers.Int64"});
        markNativeMethod("calcUtf8Length", null, INT);
        markNativeMethod("hashCode", null, INT);
        markNativeMethod("equals",   null, BOOLEAN);
        markNativeMethod("compare",  null, null);

        invalidateTypeInfo();
    }

    @Override
    public boolean isGenericHandle() {
        return false;
    }

    @Override
    public int createConstHandle(Frame frame, Constant constant) {
        if (constant instanceof StringConstant hString) {
            return frame.pushStack(makeHandle(hString.getValue()));
        }

        return super.createConstHandle(frame, constant);
    }

    @Override
    public int construct(Frame frame, MethodStructure constructor, TypeComposition clazz,
                         ObjectHandle hParent, ObjectHandle[] ahVar, int iReturn) {
        if (constructor.getIdentityConstant().getRawParams()[0].equals(frame.poolContext().typeString())) {
            return frame.assignValue(iReturn, ahVar[0]);
        }

        return frame.assignValue(iReturn,
                makeHandle(getChars((ArrayHandle) ahVar[0])));
    }

    @Override
    public int invoke1(Frame frame, CallChain chain, ObjectHandle hTarget, ObjectHandle[] ahVar, int iReturn) {
        MethodStructure method = chain.getTop();
        if (method != null && method.getName().equals("utf8")) {
            StringHandle hString = (StringHandle) hTarget;
            Range        range   = resolveRange(frame, ahVar[0], hString.length());

            if (range == null) {
                // OutOfBounds exception has already been raised
                return Op.R_EXCEPTION;
            }

            // try to run the native optimization; any failure will fall back on the natural code
            ArrayHandle hBytes = tryPackUtf8(hString, range);
            if (hBytes != null) {
                return frame.assignValue(iReturn, hBytes);
            }
        }

        return super.invoke1(frame, chain, hTarget, ahVar, iReturn);
    }

    @Override
    public int invokeAdd(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        StringHandle hThis = (StringHandle) hTarget;

        switch (Utils.callToString(frame, hArg)) {
        case Op.R_NEXT:
            return frame.assignValue(iReturn, concat(hThis, (StringHandle) frame.popStack()));

        case Op.R_CALL:
            frame.m_frameNext.addContinuation(frameCaller ->
                frameCaller.assignValue(iReturn, concat(hThis, (StringHandle) frame.popStack())));
            return Op.R_CALL;

        case Op.R_EXCEPTION:
            return Op.R_EXCEPTION;

        default:
            throw new IllegalStateException();
        }
    }

    @Override
    public int invokeNativeGet(Frame frame, String sPropName, ObjectHandle hTarget, int iReturn) {
        StringHandle hThis = (StringHandle) hTarget;

        switch (sPropName) {
        case "size":
            return frame.assignValue(iReturn, xInt64.makeHandle(hThis.length()));

        case "chars":
            return frame.assignValue(iReturn,
                    xArray.makeCharArrayHandle(hThis.getCodePoints(), Mutability.Constant));
        }

        return super.invokeNativeGet(frame, sPropName, hTarget, iReturn);
    }

    @Override
    public int invokeNative1(Frame frame, MethodStructure method, ObjectHandle hTarget,
                             ObjectHandle hArg, int iReturn) {
        switch (method.getName()) {
        case "calcUtf8Length":
            StringHandle hString = (StringHandle) hTarget;
            Range        range   = resolveRange(frame, hArg, hString.length());
            return range == null
                    ? Op.R_EXCEPTION // OutOfBounds
                    : invokeCalcUtf8Length(frame, hString, range, iReturn);
        }

        return super.invokeNative1(frame, method, hTarget, hArg, iReturn);
    }

    @Override
    public int invokeNativeNN(Frame frame, MethodStructure method, ObjectHandle hTarget,
                              ObjectHandle[] ahArg, int[] aiReturn) {
        switch (ahArg.length) {
        case 2:
            switch (method.getName()) {
            case "indexOf": {
                StringHandle hThis  = (StringHandle) hTarget;
                ObjectHandle hValue = ahArg[0];
                ObjectHandle hStart = ahArg[1];

                long ofStart = hStart == ObjectHandle.DEFAULT ? 0 : ((JavaLong) hStart).getValue();
                if (ofStart > hThis.length()) {
                    return frame.assignValue(aiReturn[0], xBoolean.FALSE);
                }

                String sThis    = hThis.getStringValue();
                int    ofUtf16  = hThis.toUtf16Offset((int) Math.max(ofStart, 0));
                int    ofResult = hValue instanceof JavaLong hChar
                        ? sThis.indexOf((int) hChar.getValue(), ofUtf16)
                        : sThis.indexOf(((StringHandle) hValue).getStringValue(), ofUtf16);
                ofResult = hThis.toCodePointIndex(ofResult);
                return ofResult < 0
                        ? frame.assignValue(aiReturn[0], xBoolean.FALSE)
                        : frame.assignValues(aiReturn, xBoolean.TRUE, xInt64.makeHandle(ofResult));
            }
            }
        }

        return super.invokeNativeNN(frame, method, hTarget, ahArg, aiReturn);
    }

    // ----- IndexSupport --------------------------------------------------------------------------

    @Override
    public int extractArrayValue(Frame frame, ObjectHandle hTarget, long lIndex, int iReturn) {
        StringHandle hThis  = (StringHandle) hTarget;
        int          cChars = hThis.length();
        int          nIndex = IndexSupport.checkedIndex(lIndex, cChars);

        return nIndex < 0
                ? frame.raiseException(xException.outOfBounds(frame, lIndex, cChars))
                : frame.assignValue(iReturn, xChar.makeHandle(hThis.codePointAt(nIndex)));
    }

    @Override
    public int assignArrayValue(Frame frame, ObjectHandle hTarget, long lIndex, ObjectHandle hValue) {
        return frame.raiseException(xException.immutableObject(frame));
    }

    @Override
    public TypeConstant getElementType(Frame frame, ObjectHandle hTarget, long lIndex) {
        return pool().typeChar();
    }

    @Override
    public long size(ObjectHandle hTarget) {
        return ((StringHandle) hTarget).length();
    }

    // ----- comparison support --------------------------------------------------------------------

    @Override
    public int callEquals(Frame frame, TypeComposition clazz,
                          ObjectHandle hValue1, ObjectHandle hValue2, int iReturn) {
        return frame.assignValue(iReturn, xBoolean.makeHandle(compareIdentity(hValue1, hValue2)));
    }

    @Override
    public int callCompare(Frame frame, TypeComposition clazz,
                           ObjectHandle hValue1, ObjectHandle hValue2, int iReturn) {
        StringHandle h1 = (StringHandle) hValue1;
        StringHandle h2 = (StringHandle) hValue2;

        return frame.assignValue(iReturn,
                xOrdered.makeHandle(h1.compareTo(h2)));
    }

    @Override
    public boolean compareIdentity(ObjectHandle hValue1, ObjectHandle hValue2) {
        StringHandle h1 = (StringHandle) hValue1;
        StringHandle h2 = (StringHandle) hValue2;

        return h1.equals(h2);
    }

    @Override
    public int buildHashCode(Frame frame, TypeComposition clazz, ObjectHandle hTarget, int iReturn) {
        return frame.assignValue(iReturn, ((StringHandle) hTarget).getHashCode());
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * Extract an array of chars from the Array<Char> handle.
     */
    private static int[] getChars(ArrayHandle hArray) {
        DelegateHandle hDelegate = hArray.m_hDelegate;
        if (hDelegate instanceof SliceHandle hSlice) {
            CharArrayHandle hChars = (CharArrayHandle) hSlice.f_hSource;
            return xRTCharDelegate.getChars(hChars,
                    (int) hSlice.f_ofStart, (int) hSlice.m_cSize, hSlice.f_fReverse);
        }

        if (hDelegate instanceof CharArrayHandle hChars) {
            return xRTCharDelegate.getChars(hChars, 0, (int) hChars.m_cSize, false);
        }
        throw new UnsupportedOperationException();
    }

    private static StringHandle concat(StringHandle h1, StringHandle h2) {
        int c1 = h1.length();
        int c2 = h2.length();
        if (c1 == 0) {
            return h2;
        }
        if (c2 == 0) {
            return h1;
        }

        return new StringHandle(INSTANCE.getCanonicalClass(),
                h1.f_sValue + h2.f_sValue, c1 + c2);
    }

    /**
     * Resolve the character range for {@code utf8()} and {@code calcUtf8Length()}.
     *
     * @return the half-open range, or null if an exception was raised
     */
    private static Range resolveRange(Frame frame, ObjectHandle hIndexes, int cChars) {
        if (hIndexes == ObjectHandle.DEFAULT || hIndexes == xNullable.NULL) {
            return new Range(0, cChars, false);
        }

        GenericHandle hRange   = (GenericHandle) hIndexes;
        long          ixLower  = ((JavaLong) hRange.getField(frame, "lowerBound")).getValue();
        long          ixUpper  = ((JavaLong) hRange.getField(frame, "upperBound")).getValue();
        boolean       fExLower = hRange.getField(frame, "lowerExclusive") == xBoolean.TRUE;
        boolean       fExUpper = hRange.getField(frame, "upperExclusive") == xBoolean.TRUE;

        if (ixLower == ixUpper && (fExLower || fExUpper)
                || fExLower && fExUpper && ixLower + 1 == ixUpper) {
            return new Range(0, 0, false);
        }

        ixLower += fExLower ? 1 : 0;
        ixUpper -= fExUpper ? 1 : 0;

        boolean fReverse = hRange.getField(frame, "descending") == xBoolean.TRUE;
        if (ixLower < 0 || ixUpper >= cChars) {
            // report the first invalid index in iteration order
            long ixBad = fReverse ? ixUpper : ixLower;
            if (ixBad >= 0 && ixBad < cChars) {
                ixBad = fReverse ? -1 : cChars;
            }
            frame.raiseException(xException.outOfBounds(frame, ixBad, cChars));
            return null;
        }
        return new Range((int) ixLower, (int) ixUpper + 1, fReverse);
    }

    /**
     * {@code Int calcUtf8Length(Range<Int>? indexes = Null)}
     */
    private int invokeCalcUtf8Length(Frame frame, StringHandle hString, Range range, int iReturn) {
        if (range.ofFrom == range.ofEnd) {
            return frame.assignValue(iReturn, xInt64.makeHandle(0));
        }

        long cb = 0;
        if (hString.hasSurrogates()) {
            int[] ach = hString.getCodePoints();
            for (int of = range.ofFrom, ofEnd = range.ofEnd; of < ofEnd; ++of) {
                int ch = ach[of];
                cb += ch <= 0x7F ? 1 : ch <= 0x7FF ? 2 : ch <= 0xFFFF ? 3 : 4;
            }
        } else {
            String s = hString.f_sValue;
            for (int of = range.ofFrom, ofEnd = range.ofEnd; of < ofEnd; ++of) {
                int ch = s.charAt(of);
                cb += ch <= 0x7F ? 1 : ch <= 0x7FF ? 2 : ch <= 0xFFFF ? 3 : 4;
            }
        }
        return frame.assignValue(iReturn, xInt64.makeHandle(cb));
    }

    /**
     * Encode a string as immutable UTF-8 bytes, or return null for the Ecstasy encoder.
     */
    private static ArrayHandle tryPackUtf8(StringHandle hString, Range range) {
        if (range.ofFrom == range.ofEnd) {
            return xArray.ensureEmptyByteArray();
        }

        String sValue  = hString.f_sValue;
        int[]  anChars = hString.m_anCodePoints;

        // preserve adjacent surrogate characters supplied as separate code points
        if (anChars != null && anChars.length != sValue.codePointCount(0, sValue.length())) {
            return null;
        }

        int ofStart = hString.toUtf16Offset(range.ofFrom);
        int ofLimit = range.ofEnd == hString.length()
                ? sValue.length()
                : hString.toUtf16Offset(range.ofEnd);

        ByteBuffer buffer;
        try {
            buffer = StandardCharsets.UTF_8.newEncoder().
                        encode(CharBuffer.wrap(sValue, ofStart, ofLimit));
        } catch (CharacterCodingException e) {
            // the Ecstasy encoder handles unpaired surrogates
            return null;
        }

        byte[] ab = new byte[buffer.remaining()];
        if (range.fReverse) {
            // copy each UTF-8 sequence intact, starting with the last character
            int of = ab.length;
            for (int i = of - 1; i >= 0; --i) {
                if ((buffer.get(i) & 0xC0) != 0x80) {
                    buffer.get(i, ab, ab.length - of, of - i);
                    of = i;
                }
            }
        } else {
            buffer.get(ab);
        }
        return xArray.makeByteArrayHandle(ab, Mutability.Constant);
    }

    /**
     * Call {@code String.appendTo(Appender<Char> appender)}
     *
     * @param frame      the current frame
     * @param hString    the string to append
     * @param hAppender  the appender handle
     * @param iReturn    the register to place the result into
     *
     * @return one of the {@link Op#R_CALL}, {@link Op#R_EXCEPTION} values
     */
    public static int callAppendTo(Frame frame, StringHandle hString,
                                   ObjectHandle hAppender, int iReturn) {
        ObjectHandle[] ahArg = new ObjectHandle[METHOD_APPEND_TO.getMaxVars()];
        ahArg[0] = hAppender;

        return frame.call1(METHOD_APPEND_TO, hString, ahArg, iReturn);
    }

    private record Range(int ofFrom, int ofEnd, boolean fReverse) {}

    // ----- handle --------------------------------------------------------------------------------

    public static class StringHandle
            extends ObjectHandle {
        private final String f_sValue;
        private final int    f_cChars;

        private transient volatile int[] m_anCodePoints; // for Char[] and supplementary indexing
        private transient JavaLong m_hash;               // cached hash value

        protected StringHandle(TypeComposition clazz, String sValue, int cChars) {
            super(clazz);

            f_sValue = sValue;
            f_cChars = cChars;
        }

        /**
         * @return the UTF-16 code units for a Java API
         */
        public char[] getValue() {
            return f_sValue.toCharArray();
        }

        public String getStringValue() {
            return f_sValue;
        }

        int length() {
            return f_cChars;
        }

        /**
         * @return true if the UTF-16 representation uses surrogate pairs
         */
        private boolean hasSurrogates() {
            return f_cChars != f_sValue.length();
        }

        int codePointAt(int index) {
            return hasSurrogates() ? getCodePoints()[index] : f_sValue.charAt(index);
        }

        private int[] getCodePoints() {
            int[] an = m_anCodePoints;
            return an == null ? (m_anCodePoints = f_sValue.codePoints().toArray()) : an;
        }

        int toUtf16Offset(int index) {
            return hasSurrogates() ? f_sValue.offsetByCodePoints(0, index) : index;
        }

        int toCodePointIndex(int offset) {
            return offset >= 0 && hasSurrogates() ? f_sValue.codePointCount(0, offset) : offset;
        }

        public int calcHashCode() {
            int hash = 982_451_653;
            if (f_cChars <= 0x40) {
                for (int i = 0; i < f_cChars; ++i) {
                    hash = hash * 31 + codePointAt(i);
                }
            } else {
                // just sample ~60 characters from across the entire length of the string
                for (int of = 0, cchStep = (f_cChars >>> 6) + 1; of < f_cChars; of += cchStep) {
                    hash = hash * 31 + codePointAt(of);
                }
            }
            return hash;
        }

        public JavaLong getHashCode() {
            JavaLong hHash = m_hash;
            return hHash == null
                    ? (m_hash = xInt64.makeHandle(calcHashCode()))
                    : hHash;
        }

        @Override
        public int hashCode() {
            return (int) getHashCode().getValue();
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof StringHandle that && this.f_sValue.equals(that.f_sValue);
        }

        @Override
        public int compareTo(ObjectHandle that) {
            if (that instanceof StringHandle hThat) {
                return hasSurrogates() || hThat.hasSurrogates()
                        ? compareCodePoints(f_sValue, hThat.f_sValue)
                        : f_sValue.compareTo(hThat.f_sValue);
            }
            return -1;
        }

        @Override
        public String toString() {
            return super.toString() + peekString();
        }

        /**
         * Display safe support: return the quoted String value.
         */
        public String peekString() {
            return quotedString(f_sValue);
        }
    }

    public static StringHandle makeHandle(String sValue) {
        return sValue.isEmpty()
                ? EMPTY_STRING
                : new StringHandle(INSTANCE.getCanonicalClass(), sValue,
                        sValue.codePointCount(0, sValue.length()));
    }

    public static StringHandle makeHandle(char[] achValue) {
        return makeHandle(new String(achValue));
    }

    private static StringHandle makeHandle(int[] anValue) {
        if (anValue.length == 0) {
            return EMPTY_STRING;
        }

        StringHandle hString = new StringHandle(INSTANCE.getCanonicalClass(),
                new String(anValue, 0, anValue.length), anValue.length);
        hString.m_anCodePoints = anValue;
        return hString;
    }

    // ----- Composition and handle caching --------------------------------------------------------

    /**
     * @return an immutable array of Strings
     */
    public static ArrayHandle makeArrayHandle(String[] asValue) {
        int            cValues = asValue.length;
        StringHandle[] ahValue = new StringHandle[cValues];
        for (int i = 0; i < cValues; i++) {
            ahValue[i] = makeHandle(asValue[i]);
        }
        return xArray.makeStringArrayHandle(ahValue);
    }

    /**
     * @return the handle for an empty Array of String
     */
    public static ArrayHandle ensureEmptyArray() {
        if (INSTANCE.m_hEmptyStringArray == null) {
            INSTANCE.m_hEmptyStringArray = xArray.makeStringArrayHandle(Utils.STRINGS_NONE);
        }
        return INSTANCE.m_hEmptyStringArray;
    }

    // ----- data members --------------------------------------------------------------------------

    public static StringHandle EMPTY_STRING;
    public static StringHandle EMPTY_ARRAY;
    public static StringHandle ZERO;
    public static StringHandle ONE;

    private static MethodStructure METHOD_APPEND_TO;

    private ArrayHandle m_hEmptyStringArray;
}
