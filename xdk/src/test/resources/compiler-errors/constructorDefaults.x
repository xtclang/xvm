module TestConstructorDefaults {
    // the explicit constructor has another default value
    class Appender(Int width, Boolean flush = True) {  // expect-error: COMPILER-211
        construct(Int width, Boolean flush = False) {
            this.width = width;
            this.flush = flush;
        }
        Int width;
        Boolean flush;
    }

    // the explicit constructor has no default value
    class Required(Int width = 4) {  // expect-error: COMPILER-212
        construct(Int width) {
            this.width = width;
        }
        Int width;
    }

    // the synthetic default constructor uses the extends arguments, so the undefined name
    // makes the implicit super constructor call fail
    class Seeded(Int seed) {}
    class Implicit extends Seeded(noSuchName) {}  // expect-error: COMPILER-38, COMPILER-103
}
