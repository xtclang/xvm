/**
 * Tests for reflection.Method.
 */
class MethodTests {
    void run() {
        shouldBindIndependentTargets();
        shouldInvokeWithArguments();
        shouldInvokeWithoutResults();
        shouldDispatchOverride(new SpecialCounter());
        shouldDispatchInterfaceMethod();
        shouldCollectMultipleReturns();
        shouldPropagateException();
    }

    static interface Named {
        String describe();
    }

    static class Counter implements Named {
        Int count = 0;

        Int add(Int amount) {
            count += amount;
            return count;
        }

        void reset() {
            count = 0;
        }

        @Override
        String describe() = "counter";

        (String, Int) snapshot() = (describe(), count);

        void fail() {
            throw new IllegalState("expected");
        }
    }

    static class SpecialCounter extends Counter {
        @Override
        String describe() = "special";

        @Override
        Int add(Int delta) = super(delta);

    }

    void shouldBindIndependentTargets() {
        Method<Counter, <Int>, <Int>> method = Counter.add;
        Counter first  = new Counter();
        Counter second = new Counter();
        function Int (Int) addFirst  = method.bindTarget(first);
        function Int (Int) addSecond = method.bindTarget(second);
        assert addFirst(2) == 2;
        assert addSecond(3) == 3;
        assert addFirst(5) == 7;
        assert first.count == 7;
        assert second.count == 3;
    }

    void shouldInvokeWithArguments() {
        Method<Counter, <Int>, <Int>> method = Counter.add;
        Counter counter = new Counter();
        assert method.invoke(counter, (3))[0] == 3;
        assert method.bindTarget(counter).invoke((4))[0] == 7;
    }

    void shouldInvokeWithoutResults() {
        Method<Counter, <>, <>> method = Counter.reset;
        Counter counter = new Counter();
        counter.add(5);
        assert method.invoke(counter, ()).size == 0;
        assert counter.count == 0;
    }

    void shouldDispatchOverride(Counter special) {
        Method<Counter, <>, <String>> method = Counter.describe;
        assert method.bindTarget(new Counter())() == "counter";
        assert method.invoke(special, ())[0] == "special";

        Method<Counter, <Int>, <Int>> add = Counter.add;
        function Int(Int) bound = add.bindTarget(special);
        assert String original := add.params[0].hasName();
        assert original == "amount";
        assert String name := bound.params[0].hasName();
        assert name == "delta";
        assert val template := bound.hasTemplate();
        assert template.parameters[0].name == "delta";

        function Int(Int) direct = special.add;
        assert String directName := direct.params[0].hasName();
        assert directName == "delta";
        assert direct(2) == 2;
    }

    void shouldDispatchInterfaceMethod() {
        Method<Named, <>, <String>> method = Named.describe;
        assert method.bindTarget(new SpecialCounter())() == "special";
        assert method.invoke(new Counter(), ())[0] == "counter";
    }

    void shouldCollectMultipleReturns() {
        Method<Counter, <>, <String, Int>> method = Counter.snapshot;
        Counter counter = new Counter();
        counter.add(42);
        val results = method.invoke(counter, ());
        assert results[0] == "counter";
        assert results[1] == 42;
    }

    void shouldPropagateException() {
        Method<Counter, <>, <>> method = Counter.fail;
        try {
            method.invoke(new Counter(), ());
        } catch (IllegalState e) {
            assert e.message == "expected";
            return;
        }
        assert False;
    }
}
