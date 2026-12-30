package org.xvm.runtime.template.collections;

import java.nio.ByteBuffer;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Constant;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.UInt8ArrayConstant;

import org.xvm.runtime.CallChain;
import org.xvm.runtime.ClassTemplate;
import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.text.xString;
import org.xvm.runtime.template.text.xString.StringHandle;

import org.xvm.runtime.template._native.collections.arrays.ByteBasedDelegate.ByteArrayHandle;
import org.xvm.runtime.template._native.collections.arrays.ByteView;
import org.xvm.runtime.template._native.collections.arrays.xRTDelegate.DelegateHandle;
import org.xvm.runtime.template._native.collections.arrays.xRTSlicingDelegate.SliceHandle;
import org.xvm.runtime.template._native.collections.arrays.xRTUInt8Delegate;
import org.xvm.runtime.template._native.collections.arrays.xRTViewFromByteToFloat64;
import org.xvm.runtime.template._native.collections.arrays.xRTViewFromByteToInt8;
import org.xvm.runtime.template._native.collections.arrays.xRTViewFromByteToInt16;
import org.xvm.runtime.template._native.collections.arrays.xRTViewFromByteToInt64;
import org.xvm.runtime.template._native.collections.arrays.xRTViewFromByteToUInt;
import org.xvm.runtime.template._native.collections.arrays.xRTViewFromByteToUInt64;
import org.xvm.runtime.template._native.collections.arrays.xRTViewFromByteToUInt128;

/**
 * Native ByteArray implementation.
 */
