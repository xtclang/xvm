package org.xvm.runtime.template.numbers;

import java.util.Arrays;

import org.xvm.asm.ClassStructure;

import org.xvm.runtime.Container;
import org.xvm.runtime.ObjectHandle;

import org.xvm.type.Decimal128;

/**
 * Native Dec128 support.
 */
public class xDec128
        extends BaseDecFP {
    public static xDec128 INSTANCE;

    public xDec128(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, 128);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    // ----- helpers -------------------------------------------------------------------------------

    @Override
    protected ObjectHandle makeHandle(byte[] abValue, int cBytes) {
        assert cBytes >= 16;
        if (cBytes > 16) {
            abValue = Arrays.copyOfRange(abValue, 0, 16);
        }
        return makeHandle(new Decimal128(abValue));
    }
}
