module TestSelfAssignment {
    // a parameter that hides the property it was meant to set
    class Person(String name) {
        Int age = 0;

        void setAge(Int age) {
            age = age;  // expect-error: COMPILER-213 (age)
        }

        void setAgeThroughThis(Int age) {
            this.age = age;
        }
    }

    // a local variable
    Int testLocal() {
        Int count = 0;
        count = count;  // expect-error: COMPILER-213 (count)
        return count;
    }

    // inside the "if", both names resolve to a narrowed shadow of the parameter's register
    void testNarrowed(Object value) {
        if (value.is(String)) {
            value = value;  // expect-error: COMPILER-213 (value)
        }
    }

    // where a formal type is narrowed, each lookup of the variable makes a new narrowed shadow of
    // its register, so the two sides are different registers of the same variable
    class Box<Element> {
        void test(Element e) {
            if (Element.is(Type<Int>)) {
                e = e;  // expect-error: COMPILER-213 (e)
            }
        }
    }

    // two different variables
    Int testTwoVariables(Int first) {
        Int second = 0;
        second = first;
        return second;
    }

    // both branches of a ternary assign into the variable, which is not assigned to itself
    Int[] testTernary(Int[] values, Boolean copy) {
        values = copy ? values.toArray(Persistent) : values;
        return values;
    }

    // neither is the left operand of a "?:", which it then tests
    String testElvis(String? value) {
        value = value ?: "none";
        return value;
    }
}
