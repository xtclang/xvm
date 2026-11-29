package org.xvm.asm;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;

import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;

import org.xvm.asm.constants.TypeConstant;

/**
 * The compiler's JVM-wide state, which compiles on different EmbeddingSupport instances share at
 * the same time, is safe to share: the cache of rejected isA() recursions is a concurrent set, and
 * the empty argument array cannot be replaced.
 */
class SharedCompilerStateTest {
    @Test
    void theRecursionCacheIsAConcurrentSet() throws ReflectiveOperationException {
        var field = TypeConstant.class.getDeclaredField("s_setRecursions");
        field.setAccessible(true);
        assertInstanceOf(ConcurrentHashMap.KeySetView.class, field.get(null));
    }

    @Test
    void theEmptyArgumentArrayIsFinal() throws NoSuchFieldException {
        assertTrue(Modifier.isFinal(Op.class.getField("NO_ARGS").getModifiers()));
    }
}
