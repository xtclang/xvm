/**
 * Reflection JIT tests
 */
package reflection {

    static service SingletonService {}

    public const TestRunner {
        Boolean run() {
            @Inject Console console;
            console.print(">>>> Running reflection tests >>>>");

            Boolean passed = True;
            try {
                passed &= runTest(() -> new TypeTests().run());
                passed &= runTest(() -> new TypeTemplateTests().run());
                passed &= runTest(() -> new TypeParameterTests().run());
                passed &= runTest(() -> new TypedefTemplateTests().run());
                passed &= runTest(() -> new AnnotationTemplateTests().run());
                passed &= runTest(() -> new AnnotationTests().run());
                passed &= runTest(() -> new ArgumentTests().run());
                passed &= runTest(() -> new RegisterTests().run());
                passed &= runTest(() -> new MixinTests().run());
                passed &= runTest(() -> new FunctionTests().run());
                passed &= runTest(() -> new SignatureTests().run());
                passed &= runTest(() -> new ParameterTests().run());
                passed &= runTest(() -> new ReturnTests().run());
                passed &= runTest(() -> new MethodTests().run());
                passed &= runTest(() -> new ClassTests().run());
                passed &= runTest(() -> new ComponentTemplateTests().run());
                passed &= runTest(() -> new FileTemplateTests().run());
                passed &= runTest(() -> new ModuleTemplateTests().run());
                passed &= runTest(() -> new VersionTests().run());
                passed &= runTest(() -> new PackageTemplateTests().run());
                passed &= runTest(() -> new ClassTemplateTests().run());
                passed &= runTest(() -> new PropertyTests().run());
                passed &= runTest(() -> new RefTests().run());
                passed &= runTest(() -> new VarTests().run());
                passed &= runTest(() -> new PropertyTemplateTests().run());
                passed &= runTest(() -> new MethodTemplateTests().run());
                passed &= runTest(() -> new MultiMethodTemplateTests().run());
                passed &= runTest(() -> new ParameterTemplateTests().run());
            } catch (IllegalState e) {
                console.print(e);
            }

            console.print("<<<< Finished reflection tests <<<<<");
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
