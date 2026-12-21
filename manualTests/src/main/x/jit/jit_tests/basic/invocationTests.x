package invocationTests {

    import ecstasy.collections.NaturalHasher;

    void run() {

        testInvokePrivateMethodAfterInterfaceCast();
        testInterfaceOperators();
        testMethodAlias();
        testNaturalHasher();
        testNaturalHasherPrimitive();
        testOrderable();
    }

    void testInvokePrivateMethodAfterInterfaceCast() {
        Test t1 = new Test(0);
        Test t2 = new Test(0);
        t1.test(t2);
        assert t2.i == 19;

        interface TestInterface {
            void test(TestInterface t);
        }

        class Test(Int i)
             implements TestInterface {
            @Override
            void test(TestInterface t) {
                if (t.is(Test)) {
                    t.privateMethod();
                }
            }

            private void privateMethod() {
                i = 19;
            }
        }
    }

    void testInterfaceOperators() {
        Operand value = new Value(40).as(Operand);
        assert (value + 2).n == 42;
        assert (-value).n == -40;
        value += 3;
        assert value.n == 43;

        interface Operand {
            @RO Int n;
            @Op Operand add(Int delta) = new Value(n + delta);
            @Op Operand neg() = new Value(-n);
        }

        class Value(Int n) implements Operand;
    }

    void testMethodAlias() {
        // toDec is a Method alias declared on FPConvertible; binding it must find toDec64
        // on that interface and box a primitive receiver before creating the function
        Dec value  = 42.0;
        Dec result = value.toDec();
        assert result == 42.0;

        assert value.toDec() == 42.0;

        // an interface-typed receiver is already boxed
        Dec convert(ecstasy.numbers.FPConvertible value) {
            return value.toDec();
        }
        assert convert(value) == 42.0;
    }

    void testNaturalHasher() {
        NaturalHasher<String> hasher = new NaturalHasher();
        assert hasher.hashOf("test") == "test".hashCode();
    }

    void testNaturalHasherPrimitive() {
        NaturalHasher<Int> hasher = new NaturalHasher();
        Int value = 42;
        assert hasher.hashOf(value) == value.hashCode();
    }

    void testOrderable() {
        Derived d1 = new Derived(0, 1);
        Derived d2 = new Derived(0, 2);

        assert comp(asBase(d1), asBase(d2));
        assert !comp(d1, d2);

        assert order(asBase(d1), asBase(d2)) == Equal;
        assert order(d1, d2) == Lesser;

        assert asBase(d1).maxOf(asBase(d2)) == asBase(d1);
        assert d1.maxOf(d2) == d2;

        Base asBase(Base base) = base;

        <CompileType extends Base> Boolean comp(CompileType b1, CompileType b2) {
            return b1 == b2;
        }

        <CompileType extends Base> Ordered order(CompileType b1, CompileType b2) {
            return b1 <=> b2;
        }

        class Base(Int base) implements Orderable {
            @Override
            static <CompileType extends Base> Ordered compare(CompileType v1, CompileType v2) =
                v1.base <=> v2.base;

            @Override
            static <CompileType extends Base> Boolean equals(CompileType v1, CompileType v2) =
                v1.base == v2.base;
        }

        class Derived(Int base, Int derived) extends Base(base) {
            @Override
            static <CompileType extends Derived> Ordered compare(CompileType v1, CompileType v2) {
                Ordered order = v1.base <=> v2.base;
                return order == Equal
                    ? v1.derived <=> v2.derived
                    : order;
            }

            @Override
            static <CompileType extends Derived> Boolean equals(CompileType v1, CompileType v2) =
                v1.base == v2.base && v1.derived == v2.derived;
        }
    }
}
