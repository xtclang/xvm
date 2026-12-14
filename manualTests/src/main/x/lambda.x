module TestLambda {
    @Inject ecstasy.io.Console console;

    void run() {
        console.print("Lambda tests:");

        testVoid();
        testBasic();
        testEffectivelyFinalCapture();
        testThisCapture();
        testRefCapture();
        testVarCapture();
        testComplexCapture();
        testGenericMethodReference();
        testGenericFunctionReference();
        testLocalClassInLoopLambdaArgument();
        testGenericClassLambdas();
        testAnonymousClassLambdaArguments();
    }

    void testVoid() {
        console.print("\n** testVoid()");

        function void() f = () -> { console.print("in the lambda!"); };

        f();
    }

    void testBasic() {
        console.print("\n** testBasic()");

        function Int() f = () -> 4;
        console.print($"f={f};\nf()={f()}");
    }

    void testEffectivelyFinalCapture() {
        console.print("\n** testEffectivelyFinalCapture()");

        Int i = 4;
        function Int() f = () -> i;
        console.print("result=" + f());
    }

    void testThisCapture() {
        console.print("\n** testThisCapture()");

        function String() f = () -> foo();
        console.print("result=" + f());
    }
    String foo() {
        return "hello";
    }

    void testRefCapture() {
        console.print("\n** testRefCapture()");

        Int i = 0;
        do {
            function Int() f = () -> i;
            console.print("result=" + f());
        } while (i++ < 5);
    }

    void testVarCapture() {
        console.print("\n** testVarCapture()");

        @Volatile Int i = 0;
        while (i < 5) {
            function Int() f = () -> ++i;
            console.print("result=" + f());
        }

        // test for the capture of an unassigned variable
        @Volatile Int j;
        function void() f2 = () -> {j = ++i;};
        f2();
        console.print("j=" + &j.get());
    }

    void testComplexCapture() {
        console.print("\n** testComplexCapture()");

        @Volatile Int i = 0;
        while (i < 5) {
            function Int() f1 = () -> i;
            console.print("result=" + f1());    // initially would appear to be "Int", but must be "Ref<Int>"
            function Int() f2 = () -> ++i;
            console.print("result=" + f2());
        }
    }

    void testGenericMethodReference() {
        console.print("\n** testGenericMethodReference()");

        <T> String describe(T value) = $"{T} {value}";

        // the reference binds describe's type parameter to Int
        function String(Int) f = describe;
        String result = f(42);
        console.print("result=" + result);
        assert result == "Int 42";
    }

    void testGenericFunctionReference() {
        console.print("\n** testGenericFunctionReference()");

        static <T> String describe(T value) = $"{T} {value}";

        // the reference binds describe's type parameter to Int
        function String(Int) f = describe;
        String result = f(42);
        console.print("result=" + result);
        assert result == "Int 42";
    }

    /**
     * A class whose value comes from the function it is constructed with.
     */
    class Computed(function Int() f) {
        Int value() = f();
    }

    void testLocalClassInLoopLambdaArgument() {
        console.print("\n** testLocalClassInLoopLambdaArgument()");

        // the loop validates a copy of its body and keeps it: the copy of the class must extend
        // with its own arguments, not with those of the discarded original (#848)
        for (Int i : 0 ..< 2) {
            const Local extends Computed(() -> 3);
            assert new Local().value() == 3;
        }
    }

    void testGenericClassLambdas() {
        console.print("\n** testGenericClassLambdas()");

        Box<Int>   box   = new Box(5);
        Box<Int>[] boxes = [new Box(5), new Box(6)];

        assert box.filtered(boxes) == 2;
        assert box.mapped(boxes) == 2;
        assert box.reduced([1, 2, 3]) == 3;
        assert box.nested(boxes) == 2;

        // the factory creates the predicate after the method that supplied its type has returned
        var byClass  = box.filterFactory();
        var byMethod = filterFactory(box);
        assert boxes.filter(byClass()).size == 2;
        assert boxes.filter(byMethod()).size == 2;

        <T> function function Boolean(T)() filterFactory(T value) = () -> v -> True;

        class Box<Referent>(Referent value) {
            Int filtered(Box<Referent>[] boxes) = boxes.filter(b -> True).size;

            Int mapped(Box<Referent>[] boxes) = boxes.map(b -> 1).size;

            Int reduced(Referent[] values) = values.reduce(0, (n, v) -> n + 1);

            Int nested(Box<Referent>[] boxes) = boxes.filter(b -> boxes.filter(c -> True).size > 0).size;

            function function Boolean(Box<Referent>)() filterFactory() = () -> b -> True;
        }
    }

    void testAnonymousClassLambdaArguments() {
        console.print("\n** testAnonymousClassLambdaArguments()");

        // constructor arguments belong to the enclosing expression during capture analysis (#874)
        Int      n        = 1;
        Computed plain    = new Computed(() -> 1) {};
        Computed captures = new Computed(() -> n + 1) {};
        Computed extended = new Computed(() -> n + 1) {
            @Override
            Int value() = super() * 2;
        };
        assert plain.value() == 1;
        assert captures.value() == 2;
        assert extended.value() == 4;

        // "this" in the lambda refers to the instance that evaluates the constructor argument
        class Owner(Int x) {
            Computed make() = new Computed(() -> this.x) {};
        }

        Owner    owner = new Owner(3);
        Computed bound = owner.make();
        assert bound.value() == 3;
        owner.x = 5;
        assert bound.value() == 5;
    }
}
