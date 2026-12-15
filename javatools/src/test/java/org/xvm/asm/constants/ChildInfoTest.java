package org.xvm.asm.constants;

import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Component.Format;
import org.xvm.asm.Constants.Access;
import org.xvm.asm.FileStructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for ChildInfo.
 */
public class ChildInfoTest {
    /**
     * Two ChildInfos that are equal have the same hash code, so a hashed collection finds one by
     * the other; a ChildInfo had no hashCode() of its own, and hashed two equal ones by their
     * identities.
     */
    @Test
    public void testEqualInfosHashTheSame() {
        ClassStructure clz = new FileStructure("test").getModule()
                .createClass(Access.PUBLIC, Format.CLASS, "Child", null);
        ChildInfo info1 = new ChildInfo(clz);
        ChildInfo info2 = new ChildInfo(clz);
        assertEquals(info1, info2);
        assertEquals(info1.hashCode(), info2.hashCode());
        assertTrue(new HashSet<>(List.of(info1)).contains(info2));
    }
}
