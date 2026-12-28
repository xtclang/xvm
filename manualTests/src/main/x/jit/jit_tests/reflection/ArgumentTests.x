/**
 * Tests for reflection.Argument.
 */
class ArgumentTests {
    import ecstasy.reflect.Argument;

    void run() {
        shouldDescribeNamedArgument();
        shouldConstructCharArguments();
        shouldConstructPrimitiveArgument();
        shouldFormatStrings();
        shouldFormatAnnotationArguments();
    }

    void shouldDescribeNamedArgument() {
        val arg = new Argument<String>("hello", "text");
        assert arg.name == "text";
        assert arg.value == "hello";
        checkFormat(arg, "\"hello\"");
    }

    void shouldConstructCharArguments() {
        val letter = new Argument<Char>('a');
        assert letter.name == Null;
        assert letter.value == 'a';

        val separator = new Argument<Char>('\n', "separator");
        assert separator.name == "separator";
        assert separator.value == '\n';
    }

    void shouldConstructPrimitiveArgument() {
        checkFormat(new Argument<String>("hello"), "\"hello\"");
        checkFormat(new Argument<Char>('a'), "'a'");
        checkFormat(new Argument<Int>(-42), "-42");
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
        assert anno.estimateStringLength() == anno.toString().size;
    }

    void checkFormat(Argument arg, String expected) {
        assert arg.toString() == expected;
        assert arg.estimateStringLength() == expected.size;
    }
}
