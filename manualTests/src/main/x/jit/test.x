module test.examples.org {

    @Inject Console console;

    void run() {
        Object f = "a";
        console.print(f.size);

        Object f1 = Float:1.2;
        if (f1 == Double:1.2) {
            console.print("Bingo");
        }
    }
}
