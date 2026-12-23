/**
 * Tests for reflection.Function.
 */
class FunctionTests {
    void run() {
        shouldInvokeWithoutArguments();
        shouldInvokeWithArguments();
        shouldInvokeBoundMethod();
        shouldInvokePartialFunction();
        shouldInvokeLambda();
        shouldCollectMultipleReturns();
        shouldCollectOverflowReturns();
        shouldPropagateException();
    }

    static Int add(Int x, Int y) = x + y;

    static String greeting() = "hello";

    static class Counter {
        Int count = 0;

        void increment() {
            ++count;
        }
    }

    void shouldInvokeWithoutArguments() {
        function String () f = greeting;
        assert f.invoke(())[0] == "hello";
    }

    void shouldInvokeWithArguments() {
        function Int (Int, Int) f = add;
        assert f.invoke((2, 3))[0] == 5;
    }

    void shouldInvokeBoundMethod() {
        Counter counter = new Counter();
        function void () f = counter.increment;
        assert f.invoke(()).size == 0;
        assert counter.count == 1;
    }

    void shouldInvokePartialFunction() {
        function Int (Int) f = add(2, _);
        assert f.invoke((3))[0] == 5;
    }

    void shouldInvokeLambda() {
        function String (String) f = s -> s + "!";
        assert f.invoke(("hello"))[0] == "hello!";
    }

    void shouldCollectMultipleReturns() {
        function (String, Int) () f = () -> ("answer", 42);
        val results = f.invoke(());
        assert results[0] == "answer";
        assert results[1] == 42;
    }

    void shouldCollectOverflowReturns() {
        function (Int, Int, Int, Int, Int, Int, Int, Int, Int) () nine =
                () -> (1, 2, 3, 4, 5, 6, 7, 8, 9);
        function (Int, Int, Int, Int, Int, Int, Int, Int, Int, Int) () ten =
                () -> (1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        function (Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int) () eleven =
                () -> (1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);

        assert nine.invoke(())[8] == 9;
        assert eleven.invoke(())[10] == 11;
        val results = ten.invoke(());
        assert results.size == 10;
        assert results[0] == 1;
        assert results[8] == 9;
        assert results[9] == 10;
        assert nine.invoke(())[8] == 9;
    }

    static void fail() {
        throw new IllegalState("expected");
    }

    void shouldPropagateException() {
        function void () f = fail;
        try {
            f.invoke(());
        } catch (IllegalState e) {
            assert e.message == "expected";
            return;
        }
        assert False;
    }
}
