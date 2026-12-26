/**
 * Asserts the injection that the build gives this module, and prints nothing:
 *
 *     ./gradlew :manualTests:runXtc
 */
module TestInjections {
    void run() {
        @Inject("greeting") String greeting;
        assert greeting == "hello";
    }
}
