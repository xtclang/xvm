/**
 * Tests for reflection.Argument.
 */
class ArgumentTests {
    import ecstasy.reflect.Argument;

    void run() {
        shouldDescribeNamedArgument();
        shouldFormatStrings();
        shouldFormatAnnotationArguments();
    }

    void shouldDescribeNamedArgument() {
        val arg = new Argument<String>("hello", "text");
        assert arg.name == "text";
        assert arg.value == "hello";
        checkFormat(arg, "\"hello\"");
    }

    void shouldFormatStrings() {
        val empty = new Argument<String>("");
        assert empty.name == Null;
        checkFormat(empty, "\"\"");
        checkFormat(new Argument<String>("a\"b\\c"), "\"a\\\"b\\\\c\"");
    }

    void shouldFormatAnnotationArguments() {
        annotation Values(Char letter, Char separator, Int count, Boolean enabled);
        class Item {}
        Item item = new @Values('a', '\n', -42, True) Item();
        Type type = &item.type;
        assert ecstasy.reflect.Annotation anno := type.annotated();
        val args = anno.arguments;
        checkFormat(args[0], "'a'");
        checkFormat(args[1], "'\\n'");
        checkFormat(args[2], "-42");
        checkFormat(args[3], "True");
// TODO requires Argument.estimateStringLength() and Argument.appendTo()
//        assert anno.estimateStringLength() == anno.toString().size;
    }

    void checkFormat(Argument arg, String expected) {
// TODO requires Argument.estimateStringLength() and Argument.appendTo()
//        assert arg.toString() == expected;
//        assert arg.estimateStringLength() == expected.size;
    }
}
