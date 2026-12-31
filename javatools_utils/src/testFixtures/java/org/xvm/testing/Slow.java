package org.xvm.testing;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.Tag;

/**
 * A test that takes much longer than the others, such as one that runs many Gradle builds or compiles ecstasy. A test
 * task leaves it out unless {@code -Porg.xtclang.java.test.tags} asks for it. CI runs it on every push to master, and
 * for a pull request that changes what it tests.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Tag("slow")
public @interface Slow {
}
