/**
 * The parameters of a module's constructor have to have defaults, which the module gets when it runs.
 */
module TestModuleParams(Int count = 7, String text = "hello") {
    void run() {
        assert count == 7;
        assert text == "hello";
    }
}
