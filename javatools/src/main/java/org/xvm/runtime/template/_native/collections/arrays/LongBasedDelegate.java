package org.xvm.runtime.template._native.collections.arrays;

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

import org.xvm.runtime.template.numbers.xNibble;
import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template.numbers.xInt16;
import org.xvm.runtime.template.numbers.xInt32;
import org.xvm.runtime.template.numbers.xInt128;
import org.xvm.runtime.template.numbers.xInt64;
import org.xvm.runtime.template.numbers.xUInt16;
import org.xvm.runtime.template.numbers.xUInt32;
import org.xvm.runtime.template.numbers.xUInt128;
import org.xvm.runtime.template.numbers.xUInt64;

import org.xvm.util.Handy;

/**
 * A base class for native ArrayDelegate implementations based on long arrays.
 */
public abstract class LongBasedDelegate
        extends xRTDelegate
        implements BitView {
    protected LongBasedDelegate(Container container, ClassStructure structure,
                                int nBitsPerValue, boolean fSigned) {
        super(container, structure, false);

        // note: assumption is that all bit counts are a power of two
        assert Integer.bitCount(nBitsPerValue) == 1;

        f_nBitsPerValue  = nBitsPerValue;
        f_nValuesPerLong = 64 / nBitsPerValue;
        f_nIndexShift    = Integer.numberOfTrailingZeros(f_nValuesPerLong);
        f_nIndexMask     = f_nValuesPerLong - 1;
        f_lValueMask     = -1L >>> (64 - f_nBitsPerValue);
        f_lSignBit       = 1L << (f_nBitsPerValue - 1);
        f_fSigned        = fSigned;
    }

    @Override
    public DelegateHandle createDelegate(Container container, TypeConstant typeElement, int cCapacity,
                                         ObjectHandle[] ahContent, Mutability mutability) {
        long[] alValue = new long[storage(cCapacity)];
        int    cSize   = ahContent.length;

        for (int i = 0; i < cSize; i++) {
            setValue(alValue, i, ((JavaLong) ahContent[i]).getValue());
        }
        return makeHandle(alValue, cSize, mutability);
    }

    // ----- RTDelegate API ------------------------------------------------------------------------

    @Override
    public DelegateHandle fill(DelegateHandle hTarget, int cSize, ObjectHandle hValue) {
        assert cSize > 0;

        LongArrayHandle hDelegate = (LongArrayHandle) hTarget;
        long[]          al        = hDelegate.m_alValue;
        long            lValue    = ((JavaLong) hValue).getValue();

        for (int i = 0; i < cSize; i++) {
            setValue(al, i, lValue);
        }

        // null out the tail
        int cStore = storage(cSize);
        for (int i = cSize, c = cStore * f_nValuesPerLong; i < c; i++) {
            setValue(al, i, 0);
        }

        if (cStore < al.length) {
            Arrays.fill(al, cStore, al.length, 0);
        }

        hDelegate.m_cSize = cSize;
        return hDelegate;
    }

    @Override
    public int getPropertyCapacity(Frame frame, ObjectHandle hTarget, int iReturn) {
        LongArrayHandle hDelegate = (LongArrayHandle) hTarget;

        return frame.assignValue(iReturn,
                xInt64.makeHandle((long) hDelegate.m_alValue.length * f_nValuesPerLong));
    }

    @Override
    public int setPropertyCapacity(Frame frame, ObjectHandle hTarget, long nCapacity) {
        LongArrayHandle hDelegate = (LongArrayHandle) hTarget;

        long[] alOld = hDelegate.m_alValue;
        long   cSize = hDelegate.m_cSize;

        if (nCapacity < cSize) {
            return frame.raiseException(
                xException.illegalArgument(frame, "Capacity cannot be less then size"));
        }

        // for now, no trimming
        int nNew = storage((int) nCapacity);
        int nOld = storage(alOld.length);
        if (nNew > nOld) {
            long[] alNew = new long[nNew];
            System.arraycopy(alOld, 0, alNew, 0, alOld.length);
            hDelegate.m_alValue = alNew;
        }
        return Op.R_NEXT;
    }

    @Override
    protected DelegateHandle createCopyImpl(DelegateHandle hTarget, Mutability mutability,
                                            long ofStart, long cSize, boolean fReverse) {
        LongArrayHandle hDelegate = (LongArrayHandle) hTarget;

        long[] alOld = hDelegate.m_alValue;
        long[] alNew;
        if (cSize > 0 && (ofStart & f_nIndexMask) == 0) {
            int nStart = valueIndex(ofStart);
            alNew = Arrays.copyOfRange(alOld, nStart, nStart + storage(cSize));
            if (fReverse) {
                alNew = reverse(alNew, (int) cSize);
            } else if ((cSize & f_nIndexMask) != 0) {
                // clear values past the end of the slice so they don't affect equality
                // or become visible if the copy grows
                alNew[alNew.length - 1] &= -1L << shiftCount(cSize - 1);
            }
        } else {
            alNew = new long[storage(cSize)];
            long iSrc  = fReverse ? ofStart + cSize - 1 : ofStart;
            int  iStep = fReverse ? -1 : 1;
            for (long iDest = 0; iDest < cSize; ++iDest) {
                setValue(alNew, iDest, getValue(alOld, iSrc));
                iSrc += iStep;
            }
        }

        return new LongArrayHandle(hDelegate.getComposition(), alNew, cSize, mutability);
    }

    @Override
    protected int extractArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex, int iReturn) {
        LongArrayHandle hDelegate = (LongArrayHandle) hTarget;

        return frame.assignValue(iReturn, makeElementHandle(getValue(hDelegate.m_alValue, lIndex)));
    }

    @Override
    protected int assignArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex,
                                       ObjectHandle hValue) {
        LongArrayHandle hDelegate = (LongArrayHandle) hTarget;
        long[]          alValue   = hDelegate.ensureSize(lIndex + 1);

        setValue(alValue, lIndex, ((JavaLong) hValue).getValue());
        return Op.R_NEXT;
    }

    @Override
    protected void insertElementImpl(DelegateHandle hTarget, ObjectHandle hElement, long lIndex) {
        LongArrayHandle hDelegate = (LongArrayHandle) hTarget;
        long            cSize     = hDelegate.m_cSize;
        long[]          alValue   = hDelegate.m_alValue;

        if (cSize == alValue.length) {
            alValue = hDelegate.m_alValue = grow(hDelegate.m_alValue, storage(cSize) + 1);
        }
        hDelegate.m_cSize++;

        if (lIndex < cSize) {
            // move over
            for (long i = cSize; i >= lIndex; --i) {
                setValue(alValue, i + 1, getValue(alValue, i));
            }
        } else {
            assert lIndex == cSize;
        }
        setValue(alValue, lIndex, ((JavaLong) hElement).getValue());
    }

    @Override
    protected void deleteElementImpl(DelegateHandle hTarget, long lIndex) {
        LongArrayHandle hDelegate = (LongArrayHandle) hTarget;
        long            cSize     = hDelegate.m_cSize;
        long[]          alValue   = hDelegate.m_alValue;

        if (lIndex < cSize - 1) {
            // TODO: improve naive implementation below by changing a long at the time
            for (long i = lIndex + 1; i < cSize; i++) {
                setValue(alValue, i - 1, getValue(alValue, i));
            }
        }

        alValue[(int) --hDelegate.m_cSize] = 0;
    }

    @Override
    protected void deleteRangeImpl(DelegateHandle hTarget, long lIndex, long cDelete) {
        LongArrayHandle hDelegate = (LongArrayHandle) hTarget;
        long            cSize     = hDelegate.m_cSize;
        long[]          alValue   = hDelegate.m_alValue;

        if (lIndex < cSize - cDelete) {
            // TODO: improve naive implementation below by changing a long at the time
            for (long i = lIndex + cDelete; i < cSize; i++) {
                setValue(alValue, i - cDelete, getValue(alValue, i));
            }
        }

        for (long i = cSize - cDelete; i < cSize; i++) {
            setValue(alValue, i, 0);
        }
        hDelegate.m_cSize -= cDelete;
    }

    /**
     * @return an ObjectHandle representing specified value
     */
    protected abstract ObjectHandle makeElementHandle(long lValue);

    // ----- BitView implementation ----------------------------------------------------------------

    @Override
    public byte[] getBits(DelegateHandle hDelegate, long ofStart, long cBits, boolean fReverse) {
        LongArrayHandle hLongs = (LongArrayHandle) hDelegate;

        byte[] abBits = extractBits(hLongs.m_alValue, ofStart, cBits);
        if (fReverse) {
            abBits = BitBasedDelegate.reverseBits(abBits, cBits);
        }
        return abBits;
    }

    @Override
    public boolean extractBit(DelegateHandle hDelegate, long of) {
        LongArrayHandle hLongs = (LongArrayHandle) hDelegate;

        return getBit(hLongs.m_alValue, of);
    }

    @Override
    public void assignBit(DelegateHandle hDelegate, long of, boolean fBit) {
        LongArrayHandle hLongs = (LongArrayHandle) hDelegate;

        setBit(hLongs.m_alValue, of, fBit);
    }

    // ----- ByteView implementation ---------------------------------------------------------------

    @Override
    public byte[] getBytes(DelegateHandle hDelegate, long ofStart, long cBytes, boolean fReverse) {
        return getBits(hDelegate, ofStart * 8, cBytes * 8, fReverse);
    }

    @Override
    public byte extractByte(DelegateHandle hDelegate, long of) {
        LongArrayHandle hLongs = (LongArrayHandle) hDelegate;

        return getByte(hLongs.m_alValue, of);
    }

    @Override
    public void assignByte(DelegateHandle hDelegate, long of, byte bValue) {
        LongArrayHandle hLongs = (LongArrayHandle) hDelegate;

        setByte(hLongs.m_alValue, of, bValue);
    }

    // ----- ClassTemplate API ---------------------------------------------------------------------

    @Override
    public int callEquals(Frame frame, TypeComposition clazz,
                          ObjectHandle hValue1, ObjectHandle hValue2, int iReturn) {
        LongArrayHandle h1 = (LongArrayHandle) hValue1;
        LongArrayHandle h2 = (LongArrayHandle) hValue2;

        if (h1 == h2) {
            return frame.assignValue(iReturn, xBoolean.TRUE);
        }
        if (h1.m_cSize != h2.m_cSize) {
            return frame.assignValue(iReturn, xBoolean.FALSE);
        }

        // this is slightly incorrect; it assumes that we always trim the tail
        int cStore = storage(h1.m_cSize);
        return frame.assignValue(iReturn, xBoolean.makeHandle(
                Arrays.equals(h1.m_alValue, 0, cStore, h2.m_alValue, 0, cStore)));
    }

    @Override
    public boolean compareIdentity(ObjectHandle hValue1, ObjectHandle hValue2) {
        if (!(hValue1 instanceof LongArrayHandle h1) || !(hValue2 instanceof LongArrayHandle h2)) {
            return false;
        }

        if (h1 == h2) {
            return true;
        }

        return h1.getMutability() == h2.getMutability()
            && h1.m_cSize == h2.m_cSize
            && Arrays.equals(h1.m_alValue, h2.m_alValue);
    }

    // ----- helper methods ------------------------------------------------------------------------

    /**
     * Reverse the array of longs represented by the specified array.
     *
     * @param alValue  the long array
     * @param cSize    the actual number of values held by the array
     */
    public long[] reverse(long[] alValue, int cSize) {
        long[] alValueR = new long[cSize];
        for (int i = 0; i < cSize; i++) {
            setValue(alValueR, cSize - 1 - i, getValue(alValue, i));
        }
        return alValueR;
    }

    public static long[] grow(long[] alValue, int cNew) {
        int cCapacity = calculateCapacity(alValue.length, cNew);

        long[] alNew = new long[cCapacity];
        System.arraycopy(alValue, 0, alNew, 0, alValue.length);
        return alNew;
    }

    /**
     * Calculate the size of a long array to represent an array of values.
     *
     * @param cValues  the number of values to store
     *
     * @return the long array size
     */
    protected int storage(long cValues) {
        return (int) ((cValues - 1) / f_nValuesPerLong + 1);
    }

    /**
     * Get a value in the specified array of longs.
     *
     * @param alValue  the long array
     * @param lIndex   the value index
     *
     * @return the value as a long
     */
    protected long getValue(long[] alValue, long lIndex) {
        long l = (alValue[valueIndex(lIndex)] >>> shiftCount(lIndex)) & f_lValueMask;
        if (f_fSigned && (l & f_lSignBit) != 0) {
            // extend the sign
            l |= ~f_lValueMask;
        }
        return l;
    }

    /**
     * Set or clear a bit in the specified array of longs.
     *
     * @param alValue  the long array
     * @param lIndex   the value index
     * @param lValue   the value
     */
    protected void setValue(long[] alValue, long lIndex, long lValue) {
        int  nIndex = valueIndex(lIndex);
        int  cShift = shiftCount(lIndex);
        long lMask  = f_lValueMask << cShift;

        alValue[nIndex] = alValue[nIndex] & ~lMask | ((lValue & f_lValueMask) << cShift);
    }

    /**
     * Calculate an index of the specified value index in the long array.
     *
     * @param lIndex  the value index
     *
     * @return the index into the long array
     */
    private int valueIndex(long lIndex) {
        return (int) (lIndex >>> f_nIndexShift);
    }

    /**
     * Calculate a shift count for the specified index.
     *
     * @param lIndex   the value index
     *
     * @return the mask
     */
    private int shiftCount(long lIndex) {
        return 64 - f_nBitsPerValue * ((((int) lIndex) & f_nIndexMask) + 1);
    }

    /**
     * Get a byte in the specified array of longs.
     *
     * @param alValue  the long array
     * @param of       the byte index
     *
     * @return the byte value
     */
    protected static byte getByte(long[] alValue, long of) {
        int ixVal  = (int) (of / 8);
        int ofByte = 7 - (int) (of & 7);

        return (byte) (alValue[ixVal] >>> (ofByte * 8) & 0xFF);
    }

    /**
     * Set a byte in the specified array of longs.
     *
     * @param alValue  the long array
     * @param of       the byte index
     * @param bValue   the byte value
     */
    protected static void setByte(long[] alValue, long of, byte bValue) {
        int  ixVal  = (int) (of / 8);
        int  ofByte = 7 - (int) (of & 7);
        long lMask  = 0xFFL << (ofByte * 8);

        alValue[ixVal] = alValue[ixVal] & ~lMask | (bValue & 0xFFL) << (ofByte * 8);
    }

    /**
     * Extract an array of bits from the specified array of longs.
     *
     * @param alValue  the long array
     * @param ofStart  the starting bit index
     * @param cBits    the number of bits to extract
     *
     * @return the byte array for the bits
     */
    protected static byte[] extractBits(long[] alValue, long ofStart, long cBits) {
        int    cBytes = BitBasedDelegate.storage(cBits);
        byte[] abBits = new byte[cBytes];
        int    ofDest = 0;

        if (ofStart % 64 == 0) {
            int ixSource = (int) (ofStart / 64);
            int cVals    = (int) (cBits / 64);

            for (int i = 0; i < cVals; i++, ofDest += 8) {
                Handy.toByteArray(alValue[ixSource + i], abBits, ofDest);
            }
            if (cBits % 64 == 0) {
                return abBits;
            }

            // fill the tail
            ofStart = ofStart + cVals * 64L;
            cBits   = cBits % 64;
        }

        for (long i = 0; i < cBits; i++) {
            BitBasedDelegate.setBit(abBits, ofDest * 8L + i, getBit(alValue, ofStart + i));
        }
        return abBits;
    }

    /**
     * Get a bit in the specified array of longs.
     *
     * @param alValue  the long array
     * @param lIndex   the bit index
     *
     * @return true iff the bit is set
     */
    protected static boolean getBit(long[] alValue, long lIndex) {
        return (alValue[bitIndex(lIndex)] & bitMask(lIndex)) != 0;
    }

    /**
     * Set or clear a bit in the specified array of longs.
     *
     * @param alValue  the long array
     * @param lIndex   the bit index
     * @param fSet     true if the bit is to be set; false for clear
     */
    protected static void setBit(long[] alValue, long lIndex, boolean fSet) {
        if (fSet) {
            alValue[bitIndex(lIndex)] |= bitMask(lIndex);
        } else {
            alValue[bitIndex(lIndex)] &= ~bitMask(lIndex);
        }
    }

    /**
     * Calculate an index of the specified bit in the long array.
     *
     * @param lBit  the bit index
     *
     * @return the long-array index
     */
    protected static int bitIndex(long lBit) {
        return (int) (lBit / 64);
    }

    /**
     * Calculate a mask of the specified bit in the long array at {@link #bitIndex(long)}.
     *
     * @param lBit  the bit index
     *
     * @return the mask
     */
    protected static long bitMask(long lBit) {
        return 0x8000_0000_0000_0000L >>> (lBit & 0x3F);
    }

    // ----- handle --------------------------------------------------------------------------------

    public LongArrayHandle makeHandle(long[] alValue, long cSize, Mutability mutability) {
        return new LongArrayHandle(getCanonicalClass(), alValue, cSize, mutability);
    }

    /**
     * Array delegate handle based on a java long array.
     */
    public static class LongArrayHandle
            extends DelegateHandle {
        protected long[] m_alValue;

        protected LongArrayHandle(TypeComposition clazz, long[] alValue, long cValues,
                                  Mutability mutability) {
            super(clazz, mutability);

            m_alValue = alValue;
            m_cSize   = cValues;
        }

        @Override
        public boolean makeImmutable() {
            if (isMutable()) {
                purgeUnusedSpace();
            }
            return super.makeImmutable();
        }

        @Override
        public boolean clear() {
            m_alValue = new long[getStorageSize(0)];
            m_cSize   = 0;
            return true;
        }

        /**
         * @return the number of longs occupied by the elements of this array
         */
        private int getStorageSize(long cSize) {
            return getTemplate() instanceof LongBasedDelegate delegateLong
                    ? delegateLong.storage(cSize)
                    : (int) cSize * 2;
        }

        /**
         * Grow the delegate if necessary to hold at least the specified number of elements.
         *
         * @return the backing array
         */
        protected long[] ensureSize(long cSize) {
            if (cSize > m_cSize) {
                ensureCapacity(cSize);
                m_cSize = cSize;
            }
            return m_alValue;
        }

        /**
         * Reserve space for the specified number of elements without changing the size.
         */
        protected void ensureCapacity(long cSize) {
            int cLongs = getStorageSize(cSize);
            if (cLongs > m_alValue.length) {
                m_alValue = grow(m_alValue, cLongs);
            }
        }

        protected void purgeUnusedSpace() {
            long[] al = m_alValue;
            int    c  = getStorageSize(m_cSize);
            if (al.length != c) {
                long[] alNew = new long[c];
                System.arraycopy(al, 0, alNew, 0, c);
                m_alValue = alNew;
            }
        }

        @Override
        public boolean checkAssign(ObjectHandle hValue) {
            ClassTemplate templateValue = hValue.getTemplate();
            return switch (getTemplate()) {
                case xRTInt16Delegate   _ -> templateValue == xInt16.INSTANCE;
                case xRTUInt16Delegate  _ -> templateValue == xUInt16.INSTANCE;
                case xRTInt32Delegate   _ -> templateValue == xInt32.INSTANCE;
                case xRTUInt32Delegate  _ -> templateValue == xUInt32.INSTANCE;
                case xRTInt64Delegate   _ -> templateValue == xInt64.INSTANCE;
                case xRTUInt64Delegate  _ -> templateValue == xUInt64.INSTANCE;
                case xRTInt128Delegate  _ -> templateValue == xInt128.INSTANCE;
                case xRTUInt128Delegate _ -> templateValue == xUInt128.INSTANCE;
                case xRTNibbleDelegate _  -> templateValue == xNibble.INSTANCE;
                default                   -> hValue.getType().isA(getElementType());
            };
        }

        @Override
        public int compareTo(ObjectHandle that) {
            long[] alThis = m_alValue;
            long   cThis  = m_cSize;
            long[] alThat = ((LongArrayHandle) that).m_alValue;
            long   cThat  = ((LongArrayHandle) that).m_cSize;

            if (cThis != cThat) {
                return (int) (cThis - cThat);
            }

            int c = getStorageSize(cThis);
            for (int i = 0; i < c; i++) {
                long iDiff = alThis[i] - alThat[i];
                if (iDiff != 0) {
                    return iDiff < 0 ? -1 : 1;
                }
            }
            return 0;
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(m_alValue);
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof LongArrayHandle that
                && Arrays.equals(this.m_alValue, that.m_alValue);
        }
    }

    // ----- constants -----------------------------------------------------------------------------

    protected final int     f_nBitsPerValue;  // for Int16: 16
    protected final int     f_nValuesPerLong; // for Int16: 4
    protected final int     f_nIndexShift;    // for Int16: 2
    protected final int     f_nIndexMask;     // for Int16: 3
    protected final long    f_lValueMask;     // for Int16: 0x0000_0000_0000_FFFF
    protected final long    f_lSignBit;       // for Int16: 0x0000_0000_0000_8000
    protected final boolean f_fSigned;        // for Int16: true
}
