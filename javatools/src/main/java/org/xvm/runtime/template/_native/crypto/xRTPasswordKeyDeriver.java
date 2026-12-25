package org.xvm.runtime.template._native.crypto;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;

import java.util.Arrays;

import javax.crypto.SecretKeyFactory;

import javax.crypto.spec.PBEKeySpec;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.MethodStructure;

import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;

import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xException;
import org.xvm.runtime.template.xService;

import org.xvm.runtime.template.collections.xArray;
import org.xvm.runtime.template.collections.xArray.ArrayHandle;
import org.xvm.runtime.template.collections.xArray.Mutability;
import org.xvm.runtime.template.collections.xByteArray;

import org.xvm.runtime.template.text.xString.StringHandle;

import org.xvm.runtime.template._native.crypto.xRTAlgorithms.KeyDeriverHandle;

/**
 * Native implementation of the RTPasswordKeyDeriver service.
 */
public class xRTPasswordKeyDeriver
        extends xService {
    public xRTPasswordKeyDeriver(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);
    }

    @Override
    public void initNative() {
        markNativeMethod("deriveKey", null, null);
        markNativeMethod("verifyKey", null, null);

        invalidateTypeInfo();
    }

    @Override
    public int invokeNativeN(Frame frame, MethodStructure method, ObjectHandle hTarget,
                             ObjectHandle[] ahArg, int iReturn) {
        switch (method.getName()) {
        case "deriveKey":
            return invokeDeriveKey(frame, ahArg, false, iReturn);

        case "verifyKey":
            return invokeDeriveKey(frame, ahArg, true, iReturn);
        }

        return super.invokeNativeN(frame, method, hTarget, ahArg, iReturn);
    }

    /**
     * Native implementations of
     * {@code Byte[] deriveKey(Object factory, String password, Byte[] salt, Int iterations,
     *                         Int length)},
     * and
     * {@code Boolean verifyKey(Object factory, String password, Byte[] salt, Int iterations,
     *                          Byte[] expected)}.
     */
    private int invokeDeriveKey(Frame frame, ObjectHandle[] ahArg, boolean fVerify, int iReturn) {
        SecretKeyFactory factory     = ((KeyDeriverHandle) ahArg[0]).f_factory;
        StringHandle     hPassword   = (StringHandle) ahArg[1];
        ArrayHandle      hSalt       = (ArrayHandle) ahArg[2];
        long             cIterations = ((JavaLong) ahArg[3]).getValue();

        byte[] abExpected = fVerify ? xByteArray.getBytes((ArrayHandle) ahArg[4]) : null;
        long   cbKey      = fVerify ? abExpected.length : ((JavaLong) ahArg[4]).getValue();

        // SunJCE increments an int past the last iteration, so the counter must not wrap
        if (cIterations <= 0 || cIterations >= Integer.MAX_VALUE) {
            return frame.raiseException(xException.illegalArgument(frame, "Invalid iteration count"));
        }
        if (cbKey <= 0 || cbKey > Integer.MAX_VALUE / Byte.SIZE) {
            return frame.raiseException(xException.illegalArgument(frame, "Invalid key length"));
        }

        byte[] abSalt = xByteArray.getBytes(hSalt);
        if (abSalt.length == 0) {
            return frame.raiseException(xException.illegalArgument(frame, "Missing salt"));
        }

        byte[] abKey;
        try {
            abKey = deriveKey(factory, hPassword.getValue(), abSalt, (int) cIterations, (int) cbKey);
        } catch (GeneralSecurityException | RuntimeException e) {
            return frame.raiseException(xException.makeObscure(frame,
                    factory.getAlgorithm() + " key derivation failed"));
        }

        if (fVerify) {
            try {
                return frame.assignValue(iReturn,
                        xBoolean.makeHandle(MessageDigest.isEqual(abExpected, abKey)));
            } finally {
                Arrays.fill(abKey, (byte) 0);
            }
        }

        return frame.assignValue(iReturn, xArray.makeByteArrayHandle(abKey, Mutability.Constant));
    }

    /**
     * Derive a key of the specified byte length and clear the temporary password buffers.
     */
    private static byte[] deriveKey(SecretKeyFactory factory, char[] achPwd, byte[] abSalt,
                                    int cIterations, int cbKey)
            throws GeneralSecurityException {
        PBEKeySpec spec;
        try {
            spec = new PBEKeySpec(achPwd, abSalt, cIterations, cbKey * Byte.SIZE);
        } finally {
            Arrays.fill(achPwd, '\0');
        }

        try {
            return factory.generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }
}
