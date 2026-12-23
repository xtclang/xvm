package org.xvm.runtime.template._native.collections.arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Op;

import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;

import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template._native.collections.arrays.LongBasedDelegate.LongArrayHandle;
import org.xvm.runtime.template._native.collections.arrays.xRTSlicingDelegate.SliceHandle;

/**
 * Native views of a byte array as big-endian UInt64 or UInt128 values.
 */
public abstract class xRTViewFromByteToUInt
        extends xRTViewFromByte {
    protected xRTViewFromByteToUInt(Container container, ClassStructure structure, int cBytes) {
        super(container, structure, false);

        f_cBytes = cBytes;
    }

    public int getBytesPerElement() {
        return f_cBytes;
    }

    public DelegateHandle createByteView(DelegateHandle hSource, Mutability mutability) {
        // keep the byte slice intact; it may be unaligned or reverse the bytes within each word
        return new ViewHandle(getCanonicalClass(), hSource, hSource.m_cSize / f_cBytes, mutability);
    }

    @Override
    protected DelegateHandle createCopyImpl(DelegateHandle hTarget, Mutability mutability,
                                            long ofStart, long cSize, boolean fReverse) {
        DelegateHandle hSource = ((ViewHandle) hTarget).f_hSource;
        long[]         alValue = new long[(int) cSize * (f_cBytes / Long.BYTES)];
        for (int i = 0, iDest = 0; i < cSize; i++) {
            long of = (ofStart + (fReverse ? cSize - 1 - i : i)) * f_cBytes;
            for (int offset = 0; offset < f_cBytes; offset += Long.BYTES) {
                alValue[iDest++] = readLong(hSource, of + offset);
            }
        }

        xRTDelegate template = getArrayTemplate(hTarget.getElementType());
        return new LongArrayHandle(template.getCanonicalClass(), alValue, cSize, mutability);
    }

    @Override
    protected int extractArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex,
                                        int iReturn) {
        DelegateHandle hSource = ((ViewHandle) hTarget).f_hSource;
        return frame.assignValue(iReturn, readValue(hSource, lIndex * f_cBytes));
    }

    @Override
    protected int assignArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex,
                                       ObjectHandle hValue) {
        if (lIndex >= hTarget.m_cSize) {
            return frame.raiseException(xException.outOfBounds(frame, lIndex, hTarget.m_cSize));
        }

        DelegateHandle hSource = ((ViewHandle) hTarget).f_hSource;
        writeValue(hSource, lIndex * f_cBytes, hValue);
        return Op.R_NEXT;
    }

    protected abstract ObjectHandle readValue(DelegateHandle hSource, long of);

    protected abstract void writeValue(DelegateHandle hSource, long of, ObjectHandle hValue);

    protected static long readLong(DelegateHandle hSource, long of) {
        DelegateHandle hBytes = hSource instanceof SliceHandle hSlice ? hSlice.f_hSource : hSource;
        ByteView       view   = (ByteView) hBytes.getTemplate();
        int            step   = hSource.step();
        long           index  = hSource.firstIndex() + of * step;
        long           value  = 0;
        for (int i = 0; i < 8; i++, index += step) {
            value = value << 8 | (view.extractByte(hBytes, index) & 0xFF);
        }
        return value;
    }

    protected static void writeLong(DelegateHandle hSource, long of, long value) {
        DelegateHandle hBytes = hSource instanceof SliceHandle hSlice ? hSlice.f_hSource : hSource;
        ByteView       view   = (ByteView) hBytes.getTemplate();
        int            step   = hSource.step();
        long           index  = hSource.firstIndex() + of * step;
        for (int shift = 56; shift >= 0; shift -= 8, index += step) {
            view.assignByte(hBytes, index, (byte) (value >>> shift));
        }
    }

    private final int f_cBytes;
}
