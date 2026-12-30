package org.xvm.runtime.template._native.collections.arrays;

import org.xvm.asm.ClassStructure;

import org.xvm.runtime.ClassComposition;
import org.xvm.runtime.Container;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template._native.collections.arrays.xRTSlicingDelegate.SliceHandle;

/**
 * The native RTViewFromByte base implementation.
 */
public class xRTViewFromByte
        extends xRTView {
    public static xRTViewFromByte INSTANCE;

    public xRTViewFromByte(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void registerNativeTemplates() {
        if (this == INSTANCE) {
            registerNativeTemplate(new xRTViewFromByteToInt8   (f_container, f_struct, true));
            registerNativeTemplate(new xRTViewFromByteToInt16  (f_container, f_struct, true));
            registerNativeTemplate(new xRTViewFromByteToInt64  (f_container, f_struct, true));
            registerNativeTemplate(new xRTViewFromByteToUInt64 (f_container, f_struct, true));
            registerNativeTemplate(new xRTViewFromByteToUInt128(f_container, f_struct, true));
            registerNativeTemplate(new xRTViewFromByteToFloat64(f_container, f_struct, true));
        }
    }

    @Override
    public void initNative() {
    }

    /**
     * Create an {@code ArrayDelegate<NumType>} view into the specified
     * {@code ArrayDelegate<Byte>} source.
     *
     * @param hSource     the source (of byte type) delegate
     * @param mutability  the desired mutability
     * @param nBytes      the number of bytes for the numeric type of this byte-based view
     */
    public DelegateHandle createByteView(DelegateHandle hSource, Mutability mutability,
                                         int nBytes) {
        ClassComposition clzView = getCanonicalClass();
        if (hSource instanceof SliceHandle hSlice) {
            // e.g.: bytes.slice().asInt64Array() -> bytes.asInt64Array().slice()
            ViewHandle hView = new ViewHandle(clzView, hSlice.f_hSource, nBytes, mutability);

            return slice(hView, hSlice.f_ofStart / nBytes, hSlice.m_cSize / nBytes, hSlice.f_fReverse);
        }
        return new ViewHandle(clzView, hSource, nBytes, mutability);
    }

    /**
     * Write a big-endian 64-bit value at the specified byte offset.
     */
    protected static void writeLong(DelegateHandle hSource, long of, long value) {
        DelegateHandle hBytes = hSource instanceof SliceHandle hSlice ? hSlice.f_hSource : hSource;
        ByteView       view   = (ByteView) hBytes.getTemplate();
        int            step   = hSource.step();
        long           index  = hSource.firstIndex() + of * step;
        for (int shift = 56; shift >= 0; shift -= 8, index += step) {
            view.assignByte(hBytes, index, (byte) (value >>> shift));
        }
    }

    // ----- handle --------------------------------------------------------------------------------

    /**
     * {@code DelegateArray<NumType>} view delegate.
     */
    protected static class ViewHandle
            extends PackedViewHandle {
        protected ViewHandle(TypeComposition clazz, DelegateHandle hSource,
                             int cElements, Mutability mutability) {
            super(clazz, hSource, cElements, mutability);
        }
    }
}
