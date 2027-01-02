/**
 * JIT tests for Ecstasy Number classes.
 */
package numbers {

    public const TestRunner {
        Boolean run() {
            @Inject Console console;
            console.print(">>>> Running numbers Tests >>>>");

            Boolean passed = True;
            try {
                passed &= runTest(() -> new IntNumberTests().run());
                passed &= runTest(() -> new IntegerParsingTests().run());
                passed &= runTest(() -> new FloatingParsingTests().run());
                passed &= runTest(() -> new Int64Tests().run());
                passed &= runTest(() -> new Int128Tests().run());
                passed &= runTest(() -> new UInt128Tests().run());
                passed &= runTest(() -> new Int8ConvertTests().run());
                passed &= runTest(() -> new Int16ConvertTests().run());
                passed &= runTest(() -> new Int32ConvertTests().run());
                passed &= runTest(() -> new Int64ConvertTests().run());
                passed &= runTest(() -> new UInt8ConvertTests().run());
                passed &= runTest(() -> new UInt16ConvertTests().run());
                passed &= runTest(() -> new UInt32ConvertTests().run());
                passed &= runTest(() -> new UInt64ConvertTests().run());
                passed &= runTest(() -> new IntNConvertTests().run());
                passed &= runTest(() -> new UIntNConvertTests().run());

                passed &= runTest(() -> new Dec32Tests().run());
                passed &= runTest(() -> new Dec64Tests().run());
                passed &= runTest(() -> new Dec128Tests().run());
                passed &= runTest(() -> new Dec32ConvertTests().run());
                passed &= runTest(() -> new Dec64ConvertTests().run());
                passed &= runTest(() -> new Dec128ConvertTests().run());

                passed &= runTest(() -> new Float8Tests().run());

                // The shared Float16, Float8e4, Float8e5 and BFloat16 tests run separately
                // in the TestSmallFloats module via runSmallFloatsJit.
                passed &= runTest(() -> new Float32Tests().run());
                passed &= runTest(() -> new Float64Tests().run());
                passed &= runTest(() -> new Float128Tests().run());
                passed &= runTest(() -> new NumericLiteralTests().run());
                passed &= runTest(() -> new Float32ConvertTests().run());
                passed &= runTest(() -> new Float64ConvertTests().run());

                passed &= runTest(() -> new IntNTests().run());
                passed &= runTest(() -> new UIntNTests().run());

                passed &= runTest(() -> new NibbleTests().run());
                passed &= runTest(() -> new NumberTests().run());
                passed &= runTest(() -> new FPNumberTests().run());

                passed &= runTest(() -> new BitsToNumberConversionTests().run());
            } catch (IllegalState e) {
                console.print(e);
            }

            console.print("<<<< Finished numbers Tests <<<<<");
            return passed;
        }

        Boolean runTest(function void () test) {
            try {
                test();
                return True;
            } catch (IllegalState e) {
                @Inject Console console;
                console.print(e);
            }
            return False;
        }
    }
}
