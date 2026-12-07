package org.xvm.api;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * What the accessors of a property that a subclass overrides call when they call super.
 */
class PropertyOverrideTest {
    private static EmbeddingSupport support;

    @BeforeAll
    static void configure() {
        support = new EmbeddingSupport().configure(XdkModules.repository(), null);
    }

    @AfterAll
    static void shutdown() {
        support.shutdown();
    }

    /**
     * A getter that does not call super makes a read-only property without a field; an override whose
     * getter calls super gets a field unless it is @RO, and its super() is still the getter it overrides
     * (#875). A Var's override, and a plain override that only adds a field, keep what they did.
     */
    @Test
    void superInAnOverridingGetterCallsTheGetterItOverrides() {
        assertEquals("2 2 2 2 8 7", ModuleRuns.run(support, """
                module SuperGetters {
                    class Base {
                        Int value.get() = 1;
                    }

                    class Sub extends Base {
                        @Override
                        Int value.get() = super() * 2;
                    }

                    class SubBlock extends Base {
                        @Override
                        Int value.get() {
                            return super() * 2;
                        }
                    }

                    class SubRO extends Base {
                        @Override
                        @RO Int value.get() = super() * 2;
                    }

                    class VarBase {
                        construct() {
                            value = 3;
                        }

                        Int value.get() = super() + 1;
                    }

                    class VarSub extends VarBase {
                        @Override
                        Int value.get() = super() * 2;
                    }

                    class PlainSub extends Base {
                        construct() {
                            value = 7;
                        }

                        @Override
                        Int value;
                    }

                    void run() {
                        @Inject Console console;
                        Sub sub    = new Sub();
                        Int before = sub.value;
                        sub.value = 7;
                        String overrides = $"{before} {sub.value} {new SubBlock().value} {new SubRO().value}";
                        console.print($"{overrides} {new VarSub().value} {new PlainSub().value}");
                    }
                }
                """));
    }
}
