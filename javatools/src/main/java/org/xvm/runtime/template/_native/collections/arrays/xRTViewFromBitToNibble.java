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

import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template._native.collections.arrays.xRTSlicingDelegate.SliceHandle;
import org.xvm.runtime.template.numbers.xNibble;

/**
 * The native {@code RTViewFromBit<Nibble>} implementation.
 */
public class xRTViewFromBitToNibble
        extends xRTViewFromBit {
    public static xRTViewFromBitToNibble INSTANCE;

    public xRTViewFromBitToNibble(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public TypeConstant getCanonicalType() {
        ConstantPool pool = pool();
        return pool.ensureParameterizedTypeConstant(
                getInceptionClassConstant().getType(), pool.typeNibble());
    }

    @Override
    public DelegateHandle createBitViewDelegate(DelegateHandle hSource,
                                                Mutability mutability) {
        ClassComposition clzView = getCanonicalClass();
        if (hSource instanceof SliceHandle hSlice) {
            // bits.slice().asNibbleArray() -> bits.asNibbleArray().slice()
            ViewHandle hView = new ViewHandle(clzView, hSlice.f_hSource, 4, mutability);

            return slice(hView, hSlice.f_ofStart / 4, hSlice.m_cSize / 4, hSlice.f_fReverse);
        }
        return new ViewHandle(clzView, hSource, 4, mutability);
    }

    // ----- RTDelegate API ------------------------------------------------------------------------

    @Override
    protected DelegateHandle createCopyImpl(DelegateHandle hTarget, Mutability mutability,
                                            long ofStart, long cSize, boolean fReverse) {
        ViewHandle     hView   = (ViewHandle) hTarget;
        DelegateHandle hSource = hView.f_hSource;
        ClassTemplate  tSource = hSource.getTemplate();

        if (tSource instanceof ByteView tView) {
            byte[] anValue = new byte[(int) cSize];
            for (int i = 0; i < cSize; i++) {
                long lIndex = ofStart + (fReverse ? cSize - 1 - i : i);
                anValue[i] = extractNibble(tView, hSource, lIndex);
            }
            return xRTNibbleDelegate.INSTANCE.packHandle(anValue, mutability);
        }

        throw new UnsupportedOperationException();
    }

    @Override
    protected int extractArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex, int iReturn) {
        ViewHandle     hView   = (ViewHandle) hTarget;
        DelegateHandle hSource = hView.f_hSource;
        ClassTemplate  tSource = hSource.getTemplate();

        if (tSource instanceof ByteView tView) {
            // the underlying delegate is a BitView, which is a ByteView
            return frame.assignValue(iReturn,
                    xNibble.INSTANCE.makeJavaLong(extractNibble(tView, hSource, lIndex)));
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
            int nNibble = (int) ((ObjectHandle.JavaLong) hValue).getValue();

            // the underlying delegate is a BitView, which is a ByteView
            int bValue = tView.extractByte(hSource, lIndex / 2) & 0xFF;
            if (lIndex % 2 == 0) {
                bValue = bValue & 0x0F | (nNibble << 4);
            } else {
                bValue = bValue & 0xF0 | nNibble;
            }
            tView.assignByte(hSource, lIndex / 2, (byte) bValue);
            return Op.R_NEXT;
        }

        throw new UnsupportedOperationException();
    }

    /**
     * @return the high or low nibble at the specified nibble index
     */
    private static byte extractNibble(ByteView view, DelegateHandle hSource, long lIndex) {
        int nByte = view.extractByte(hSource, lIndex / 2) & 0xFF;
        return (byte) (lIndex % 2 == 0 ? nByte >>> 4 : nByte & 0xF);
    }
}
