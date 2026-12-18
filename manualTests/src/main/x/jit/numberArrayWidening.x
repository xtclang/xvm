/**
 * An Int[] must be usable as a Number[] despite its specialized primitive storage.
 */
module numberArrayWidening.examples.org {
    void run() {
        Int[] ints = [1, 2];
        assert count(ints) == 2;

        Int count(Number[] numbers) = numbers.size;
    }
}
