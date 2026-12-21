
import ecstasy.numbers.IntConvertible;

package delegationTests {

    typedef String|Int as StringOrInt;

    void run() {
        testSimpleDelegation();
        testSuperDelegation();
        testDefaultDelegation();
        testStringableDelegation();
        testChildDelegation();
    }

    void testSimpleDelegation() {
        Test t = new Test("text", 17);
        assert t.showText() == "text";
        assert t.showValue() == 17;
        assert t.showNullable(19) == 19;
        assert t.showNullable(Null) == -1;

        Char ch = 'A';
        assert ch.toInt()    == 65;
        assert ch.toInt128() == 65;
        assert viaInterface(ch) == 65;

        Int viaInterface(IntConvertible value) = value.toInt();
    }

    service Test
            delegates ReportableAsString-Object(value1)
            delegates ReportableAsInt(value2)
            delegates ReportableAsNullableInt(value3) {

        construct(String text, Int value) {
            value1 = new ReportableString(text);
            value2 = new ReportableInt(value);
            value3 = new ReportableNullableInt();
        }
        private ReportableAsString      value1;
        private ReportableAsInt         value2;
        private ReportableAsNullableInt value3;
    }

    interface ReportableAsString {
        String showText();
    }

    interface ReportableAsInt {
        Int showValue();
    }

    interface ReportableAsNullableInt {
        Int showNullable(Int? value);
    }

    class ReportableString(String name)
            implements ReportableAsString {
        @Override String showText() = name;
    }

    class ReportableInt(Int value)
            implements ReportableAsInt {
        @Override Int showValue() = value;
    }

    class ReportableNullableInt
            implements ReportableAsNullableInt {
        @Override Int showNullable(Int? value) = value ?: -1;
    }

    void testSuperDelegation() {
        class Wrapper(ReportableAsString value1, ReportableAsNullableInt value2)
                delegates ReportableAsString-Object(value1)
                delegates ReportableAsNullableInt(value2) {
            @Override String showText() = super() + "!";
            @Override Int showNullable(Int? value) = super(value) + 1;
        }

        Wrapper wrapper = new Wrapper(new ReportableString("text"), new ReportableNullableInt());
        assert wrapper.showText() == "text!";
        assert wrapper.showNullable(19) == 20;
        assert wrapper.showNullable(Null) == 0;
    }

    void testDefaultDelegation() {
        interface Reportable {
            String report() = "default";
        }

        class Report implements Reportable {}

        class CustomReport implements Reportable {
            @Override String report() = "delegate";
        }

        class Wrapper(Reportable delegate)
                delegates Reportable-Object(delegate) {}

        // the delegate inherits the interface's default implementation
        Wrapper wrapper = new Wrapper(new Report());
        assert wrapper.report() == "default";

        // calling through the interface must still reach the delegate's override
        Wrapper custom = new Wrapper(new CustomReport());
        assert custom.report() == "delegate";
        assert viaInterface(custom) == "delegate";

        String viaInterface(Reportable reporter) = reporter.report();
    }

    void testStringableDelegation() {
        // the generated const methods must not replace the Stringable delegate
        const Wrapper(String text) delegates Stringable(text) {}

        Wrapper wrapper = new Wrapper("abc");
        assert wrapper.estimateStringLength() == 3;
        assert wrapper.toString() == "abc";
    }

    void testChildDelegation() {
        interface Reporter {
            String report();
        }

        class Report(String value) implements Reporter {
            @Override
            String report() = value;
        }

        class Parent {
            class Child(Reporter delegate)
                    delegates Reporter-Object(delegate) {
                String reportFromChild() = report() + "!";
            }
        }

        Parent.Child child = new Parent().new Child(new Report("child"));
        assert child.reportFromChild() == "child!";
    }
}
