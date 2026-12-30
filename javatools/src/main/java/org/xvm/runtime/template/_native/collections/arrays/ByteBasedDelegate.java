package org.xvm.runtime.template._native.collections.arrays;

import java.nio.ByteBuffer;

import java.util.Arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.ClassTemplate;
import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template.numbers.xBit;
import org.xvm.runtime.template.numbers.xInt8;
import org.xvm.runtime.template.numbers.xInt64;
import org.xvm.runtime.template.numbers.xUInt8;

import org.xvm.util.Handy;

/**
 * A base class for native ArrayDelegate implementations based on byte arrays.
 */
public abstract class ByteBasedDelegate
        extends xRTDelegate
        implements ByteView {
    public ByteBasedDelegate(Container container, ClassStructure structure,
                             byte bMinValue, byte bMaxValue) {
        super(container, structure, false);

        f_bMinValue = bMinValue;
        f_bMaxValue = bMaxValue;
    }

    @Override
    public DelegateHandle createDelegate(Container container, TypeConstant typeElement, int cCapacity,
                                         ObjectHandle[] ahContent, Mutability mutability) {
        byte[] ab    = new byte[cCapacity];
        int    cSize = ahContent.length;

        for (int i = 0; i < cSize; i++) {
            ab[i] = (byte) ((JavaLong) ahContent[i]).getValue();
        }
        return makeHandle(ab, cSize, mutability);
    }

    // ----- RTDelegate API ------------------------------------------------------------------------

    @Override
    public DelegateHandle fill(DelegateHandle hTarget, int cSize, ObjectHandle hValue) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;

        Arrays.fill(hDelegate.m_abValue, 0, cSize, (byte) ((JavaLong) hValue).getValue());
        hDelegate.m_cSize = cSize;
        return hDelegate;
    }

    @Override
    public int getPropertyCapacity(Frame frame, ObjectHandle hTarget, int iReturn) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;

        return frame.assignValue(iReturn, xInt64.makeHandle(hDelegate.m_abValue.length));
    }

    @Override
    public int setPropertyCapacity(Frame frame, ObjectHandle hTarget, long nCapacity) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;

        byte[] abOld = hDelegate.m_abValue;
        int    nSize = (int) hDelegate.m_cSize;

        if (nCapacity < nSize) {
            return frame.raiseException(
                xException.illegalArgument(frame, "Capacity cannot be less then size"));
        }

        // for now, no trimming
        int nCapacityOld = abOld.length;
        if (nCapacity > nCapacityOld) {
            byte[] abNew = new byte[(int) nCapacity];
            System.arraycopy(abOld, 0, abNew, 0, abOld.length);
            hDelegate.m_abValue = abNew;
        }
        return Op.R_NEXT;
    }

    @Override
    protected DelegateHandle createCopyImpl(DelegateHandle hTarget, Mutability mutability,
                                            long ofStart, long cSize, boolean fReverse) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;

        byte[] abValue = Arrays.copyOfRange(hDelegate.m_abValue, (int) ofStart, (int) (ofStart + cSize));
        if (fReverse) {
            abValue = reverseBytesInPlace(abValue);
        }

        return new ByteArrayHandle(hDelegate.getComposition(), abValue, cSize, mutability);
    }

    @Override
    protected int extractArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex, int iReturn) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;

        byte b = hDelegate.m_abValue[(int) lIndex];
        return frame.assignValue(iReturn, makeElementHandle(b));
    }

    @Override
    protected int assignArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex,
                                       ObjectHandle hValue) {
        byte[] abValue = ((ByteArrayHandle) hTarget).ensureSize(lIndex + 1);

        abValue[(int) lIndex] = (byte) ((JavaLong) hValue).getValue();
        return Op.R_NEXT;
    }

    @Override
    protected void insertElementImpl(DelegateHandle hTarget, ObjectHandle hElement, long lIndex) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;
        int             cSize     = (int) hDelegate.m_cSize;
        byte[]          abValue   = hDelegate.m_abValue;
        byte            bValue    = (byte) ((JavaLong) hElement).getValue();

        if (cSize == abValue.length) {
            abValue = hDelegate.m_abValue = grow(hDelegate.m_abValue, cSize + 1);
        }
        hDelegate.m_cSize++;

        int nIndex = (int) lIndex;
        if (nIndex < cSize) {
            System.arraycopy(abValue, nIndex, abValue, nIndex + 1, cSize - nIndex);
        }
        abValue[nIndex] = bValue;
    }

    @Override
    protected void deleteElementImpl(DelegateHandle hTarget, long lIndex) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;
        int             cSize     = (int) hDelegate.m_cSize;
        byte[]          abValue   = hDelegate.m_abValue;

        if (lIndex < cSize - 1) {
            int nIndex = (int) lIndex;
            System.arraycopy(abValue, nIndex + 1, abValue, nIndex, cSize - nIndex - 1);
        }
        abValue[(int) --hDelegate.m_cSize] = 0;
    }

    @Override
    protected void deleteRangeImpl(DelegateHandle hTarget, long lIndex, long cDelete) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;
        int             cSize     = (int) hDelegate.m_cSize;
        byte[]          abValue   = hDelegate.m_abValue;
        int             nIndex    = (int) lIndex;
        int             nDelete   = (int) cDelete;

        if (nIndex < cSize - nDelete) {
            System.arraycopy(abValue, nIndex + nDelete, abValue, nIndex, cSize - nIndex - nDelete);
        }
        Arrays.fill(abValue, cSize - nDelete, cSize, (byte) 0);
        hDelegate.m_cSize -= cDelete;
    }

    @Override
    public int invokeIndexOfElement(Frame frame, DelegateHandle hTarget, ObjectHandle hValue,
                                    long ofFrom, int[] aiReturn) {
        ByteArrayHandle hBytes = getSearchSource(hTarget);
        if (hBytes == null) {
            return Op.R_FALLBACK;
        }

        byte bValue = (byte) ((JavaLong) hValue).getValue();
        int  nStep  = hTarget.step();
        int  of     = indexOfByte(hBytes.m_abValue, hTarget.firstIndex(), nStep,
                        (int) hTarget.m_cSize, bValue, ofFrom);
        return assignIndex(frame, of, aiReturn);
    }

    @Override
    public int invokeIndexOf(Frame frame, DelegateHandle hTarget, DelegateHandle hNeedle,
                             long ofFrom, int[] aiReturn) {
        ByteArrayHandle hBytes = getSearchSource(hTarget);
        ByteArrayHandle hMatch = getSearchSource(hNeedle);
        if (hBytes == null || hMatch == null) {
            return Op.R_FALLBACK;
        }

        int cb      = (int) hTarget.m_cSize;
        int cbMatch = (int) hNeedle.m_cSize;

        ofFrom = Math.max(ofFrom, 0);
        if (ofFrom > cb - cbMatch) {
            return frame.assignValue(aiReturn[0], xBoolean.FALSE);
        }
        if (cbMatch == 0) {
            return frame.assignValues(aiReturn, xBoolean.TRUE, xInt64.makeHandle(ofFrom));
        }

        byte[] ab       = hBytes.m_abValue;
        byte[] abMatch  = hMatch.m_abValue;
        int    nStep    = hTarget.step();
        int    nMatch   = hNeedle.step();
        int    ofFirst  = hTarget.firstIndex();
        int    ofNeedle = hNeedle.firstIndex();

        if (cbMatch == 1) {
            return assignIndex(frame, indexOfByte(ab, ofFirst, nStep, cb, abMatch[ofNeedle], ofFrom),
                    aiReturn);
        }

        int of = cbMatch <= MAX_SHORT_NEEDLE_LENGTH
                ? indexOfShort(ab, ofFirst, nStep, cb, abMatch, ofNeedle, nMatch, cbMatch, (int) ofFrom)
                : indexOfLong(ab, ofFirst, nStep, cb, abMatch, ofNeedle, nMatch, cbMatch, (int) ofFrom);
        return assignIndex(frame, of, aiReturn);
    }

    // ----- ByteView implementation ---------------------------------------------------------------

    @Override
    public byte[] getBytes(DelegateHandle hDelegate, long ofStart, long cBytes, boolean fReverse) {
        ByteArrayHandle hBytes = (ByteArrayHandle) hDelegate;

        byte[] ab = hBytes.m_abValue;

        if (hBytes.getMutability() == Mutability.Constant &&
                ofStart == 0 && cBytes == ab.length && !fReverse) {
            return ab;
        }

        ab = Arrays.copyOfRange(ab, (int) ofStart, (int) (ofStart + cBytes));
        return fReverse ? reverseBytesInPlace(ab) : ab;
    }

    @Override
    public byte extractByte(DelegateHandle hDelegate, long of) {
        ByteArrayHandle hBytes = (ByteArrayHandle) hDelegate;

        return hBytes.m_abValue[(int) of];
    }

    @Override
    public void assignByte(DelegateHandle hDelegate, long of, byte bValue) {
        ByteArrayHandle hBytes = (ByteArrayHandle) hDelegate;

        hBytes.m_abValue[(int) of] = bValue;
    }

    // ----- ClassTemplate API ---------------------------------------------------------------------

    @Override
    public int invokePreInc(Frame frame, ObjectHandle hTarget, long lIndex, int iReturn) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;

        if (checkWriteInPlace(frame, hDelegate, lIndex, hDelegate.m_cSize) == Op.R_EXCEPTION) {
            return Op.R_EXCEPTION;
        }

        // we post increment to get the old value and check the range
        byte bValue = hDelegate.m_abValue[(int) lIndex]++;
        if (bValue == f_bMaxValue) {
            --hDelegate.m_abValue[(int) lIndex];
            return overflow(frame);
        }
        return frame.assignValue(iReturn, makeElementHandle(bValue + 1));
    }

    @Override
    public int invokePreDec(Frame frame, ObjectHandle hTarget, long lIndex, int iReturn) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;

        if (checkWriteInPlace(frame, hDelegate, lIndex, hDelegate.m_cSize) == Op.R_EXCEPTION) {
            return Op.R_EXCEPTION;
        }

        // we post decrement to get the old value and check the range
        byte bValue = hDelegate.m_abValue[(int) lIndex]--;
        if (bValue == f_bMinValue) {
            ++hDelegate.m_abValue[(int) lIndex];
            return overflow(frame);
        }
        return frame.assignValue(iReturn, makeElementHandle(bValue - 1));
    }

    @Override
    public int invokePostInc(Frame frame, ObjectHandle hTarget, long lIndex, int iReturn) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;

        if (checkWriteInPlace(frame, hDelegate, lIndex, hDelegate.m_cSize) == Op.R_EXCEPTION) {
            return Op.R_EXCEPTION;
        }

        byte bValue = hDelegate.m_abValue[(int) lIndex]++;
        if (bValue == f_bMaxValue) {
            hDelegate.m_abValue[(int) lIndex]--;
            return overflow(frame);
        }
        return frame.assignValue(iReturn, makeElementHandle(bValue));
    }

    @Override
    public int invokePostDec(Frame frame, ObjectHandle hTarget, long lIndex, int iReturn) {
        ByteArrayHandle hDelegate = (ByteArrayHandle) hTarget;

        if (checkWriteInPlace(frame, hDelegate, lIndex, hDelegate.m_cSize) == Op.R_EXCEPTION) {
            return Op.R_EXCEPTION;
        }

        byte bValue = hDelegate.m_abValue[(int) lIndex]--;
        if (bValue == f_bMinValue) {
            hDelegate.m_abValue[(int) lIndex]++;
            return overflow(frame);
        }
        return frame.assignValue(iReturn, makeElementHandle(bValue));
    }

    @Override
    public int callEquals(Frame frame, TypeComposition clazz,
                          ObjectHandle hValue1, ObjectHandle hValue2, int iReturn) {
        ByteArrayHandle h1 = (ByteArrayHandle) hValue1;
        ByteArrayHandle h2 = (ByteArrayHandle) hValue2;

        return frame.assignValue(iReturn,
                xBoolean.makeHandle(Arrays.equals(h1.m_abValue, h2.m_abValue)));
    }

    @Override
    public boolean compareIdentity(ObjectHandle hValue1, ObjectHandle hValue2) {
        if (!(hValue1 instanceof ByteArrayHandle h1) || !(hValue2 instanceof ByteArrayHandle h2)) {
            return false;
        }

        if (h1 == h2) {
            return true;
        }

        return h1.getMutability() == h2.getMutability()
            && h1.m_cSize == h2.m_cSize
            && Arrays.equals(h1.m_abValue, h2.m_abValue);
    }

    // ----- helper methods ------------------------------------------------------------------------

    /**
     * Create a ByteBuffer based on a section of the array.
     */
    public ByteBuffer wrap(ByteArrayHandle hTarget, int ofStart, int ofEnd) {
        return ByteBuffer.wrap(hTarget.m_abValue, ofStart, ofEnd);
    }

    /**
     * Reverse the specified byte array in place.
     *
     * @param abValue the byte array
     *
     * @return the same byte array
     */
    private static byte[] reverseBytesInPlace(byte[] abValue) {
        for (int lo = 0, hi = abValue.length - 1; lo < hi; ++lo, --hi) {
            byte b      = abValue[lo];
            abValue[lo] = abValue[hi];
            abValue[hi] = b;
        }
        return abValue;
    }

    /**
     * Allocate a larger backing array and copy the existing bytes into it.
     *
     * @param abValue  the current backing array
     * @param cSize    the required capacity in bytes, greater than the current array length
     *
     * @return the new backing array with room for additional growth
     */
    protected static byte[] grow(byte[] abValue, int cSize) {
        int cCapacity = calculateCapacity(abValue.length, cSize);

        byte[] abNew = new byte[cCapacity];
        System.arraycopy(abValue, 0, abNew, 0, abValue.length);
        return abNew;
    }

    /**
     * Resolve a fully readable range that stores one element per byte in this delegate's format.
     *
     * @return the backing handle, or {@code null} to use the List implementation
     */
    private ByteArrayHandle getSearchSource(DelegateHandle hTarget) {
        return getReadableSource(hTarget) instanceof ByteArrayHandle hBytes
                && hBytes.getTemplate() == this
                ? hBytes
                : null;
    }

    /**
     * Scan the range in logical order for a single byte.
     *
     * @return the first matching logical index, or {@code -1} if the byte is absent
     */
    private static int indexOfByte(byte[] ab, int ofFirst, int nStep, int cb, byte bValue, long ofFrom) {
        int of = Math.clamp(ofFrom, 0, cb);
        for (int ofByte = ofFirst + of * nStep; of < cb; ++of, ofByte += nStep) {
            if (ab[ofByte] == bValue) {
                return of;
            }
        }
        return -1;
    }

    /**
     * Search for a short sequence, with independent directions for the target and the needle.
     *
     * @return the first matching logical index, or {@code -1} if the sequence is absent
     */
    private static int indexOfShort(byte[] ab, int ofFirst, int nStep, int cb,
                                    byte[] abMatch, int ofNeedle, int nMatch, int cbMatch, int ofFrom) {
        // for short needles, check both ends before comparing the interior
        int  nLast  = cbMatch - 1;
        byte bFirst = abMatch[ofNeedle];
        byte bLast  = abMatch[ofNeedle + nLast * nMatch];

        Next:
        for (int of = ofFrom, ofEnd = cb - nLast; of < ofEnd; ++of) {
            int ofByte = ofFirst + of * nStep;
            if (ab[ofByte + nLast * nStep] == bLast && ab[ofByte] == bFirst) {
                for (int i = 1; i < nLast; ++i) {
                    if (ab[ofByte + i * nStep] != abMatch[ofNeedle + i * nMatch]) {
                        continue Next;
                    }
                }
                return of;
            }
        }
        return -1;
    }

    /**
     * Search for a longer sequence in linear time using Knuth-Morris-Pratt.
     *
     * @return the first matching logical index, or {@code -1} if the sequence is absent
     */
    private static int indexOfLong(byte[] ab, int ofFirst, int nStep, int cb,
                                   byte[] abMatch, int ofNeedle, int nMatch, int cbMatch, int ofFrom) {
        // Knuth-Morris-Pratt keeps repeated prefixes from making the search quadratic
        int[] anPrefix = new int[cbMatch];
        for (int i = 1, cMatch = 0; i < cbMatch; ++i) {
            cMatch = matchPrefix(abMatch, ofNeedle, nMatch, anPrefix, cMatch,
                    abMatch[ofNeedle + i * nMatch]);
            anPrefix[i] = cMatch;
        }

        for (int of = ofFrom, cMatch = 0; of < cb; ++of) {
            cMatch = matchPrefix(abMatch, ofNeedle, nMatch, anPrefix, cMatch,
                    ab[ofFirst + of * nStep]);
            if (cMatch == cbMatch) {
                return of + 1 - cMatch;
            }
        }
        return -1;
    }

    /**
     * Extend the current prefix match by one byte, using the prefix table to shorten it on a mismatch.
     *
     * @return the length of the matched prefix after consuming the byte
     */
    private static int matchPrefix(byte[] ab, int of, int nStep, int[] anPrefix, int cMatch, byte b) {
        while (cMatch > 0 && b != ab[of + cMatch * nStep]) {
            cMatch = anPrefix[cMatch - 1];
        }
        return b == ab[of + cMatch * nStep] ? cMatch + 1 : cMatch;
    }

    // ----- ObjectHandle --------------------------------------------------------------------------

    /**
     * Make an element handle for the specified value.
     */
    protected abstract ObjectHandle makeElementHandle(long lValue);

    /**
     * Make a canonical array handle.
     */
    public ByteArrayHandle makeHandle(byte[] ab, long cSize, Mutability mutability) {
        return new ByteArrayHandle(getCanonicalClass(), ab, cSize, mutability);
    }

    public static class ByteArrayHandle
            extends DelegateHandle {
        protected byte[] m_abValue;

        protected ByteArrayHandle(TypeComposition clazz, byte[] abValue,
                                  long cSize, Mutability mutability) {
            super(clazz, mutability);

            m_abValue = abValue;
            m_cSize   = cSize;
        }

        @Override
        public boolean makeImmutable() {
            if (isMutable()) {
                purgeUnusedSpace();
            }
            return super.makeImmutable();
        }

        /**
         * @return the number of bits represented by this handle
         */
        public long getBitCount() {
            return m_cSize * 8;
        }

        /**
         * @return the number of bytes needed for the specified number of elements
         */
        protected int getStorageSize(long cSize) {
            return (int) cSize;
        }

        /**
         * Grow the array if necessary and return its backing storage.
         */
        protected byte[] ensureSize(long cSize) {
            if (cSize > m_cSize) {
                ensureCapacity(cSize);
                m_cSize = cSize;
            }
            return m_abValue;
        }

        /**
         * Reserve space for the specified number of elements without changing the size.
         */
        protected void ensureCapacity(long cSize) {
            int cb = getStorageSize(cSize);
            if (cb > m_abValue.length) {
                m_abValue = grow(m_abValue, cb);
            }
        }

        @Override
        public boolean clear() {
            m_abValue = Handy.EMPTY_BYTE_ARRAY;
            m_cSize   = 0;
            return true;
        }

        protected void purgeUnusedSpace() {
            byte[] ab = m_abValue;
            int    c  = getStorageSize(m_cSize);
            if (ab.length != c) {
                byte[] abNew = new byte[c];
                System.arraycopy(ab, 0, abNew, 0, c);
                m_abValue = abNew;
            }
        }

        @Override
        public boolean checkAssign(ObjectHandle hValue) {
            ClassTemplate templateValue = hValue.getTemplate();
            return switch (getTemplate()) {
                case xRTBitDelegate     _ -> templateValue == xBit.ZERO.getTemplate();
                case xRTBooleanDelegate _ -> templateValue == xBoolean.TRUE.getTemplate();
                case xRTInt8Delegate    _ -> templateValue == xInt8.INSTANCE;
                case xRTUInt8Delegate   _ -> templateValue == xUInt8.INSTANCE;
                default                   -> super.checkAssign(hValue);
            };
        }

        @Override
        public int compareTo(ObjectHandle that) {
            byte[] abThis = m_abValue;
            int    cThis  = (int) m_cSize;
            byte[] abThat = ((ByteArrayHandle) that).m_abValue;
            int    cThat  = (int) ((ByteArrayHandle) that).m_cSize;

            if (cThis != cThat) {
                return cThis - cThat;
            }

            for (int i = 0; i < cThis; i++) {
                int iDiff = abThis[i] - abThat[i];
                if (iDiff != 0) {
                    return iDiff;
                }
            }
            return 0;
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(m_abValue);
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof ByteArrayHandle that
                && Arrays.equals(this.m_abValue, that.m_abValue);
        }
    }

    private final byte f_bMinValue;
    private final byte f_bMaxValue;
}
