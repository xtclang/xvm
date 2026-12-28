/** A shop's prices. */
module Shop {
    /** Something with a price. */
    interface Priced {
        @RO Int price;
    }

    const Book(String title, Int price) implements Priced;

    const Pen(Int price) implements Priced;

    /** The sum of the prices of the items. */
    Int total(Priced[] items) {
        Int sum = 0;
        for (Priced item : items) {
            sum += item.price;
        }
        return sum;
    }

    Int average(Priced[] items) {
        val sum = total(items);
        return sum / items.size;
    }

    void run() {
        @Inject Console console;
        console.print($"total {total([new Book("Ecstasy", 30), new Pen(2)])}");
        console.print($"hello {console.readLine("name? ")}");
    }

    @Test
    void shouldAverage() {
        assert average([new Pen(2), new Pen(4)]) == 3;
    }

    @Test
    void shouldFail() {
        assert average([new Pen(2)]) == 3;
    }
}
