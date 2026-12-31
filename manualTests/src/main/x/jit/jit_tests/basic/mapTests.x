    package mapTests {

    void run() {
        testSpecializedCovariantReturn();
        testStringKeySpecialization();
        // TODO: HashMap construction calls List.binarySearch(), which needs Type.ordered().
        // testHashMapWidening();
        // testHashMapDuplicate();
    }

    void testSpecializedCovariantReturn() {
        // constructing the map verifies the ListMapIndex.makeImmutable() cap to ListMap
        Map<Int, String> map = [Int:4="now"];
    }

    void testStringKeySpecialization() {
        // unlike Int keys, String keys exercise ListMapIndex without primitive specialization
        Map<String, String> map = ["one"="1"];
        assert map.size == 1;
    }

    void testHashMapWidening() {
        HashMap<Int, Int[]> arrays = new HashMap();
        HashMap<Int, Int>   ints   = new HashMap();

        assert count(arrays) == 0;
        assert count(ints) == 0;

        Int count(HashMap<Int, Shareable> map) = map.size;
    }

    void testHashMapDuplicate() {
        HashMap<Int, String> original = new HashMap();
        original.put(1, "one");
        HashMap<Int, String> copy = original.duplicate((key, value) -> (key, value))
                .as(HashMap<Int, String>);
        assert copy.size == 1;
        copy.put(2, "two");
        assert original.size == 1;
    }
}
