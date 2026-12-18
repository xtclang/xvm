/**
 * Widen between two Array specializations without changing the element storage.
 */
module orderableArrayWidening.examples.org {
    void run() {
        String[] strings = ["a", "b"];
        assert count(strings) == 2;

        Int count(Orderable[] values) = values.size;
    }
}
