package org.xvm.runtime.template._native.crypto;

import java.security.GeneralSecurityException;

import java.util.Arrays;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import javax.crypto.SecretKeyFactory;

import javax.crypto.spec.PBEKeySpec;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.MethodStructure;

import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;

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

        invalidateTypeInfo();
    }

    @Override
    public int invokeNativeN(Frame frame, MethodStructure method, ObjectHandle hTarget,
                             ObjectHandle[] ahArg, int iReturn) {
        switch (method.getName()) {
        case "deriveKey":
            return invokeDeriveKey(frame, ((KeyDeriverHandle) ahArg[0]).f_factory,
                    (StringHandle) ahArg[1], (ArrayHandle) ahArg[2],
                    ((JavaLong) ahArg[3]).getValue(), ((JavaLong) ahArg[4]).getValue(), iReturn);
        }
        return super.invokeNativeN(frame, method, hTarget, ahArg, iReturn);
    }

    /**
     * Derive a key without blocking the interpreter worker during the iteration loop.
     */
    private int invokeDeriveKey(Frame frame, SecretKeyFactory factory, StringHandle hPassword,
                                ArrayHandle hSalt, long cIterations, long cbKey, int iReturn) {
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

        CompletableFuture<byte[]> cfKey = frame.f_context.f_container.scheduleIO(() ->
                deriveKey(factory, hPassword.getValue(), abSalt, (int) cIterations, (int) cbKey));

        return frame.waitForIO(cfKey, frameCaller -> {
            try {
                return frameCaller.assignValue(iReturn,
                        xArray.makeByteArrayHandle(cfKey.join(), Mutability.Constant));
            } catch (CompletionException e) {
                return frameCaller.raiseException(xException.makeObscure(frameCaller,
                        factory.getAlgorithm() + " key derivation failed"));
            }
        });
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
