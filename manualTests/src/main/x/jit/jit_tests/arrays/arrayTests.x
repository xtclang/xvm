import ecstasy.collections.Aggregator;
import ecstasy.iterators.ExhaustedIterator;

package arrayTests {
    void run() {

        testStringAsArray();
        testStringArray();
        testDefaultElements();
        testConstStringArray();
        testEmptyIteratorArray();
        testAnonArrayVar();
        testNamedArrayVar();
        testPrimitiveArrayVar();
        testNullablePrimitiveArrayVar();
        testNumberArrayWidening();
        testOrderableArrayWidening();
        testArrayEquals();
        testDistinctPrimitive();
        testDistinct();
        shouldIterateUsingForLoop();
        shouldBeReadOnly();
    }

    void testStringAsArray() {
        String s  = "hello";
        Char   ch = s[0];
        assert ch == 'h';
    }

    void testStringArray() {
        String[] strings = new Array<String>(3);
        strings.add("hello");
        assert strings[0] == "hello";

        strings.add("?");
        strings[1] = "world";
        assert strings[1] == "world";

        strings = strings.delete(0);
        assert strings[0] == "world";
    }

    void testDefaultElements() {
        // the omitted array supplier must use the element type's default value
        String?[] values = new String?[2];
        assert values.size == 2;
        assert values[0] == Null;
        assert values[1] == Null;

        values[0] = "first";
        assert values[0] == "first";
        assert values[1] == Null;
    }

    void testConstStringArray() {
        String[] strings = ["hello", "world"];
        assert strings[0] == "hello";
        assert strings[1] == "world";
    }

    void testEmptyIteratorArray() {
        Iterator<Int> iterator = new ExhaustedIterator<Int>();
        assert iterator.knownEmpty();

        // Iterator<Int>.toArray() must create an Int[] for its generic empty literal
        Int[] values = iterator.toArray();
        assert values.empty;
    }

    void testAnonArrayVar() {
        Char[] chars = ['a', 'b'];
        Test   test  = new Test();
        test.setBufsAnon(chars);
        assert test.bufs.size == 1;
        Char[] c = test.bufs[0];
        assert c.size == 2;
        assert c[0] == 'a';
        assert c[1] == 'b';
    }

    void testNamedArrayVar() {
        Char[] chars = ['a', 'b'];
        Test   test  = new Test();
        test.setBufsNamed(chars);
        assert test.bufs.size == 1;
        Char[] c = test.bufs[0];
        assert c.size == 2;
        assert c[0] == 'a';
        assert c[1] == 'b';
    }

    void testPrimitiveArrayVar() {
        Int[] values = makePrimitiveArray(1, 2);
        assert values[0] == 1;
        assert values[1] == 2;

        Int[] makePrimitiveArray(Int first, Int second) {
            return [first, second];
        }
    }

    void testNullablePrimitiveArrayVar() {
        Array<Int?> values = makeNullablePrimitiveArray(1, Null);
        assert values[0] == 1;
        assert values[1] == Null;

        Array<Int?> makeNullablePrimitiveArray(Int? first, Int? second) {
            return [first, second];
        }
    }

    /**
     * An Int[] must be usable as a Number[] despite its specialized primitive storage.
     */
    void testNumberArrayWidening() {
        Int[] ints = [1, 2];
        assert count(ints) == 2;

        Int count(Number[] numbers) = numbers.size;
    }

    /**
     * Widen between two Array specializations without changing the element storage.
     */
    void testOrderableArrayWidening() {
        String[] strings = ["a", "b"];
        assert count(strings) == 2;

        Int count(Orderable[] values) = values.size;
    }

    void testArrayEquals() {
        Boolean same(Int[] a, Int[] b) = Array<Int>.equals(a, b);

        assert !same([1], [1, 2]);
    }

    void testDistinctPrimitive() {
        Int[]    values = [1, 2, 1, 3, 2];
        Set<Int> result = values.distinct();

        assert result.inPlace;
        assert !result.fromService();
        assert result.distinct().inPlace;

//        TODO: Array.contains() reaches an uninitialized ArrayDelegate
//        assert result.contains(1);
//        assert result.contains(3);
//        assert !result.contains(4);

//        TODO: requires conditional mixin support in MapSet and ListMap
//        Int[] array = result.toArray();
//
//        assert array.size == 3;
//        assert array[0] == 1;
//        assert array[1] == 2;
//        assert array[2] == 3;
    }

    void testDistinct() {
        String[]    values = ["one", "two", "one", "three", "two"];
        Set<String> result = values.distinct();

        assert result.inPlace;
        assert !result.fromService();
        assert result.distinct().inPlace;

//        TODO: Array.contains() reaches an uninitialized ArrayDelegate
//        assert result.contains("one");
//        assert result.contains("three");
//        assert !result.contains("four");

//        TODO: conditional parent specializations produce unrelated Keys instantiator interfaces
//        String[] array = result.toArray();
//
//        assert array.size == 3;
//        assert array[0] == "one";
//        assert array[1] == "two";
//        assert array[2] == "three";
    }

    void shouldIterateUsingForLoop() {
        String[] array = ["one", "two", "three"];

        Int i = 0;
        for (String n : array) {
            assert n == array[i];
            i++;
        }
    }

    void shouldBeReadOnly() {
        Int[] array = [0, 1, 2, 4];
        try {
            array[1] += 100;
            assert as "expected ReadOnly exception";
        } catch (ReadOnly e) {
        }
        assert array[1] == 1;
    }

    class Test {
        Char[][] bufs = [];

        void setBufsAnon(Char[] buf) {
            bufs = [buf];
        }

        void setBufsNamed(Char[] buf) {
            Char[][] bufs = [buf];
            this.bufs = bufs;
        }
    }
}
