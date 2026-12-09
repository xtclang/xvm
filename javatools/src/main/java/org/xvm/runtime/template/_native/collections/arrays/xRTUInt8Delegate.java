package org.xvm.runtime.template._native.collections.arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Op;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;

import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.collections.xArray;
import org.xvm.runtime.template.collections.xArray.ArrayHandle;
import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template._native.collections.arrays.xRTSlicingDelegate.SliceHandle;

import org.xvm.runtime.template.numbers.xUInt8;

/**
 * Native {@code RTDelegate<Byte>} implementation.
 */
public class xRTUInt8Delegate
        extends ByteBasedDelegate
        implements ByteView {
    public static xRTUInt8Delegate INSTANCE;

    public xRTUInt8Delegate(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, (byte) 0, (byte) 0xFF);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void initNative() {
    }

    @Override
    public TypeConstant getCanonicalType() {
        ConstantPool pool = pool();
        return pool.ensureParameterizedTypeConstant(
                getInceptionClassConstant().getType(),
                pool.typeByte());
    }

    @Override
    protected ObjectHandle makeElementHandle(long lValue) {
        return xUInt8.INSTANCE.makeJavaLong(lValue);
    }

    /**
     * Obtain an array of bytes from the specified ByteArrayHandle.
     */
    public static byte[] getBytes(ByteArrayHandle hDelegate) {
        return INSTANCE.getBytes(hDelegate, 0, hDelegate.m_cSize, false);
    }

    /**
     * Native optimization of the {@code Array addAll(Iterable<Element> values)} method when
     * {@code values} is an {@code Array}.
     *
     * @param hTarget  the destination array
     * @param hSource  the array or slice to append
     *
     * @return the frame result, or {@link Op#R_FALLBACK} when either range requires element access
     */
    public static int invokeAppendBytes(Frame frame, ArrayHandle hTarget, ArrayHandle hSource, int iReturn) {
        DelegateHandle  hDest      = hTarget.m_hDelegate;
        DelegateHandle  hSrc       = hSource.m_hDelegate;
        ByteArrayHandle hDestBytes = getSource(hDest);
        ByteArrayHandle hSrcBytes  = getSource(hSrc);

        if (hDestBytes == null || hSrcBytes == null) {
            return Op.R_FALLBACK;
        }

        long cbTotal = hDest.m_cSize + hSrc.m_cSize;
        if (cbTotal > Integer.MAX_VALUE) {
            return frame.raiseException(xException.illegalArgument(frame,
                    "Invalid array size: " + cbTotal));
        }

        Mutability mutability = hTarget.getMutability();
        if (mutability == Mutability.Mutable) {
            byte[] ab = hDestBytes.m_abValue;
            if (cbTotal > ab.length) {
                ab = grow(ab, (int) cbTotal);
            }
            copyTo(hSrc, hSrcBytes.m_abValue, ab, (int) hDest.m_cSize);
            hDestBytes.m_abValue = ab;
            hDestBytes.m_cSize   = cbTotal;
            return frame.assignValue(iReturn, hTarget);
        }

        byte[] ab = new byte[(int) cbTotal];
        copyTo(hDest, hDestBytes.m_abValue, ab, 0);
        copyTo(hSrc, hSrcBytes.m_abValue, ab, (int) hDest.m_cSize);
        return frame.assignValue(iReturn, xArray.makeByteArrayHandle(ab, mutability));
    }

    /**
     * Resolve the packed storage for an array or a slice with a fully readable range.
     *
     * @return the backing byte delegate, or {@code null} if the native operation must fall back
     */
    private static ByteArrayHandle getSource(DelegateHandle hTarget) {
        return getReadableSource(hTarget) instanceof ByteArrayHandle hBytes
                && hBytes.getTemplate() == INSTANCE
                ? hBytes
                : null;
    }

    /**
     * Copy a validated source range in logical order to a contiguous destination range.
     */
    private static void copyTo(DelegateHandle hSrc, byte[] abSrc, byte[] abDst, int ofDst) {
        int cb    = (int) hSrc.m_cSize;
        int ofSrc = 0;
        if (hSrc instanceof SliceHandle hSlice) {
            ofSrc = (int) hSlice.f_ofStart;
            if (hSlice.f_fReverse) {
                for (int i = 0, ofByte = ofSrc + cb - 1; i < cb; ++i, --ofByte) {
                    abDst[ofDst + i] = abSrc[ofByte];
                }
                return;
            }
        }
        System.arraycopy(abSrc, ofSrc, abDst, ofDst, cb);
    }
}
