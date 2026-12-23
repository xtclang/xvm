package org.xvm.runtime.template._native.collections.arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.Container;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;

import org.xvm.runtime.template.numbers.xUInt64;

/**
 * The native {@code RTViewFromByte<UInt64>} implementation.
 */
public class xRTViewFromByteToUInt64
        extends xRTViewFromByteToUInt {
    public static xRTViewFromByteToUInt64 INSTANCE;

    public xRTViewFromByteToUInt64(Container container, ClassStructure structure,
                                   boolean fInstance) {
        super(container, structure, Long.BYTES);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public TypeConstant getCanonicalType() {
        ConstantPool pool = pool();
        return pool.ensureParameterizedTypeConstant(
                getInceptionClassConstant().getType(), pool.typeUInt64());
    }

    @Override
    protected ObjectHandle readValue(DelegateHandle hSource, long of) {
        return xUInt64.INSTANCE.makeJavaLong(readLong(hSource, of));
    }

    @Override
    protected void writeValue(DelegateHandle hSource, long of, ObjectHandle hValue) {
        writeLong(hSource, of, ((JavaLong) hValue).getValue());
    }
}
