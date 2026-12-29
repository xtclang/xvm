package org.xvm.runtime.template._native.collections.arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Op;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.ClassComposition;
import org.xvm.runtime.ClassTemplate;
import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;

import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template.numbers.xUInt8;

import org.xvm.runtime.template._native.collections.arrays.xRTSlicingDelegate.SliceHandle;

/**
 * The native {@code RTViewFromBit<Byte>} implementation.
 */
public class xRTViewFromBitToByte
        extends xRTViewFromBit {
    public static xRTViewFromBitToByte INSTANCE;

    public xRTViewFromBitToByte(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public TypeConstant getCanonicalType() {
        ConstantPool pool = pool();
        return pool.ensureParameterizedTypeConstant(
                getInceptionClassConstant().getType(), pool.typeByte());
    }

    @Override
    public DelegateHandle createBitViewDelegate(DelegateHandle hSource, Mutability mutability) {
        ClassComposition clzView = getCanonicalClass();
        if (hSource instanceof SliceHandle hSlice) {
            // bits.slice().asByteArray() -> bits.asByteArray().slice()
            ViewHandle hView = new ViewHandle(clzView, hSlice.f_hSource, 8, mutability);

            return slice(hView, hSlice.f_ofStart / 8, hSlice.m_cSize / 8, hSlice.f_fReverse);
        }

        if (hSource instanceof ByteBasedBitView.ViewHandle hBits
                && hBits.f_hSource.getTemplate() instanceof xRTUInt8Delegate) {
            // bytes.asBitArray().asByteArray() must reverse slices in byte order
            return new ViewHandle(clzView, hBits.f_hSource, 1, mutability);
        }

        if (hSource.getTemplate() instanceof ByteView) {
            return new ViewHandle(clzView, hSource, 8, mutability);
        }

        throw new UnsupportedOperationException();
    }

    /**
     * View each pair of packed nibbles as a single byte.
     */
    public DelegateHandle createNibbleViewDelegate(DelegateHandle hSource, Mutability mutability) {
        return new ViewHandle(getCanonicalClass(), hSource, 2, mutability);
    }

    // ----- RTDelegate API ------------------------------------------------------------------------

    @Override
    protected DelegateHandle createCopyImpl(DelegateHandle hTarget, Mutability mutability,
                                            long ofStart, long cSize, boolean fReverse) {
        byte[] ab = ((ViewHandle) hTarget).copyBytes(ofStart, cSize, fReverse, mutability);
        return xRTUInt8Delegate.INSTANCE.makeHandle(ab, cSize, mutability);
    }

    @Override
    protected int extractArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex, int iReturn) {
        ViewHandle     hView   = (ViewHandle) hTarget;
        DelegateHandle hSource = hView.f_hSource;
        ClassTemplate  tSource = hSource.getTemplate();

        if (tSource instanceof ByteView tView) {
            // the underlying delegate is a BitView, which is a ByteView
            return frame.assignValue(iReturn,
                    xUInt8.INSTANCE.makeJavaLong(tView.extractByte(hSource, lIndex)));
        }

        throw new UnsupportedOperationException();
    }

    @Override
    public int assignArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex,
                                    ObjectHandle hValue) {
        ViewHandle     hView   = (ViewHandle) hTarget;
        DelegateHandle hSource = hView.f_hSource;
        ClassTemplate  tSource = hSource.getTemplate();

        if (tSource instanceof ByteView tView) {
            // the underlying delegate is a BitView, which is a ByteView
            tView.assignByte(hSource, lIndex, (byte) ((JavaLong) hValue).getValue());
            return Op.R_NEXT;
        }

        throw new UnsupportedOperationException();
    }
}
