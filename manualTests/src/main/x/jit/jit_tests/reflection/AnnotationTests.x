/**
 * Tests for reflection.Annotation.
 */
class AnnotationTests {
    import ecstasy.reflect.Annotation;

    void run() {
        shouldDescribeMarker();
        shouldPreserveExplicitArguments();
        shouldResolveTrailingDefaults();
        shouldResolveSkippedDefault();
        shouldEscapeArguments();
        shouldEstimateArgumentListLength();
    }

    static annotation Marker {}
    static annotation Label(String text, Int count = 10, Char suffix = '!');
    static class Item {}

    Annotation annotationFor(Item item) {
        Type type = &item.type;
        assert Annotation anno := type.annotated();
        return anno;
    }

    void shouldDescribeMarker() {
        Annotation anno = annotationFor(new @Marker Item());
        assert anno.annoClass.baseTemplate.name == "Marker";
        assert anno.arguments.empty;
        assert anno.toString() == "@" + anno.annoClass.displayName;
        assert anno.estimateStringLength() == anno.toString().size;
    }

    void shouldPreserveExplicitArguments() {
        Annotation anno = annotationFor(new @Label("test", 3, '?') Item());
        assert anno.annoClass.baseTemplate.name == "Label";
        val args = anno.arguments;
        assert args.size == 3;
        assert args[0].value.as(String) == "test";
        assert args[1].value.as(Int) == 3;
        assert args[2].value.as(Char) == '?';
// TODO requires Argument.estimateStringLength() and Argument.appendTo()
//        assert anno.toString() == "@" + anno.annoClass.displayName + "(\"test\", 3, '?')";

        annotation Header(Bit flag, Nibble version, Int8 offset, UInt8 length);
        val fields = annotationFor(new @Header(1, 15, -3, 255) Item()).arguments;
        assert fields[0].value.as(Bit) == 1;
        assert fields[1].value.as(Nibble) == 15;
        assert fields[2].value.as(Int8) == -3;
        assert fields[3].value.as(UInt8) == 255;
    }

    void shouldResolveTrailingDefaults() {
        Annotation anno = annotationFor(new @Label("test") Item());
        val args = anno.arguments;
        assert args.size == 3;
        assert args[1].value.as(Int) == 10;
        assert args[2].value.as(Char) == '!';
    }

    void shouldResolveSkippedDefault() {
        Annotation anno = annotationFor(new @Label("test", suffix='?') Item());
        val args = anno.arguments;
        assert args.size == 3;
        assert args[1].value.as(Int) == 10;
        assert args[2].value.as(Char) == '?';
    }

    void shouldEstimateArgumentListLength() {
        Annotation anno = annotationFor(new @Label("test") Item());
        val args = anno.arguments;
        Int values = args[0].estimateStringLength() + args[1].estimateStringLength()
                   + args[2].estimateStringLength();
        Int overhead = ("@" + anno.annoClass.displayName + "(, , )").size;
// TODO requires Argument.estimateStringLength()
//        assert anno.estimateStringLength() == overhead + values;
    }

    void shouldEscapeArguments() {
        Annotation anno = annotationFor(new @Label("a\"b", 2, '\n') Item());
// TODO requires Argument.estimateStringLength() and Argument.appendTo()
//        assert anno.toString() == "@" + anno.annoClass.displayName + "(\"a\\\"b\", 2, '\\n')";
    }
}
