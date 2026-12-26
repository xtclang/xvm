/**
 * JIT tests for the net.xtclang.org library.
 */
package libnet {

    public const TestRunner {
        Boolean run() {
            @Inject Console console;
            console.print(">>>> Running libnet tests >>>>");

            Boolean passed = True;
            passed &= runTest(() -> new IPAddressTests().run());
            passed &= runTest(() -> new UriTests().run());

            console.print("<<<< Finished libnet tests <<<<<");
            return passed;
        }

        Boolean runTest(function void () test) {
            try {
                test();
                return True;
            } catch (IllegalState e) {
                @Inject Console console;
                console.print(e);
                return False;
            }
        }
    }
}
