/**
 * Basic JIT tests
 */
package basic {

    public const TestRunner {
        Boolean run() {
            @Inject Console console;
            console.print(">>>> Running basic tests >>>>");

            Boolean passed = True;
            try {
                passed &= runTest(() -> annoTests.run());
                passed &= runTest(() -> assertTests.run());
                passed &= runTest(() -> assignTests.run());
                passed &= runTest(() -> callTests.run());
                passed &= runTest(() -> condMixinTests.run());
                passed &= runTest(() -> constuctTests.run());
                passed &= runTest(() -> delegationTests.run());
                passed &= runTest(() -> enumTests.run());
                passed &= runTest(() -> equalTests.run());
                passed &= runTest(() -> genericTests.run());
//                passed &= runTest(() -> longArmTests.testSimple());
                passed &= runTest(() -> innerOuterTests.run());
                passed &= runTest(() -> invocationTests.run());
                passed &= runTest(() -> lambdaTests.run());
                passed &= runTest(() -> mixinTests.run());
                passed &= runTest(() -> tryTests.run());
                passed &= runTest(() -> setPropertyTests.run());
                passed &= runTest(() -> propertyInitTests.run());
                passed &= runTest(() -> refTests.run());
                passed &= runTest(() -> constTests.run());
                passed &= runTest(() -> fbindTests.run());
                passed &= runTest(() -> exceptionTests.run());
                passed &= runTest(() -> stringTests.run());
                passed &= runTest(() -> literalTests.run());
                passed &= runTest(() -> mapTests.run());
                passed &= runTest(() -> tupleTests.run());
                passed &= runTest(() -> hashCollectorTests.run());
            } catch (IllegalState e) {
                console.print(e);
            }

            console.print("<<<< Finished basic tests <<<<<");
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
