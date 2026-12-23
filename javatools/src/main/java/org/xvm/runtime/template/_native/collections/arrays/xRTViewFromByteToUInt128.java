package org.xvm.runtime.template._native.collections.arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.Container;
import org.xvm.runtime.ObjectHandle;

import org.xvm.runtime.template.numbers.BaseInt128.LongLongHandle;
import org.xvm.runtime.template.numbers.LongLong;
import org.xvm.runtime.template.numbers.xUInt128;

/**
 * The native {@code RTViewFromByte<UInt128>} implementation.
 */
public class xRTViewFromByteToUInt128
        extends xRTViewFromByteToUInt {
    public static xRTViewFromByteToUInt128 INSTANCE;

    public xRTViewFromByteToUInt128(Container container, ClassStructure structure,
                                    boolean fInstance) {
        super(container, structure, 2 * Long.BYTES);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public TypeConstant getCanonicalType() {
        ConstantPool pool = pool();
        return pool.ensureParameterizedTypeConstant(
                getInceptionClassConstant().getType(), pool.typeUInt128());
    }

    @Override
    protected ObjectHandle readValue(DelegateHandle hSource, long of) {
        long lHi = readLong(hSource, of);
        long lLo = readLong(hSource, of + Long.BYTES);
        return xUInt128.INSTANCE.makeHandle(new LongLong(lLo, lHi));
    }

    @Override
    protected void writeValue(DelegateHandle hSource, long of, ObjectHandle hValue) {
        LongLong ll = ((LongLongHandle) hValue).getValue();
        writeLong(hSource, of,              ll.getHighValue());
        writeLong(hSource, of + Long.BYTES, ll.getLowValue());
    }
}
