module TestContributionArguments {
    // only a synthetic constructor uses contribution arguments from the class header;
    // the compiler rejects unused arguments during name resolution, even if an explicit
    // constructor passes the same values
    class Base {
        construct(Int n) {}
    }

    // there is no shorthand default constructor
    class Unresolvable extends Base(noSuchName, alsoMissing) {  // expect-error: COMPILER-210
        construct(Int n) {
            construct Base(n);
        }
    }

    // there is no shorthand default constructor
    class Store extends Base(n) {  // expect-error: COMPILER-210
        construct(Int n) {
            construct Base(n);
        }
    }

    // the explicit constructor passes another parameter
    class OtherParameter(Int x, Int y) extends Base(x) {  // expect-error: COMPILER-188
        construct(Int x, Int y) {
            construct Base(y);
            this.x = x;
            this.y = y;
        }
    }

    // the explicit constructor passes another literal
    class OtherLiteral extends Base(1) {  // expect-error: COMPILER-188
        construct() {
            construct Base(2);
        }
    }

    // this would have been legal
    class OtherLiteral2 extends Base(1) {
    }

    // passing the same literal does not use the header argument
    class OtherLiteral3 extends Base(1) {  // expect-error: COMPILER-188
        construct() {
            construct Base(1);
        }
    }

    // the name is a parameter only of the explicit constructor
    class ConstructorParameter extends Base(n) {  // expect-error: COMPILER-188
        construct(Int n = 0) {
            construct Base(n);
        }
    }

    // repeating the expression does not use the header argument
    class SameExpression(Int x) extends Base(x + 1) {  // expect-error: COMPILER-188
        construct(Int x) {
            construct Base(x + 1);
            this.x = x;
        }
    }

    // an enum value needs a constructor without parameters
    enum Color {
        Red {
            construct(Int n = 0) {}
        },
        Green {  // expect-error: COMPILER-62
            construct(Int n) {}
        }
    }
}