public class xByteArray
        extends xArray {
    public static xByteArray INSTANCE;

    public xByteArray(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void initNative() {
        ClassTemplate mixin = f_container.getTemplate("collections.arrays.ByteArray");

        mixin.markNativeMethod("asByteArray",    VOID, null);
        mixin.markNativeMethod("asInt8Array",    VOID, null);
        mixin.markNativeMethod("asInt16Array",   VOID, null);
        mixin.markNativeMethod("asInt64Array",   VOID, null);
        mixin.markNativeMethod("asUInt64Array",  VOID, null);
        mixin.markNativeMethod("asUInt128Array", VOID, null);
        mixin.markNativeMethod("asFloat64Array", VOID, null);

        invalidateTypeInfo();
    }

    @Override
    public TypeConstant getCanonicalType() {
        return pool().typeByteArray();
    }

    @Override
    public int createConstHandle(Frame frame, Constant constant) {
        if (constant instanceof UInt8ArrayConstant constBytes) {
            return frame.pushStack(makeByteArrayHandle(constBytes.getValue(), Mutability.Constant));
        }

        return super.createConstHandle(frame, constant);
    }

    @Override
    public int invoke1(Frame frame, CallChain chain, ObjectHandle hTarget,
                       ObjectHandle[] ahVar, int iReturn) {
        MethodStructure method = chain.getTop();
        if (method == null) {
            return super.invoke1(frame, chain, hTarget, ahVar, iReturn);
        }

        ArrayHandle hArray = (ArrayHandle) hTarget;

        // try to run native optimizations; any failure will fall back on the natural code
        switch (method.getName()) {
        case "unpackUtf8":
            StringHandle hText = tryUnpackUtf8(hArray.m_hDelegate);
            if (hText != null) {
                return frame.assignValue(iReturn, hText);
            }
            break;

        case "addAll":
            if (ahVar[0] instanceof ArrayHandle hSource) {
                int iResult = xRTUInt8Delegate.invokeAppendBytes(frame, hArray, hSource, iReturn);
                if (iResult != Op.R_FALLBACK) {
                    return iResult;
                }
            }
            break;
        }

        return super.invoke1(frame, chain, hTarget, ahVar, iReturn);
    }

    @Override
    public int invokeNativeN(Frame frame, MethodStructure method, ObjectHandle hTarget,
                             ObjectHandle[] ahArg, int iReturn) {
        switch (method.getName()) {
        case "asByteArray": {
            ArrayHandle hArray = (ArrayHandle) hTarget;
            if (hArray.m_hDelegate instanceof ByteArrayHandle) {
                return frame.assignValue(iReturn, hArray);
            }

            // TODO GG: we need a reifiable view (see the comments in ByteArray.x)
            return frame.raiseException(
                    xException.notImplemented(frame, "Not implemented"));
        }
        case "asInt8Array": {
            ArrayHandle    hArray     = (ArrayHandle) hTarget;
            Mutability     mutability = hArray.m_mutability;
            DelegateHandle hView      = xRTViewFromByteToInt8.INSTANCE.createByteView(
                                                hArray.m_hDelegate, mutability, 1);
            return frame.assignValue(iReturn,
                    new ArrayHandle(getInt8ArrayComposition(), hView, mutability));
        }

        case "asInt16Array": {
            ArrayHandle hArray = (ArrayHandle) hTarget;
            if (hArray.m_hDelegate.getSize() % 2 != 0) {
                return frame.raiseException(xException.illegalArgument(frame,
                            "Invalid array size: " + hArray.m_hDelegate.getSize()));
            }

            Mutability     mutability = hArray.m_mutability;
            DelegateHandle hView      = xRTViewFromByteToInt16.INSTANCE.createByteView(
                                                hArray.m_hDelegate, mutability, 2);
            return frame.assignValue(iReturn,
                    new ArrayHandle(getInt16ArrayComposition(), hView, mutability));
        }

        case "asInt64Array": {
            ArrayHandle hArray = (ArrayHandle) hTarget;
            if (hArray.m_hDelegate.getSize() % 8 != 0) {
                return frame.raiseException(xException.illegalArgument(frame,
                            "Invalid array size: " + hArray.m_hDelegate.getSize()));
            }

            Mutability     mutability = hArray.m_mutability;
            DelegateHandle hView      = xRTViewFromByteToInt64.INSTANCE.createByteView(
                                                hArray.m_hDelegate, mutability, 8);
            return frame.assignValue(iReturn,
                    new ArrayHandle(getInt64ArrayComposition(), hView, mutability));
        }

        case "asUInt64Array":
            return invokeUIntView(frame, (ArrayHandle) hTarget, xRTViewFromByteToUInt64.INSTANCE, iReturn);

        case "asUInt128Array":
            return invokeUIntView(frame, (ArrayHandle) hTarget, xRTViewFromByteToUInt128.INSTANCE, iReturn);

        case "asFloat64Array": {
            ArrayHandle hArray = (ArrayHandle) hTarget;
            if (hArray.m_hDelegate.getSize() % 8 != 0) {
                return frame.raiseException(xException.illegalArgument(frame,
                            "Invalid array size: " + hArray.m_hDelegate.getSize()));
            }

            Mutability     mutability = hArray.m_mutability;
            DelegateHandle hView      = xRTViewFromByteToFloat64.INSTANCE.createByteView(
                                                hArray.m_hDelegate, mutability, 8);
            return frame.assignValue(iReturn,
                    new ArrayHandle(getFloat64ArrayComposition(), hView, mutability));
        }
        }

        return super.invokeNativeN(frame, method, hTarget, ahArg, iReturn);
    }

    private int invokeUIntView(Frame frame, ArrayHandle hArray, xRTViewFromByteToUInt view,
                               int iReturn) {
        long cBytes = hArray.m_hDelegate.getSize();
        if (cBytes % view.getBytesPerElement() != 0) {
            return frame.raiseException(
                    xException.outOfBounds(frame, "Invalid array size: " + cBytes));
        }

        Mutability      mutability = hArray.m_mutability;
        DelegateHandle  hView      = view.createByteView(hArray.m_hDelegate, mutability);
        TypeConstant    typeArray  = pool().ensureArrayType(hView.getElementType());
        TypeComposition clzArray   = f_container.resolveClass(typeArray);
        return frame.assignValue(iReturn, new ArrayHandle(clzArray, hView, mutability));
    }

    /**
     * Decode a packed byte range as UTF-8.
     *
     * @param hTarget  the delegate with the bytes to decode
     *
     * @return the decoded string, or {@code null} to use the Ecstasy decoder
     */
    private static StringHandle tryUnpackUtf8(DelegateHandle hTarget) {
        DelegateHandle hSource  = hTarget;
        long           ofStart  = 0;
        long           cBytes   = hTarget.getSize();
        boolean        fReverse = false;

        if (hTarget instanceof SliceHandle hSlice) {
            hSource  = hSlice.f_hSource;
            ofStart  = hSlice.f_ofStart;
            fReverse = hSlice.f_fReverse;
        }

        xRTUInt8Delegate template = xRTUInt8Delegate.INSTANCE;
        if (hSource instanceof ByteArrayHandle hBytes && hBytes.getTemplate() == template
                && ofStart >= 0 && cBytes >= 0 && ofStart <= hSource.m_cSize - cBytes) {
            ByteBuffer buffer = template.wrap(hBytes, (int) ofStart, (int) cBytes);
            if (fReverse) {
                byte[] ab = new byte[(int) cBytes];
                for (int i = 0, ofByte = buffer.limit() - 1; i < ab.length; ++i, --ofByte) {
                    ab[i] = buffer.get(ofByte);
                }
                buffer = ByteBuffer.wrap(ab);
            }

            try {
                String text = StandardCharsets.UTF_8.newDecoder().decode(buffer).toString();
                return xString.makeHandle(text);
            } catch (CharacterCodingException e) {
                // the Ecstasy decoder handles legacy sequences and reports the failing offset
            }
        }
        return null;
    }

    /**
     * Extract an array of bytes from the {@code Array<Byte>} handle.
     */
    public static byte[] getBytes(ArrayHandle hArray) {
        DelegateHandle hDelegate = hArray.m_hDelegate;
        long           cSize     = hDelegate.getSize();
        long           ofStart   = 0;
        boolean        fReverse  = false;

        if (hDelegate instanceof SliceHandle hSlice) {
            hDelegate = hSlice.f_hSource;
            ofStart   = hSlice.f_ofStart;
            fReverse  = hSlice.f_fReverse;
        }

        ClassTemplate tDelegate = hDelegate.getTemplate();
        if (tDelegate instanceof ByteView hView) {
            return hView.getBytes(hDelegate, ofStart, cSize, fReverse);
        }
        throw new UnsupportedOperationException();
    }

    /**
     * Copy bytes from the {@code Array<Byte>} handle.
     *
     * @param abVal   the byte array to copy bytes into
     * @param ofSrc   the offset in the byte array to copy from
     * @param hArray  the byte array to copy into
     * @param ofDst   the offset in the byte array to copy into
     * @param cSize   the number of bytes to copy
     */
    public static void setBytes(byte[] abVal, int ofSrc,
                                ArrayHandle hArray, int ofDst, int cSize) {
        DelegateHandle hDelegate = hArray.m_hDelegate;

        if (hDelegate instanceof SliceHandle hSlice) {
            hDelegate =  hSlice.f_hSource;
            ofDst    += (int) hSlice.f_ofStart;
        }

        ClassTemplate tDelegate = hDelegate.getTemplate();
        if (tDelegate instanceof ByteView tView) {
            // TODO: add an "assignBytes" method to the ByteView interface
            for (int i = 0; i < cSize; i++) {
                tView.assignByte(hDelegate, ofDst + i, abVal[ofSrc + i]);
            }
            hDelegate.m_cSize = ofDst + cSize;
            return;
        }
        throw new UnsupportedOperationException();
    }

    private TypeComposition getInt8ArrayComposition() {
        TypeComposition clz = m_clzInt8Array;
        if (clz == null) {
            TypeConstant typeInt8 = pool().typeInt8();

            m_clzInt8Array = clz = f_container.resolveClass(pool().ensureArrayType(typeInt8));
        }
        return clz;
    }

    private TypeComposition getInt16ArrayComposition() {
        TypeComposition clz = m_clzInt16Array;
        if (clz == null) {
            TypeConstant typeInt16 = pool().typeInt16();
            m_clzInt16Array = clz = f_container.resolveClass(pool().ensureArrayType(typeInt16));
        }
        return clz;
    }

    private TypeComposition getInt64ArrayComposition() {
        TypeComposition clz = m_clzInt64Array;
        if (clz == null) {
            m_clzInt64Array = clz =
                    f_container.resolveClass(pool().ensureArrayType(pool().typeInt64()));
        }
        return clz;
    }

    private TypeComposition getFloat64ArrayComposition() {
        TypeComposition clz = m_clzFloat64Array;
        if (clz == null) {
            m_clzFloat64Array = clz =
                    f_container.resolveClass(pool().ensureArrayType(pool().typeFloat64()));
        }
        return clz;
    }

    private TypeComposition m_clzInt8Array;
    private TypeComposition m_clzInt16Array;
    private TypeComposition m_clzInt64Array;
    private TypeComposition m_clzFloat64Array;
}
