/**
 * Tests for reflection.AnnotationTemplate.
 */
class AnnotationTemplateTests {
    import ecstasy.reflect.AnnotationTemplate;

    void run() {
        shouldDescribeMarker();
        shouldPreserveArguments();
        shouldDescribePropertyAnnotation();
        shouldOmitTrailingDefaults();
    }

    static annotation Marker {}
    static annotation Label(String text, Int count = 10, Char suffix = '!');

    static class Item {
        @RO String title.get() = "item";
    }

    AnnotationTemplate annotationFor(Item item) {
        Type type = &item.type;
        assert AnnotationTemplate anno := type.template.annotated();
        return anno;
    }

    void shouldDescribeMarker() {
        AnnotationTemplate anno = annotationFor(new @Marker Item());
        assert anno.template.name == "Marker";
        assert anno.arguments.empty;
    }

    void shouldPreserveArguments() {
        AnnotationTemplate anno = annotationFor(new @Label("test", 3, '?') Item());
        assert anno.template.name == "Label";
        val args = anno.arguments;
        assert args.size == 3;
        assert args[0].value.as(String) == "test";
        assert args[1].value.as(Int) == 3;
        assert args[2].value.as(Char) == '?';

// TODO: TypeTemplate.annotate() drops the annotation arguments
//       Consider wrapping each Argument.value in a JIT equivalent of HandleConstant for
//       ensureAnnotatedTypeConstant(), as in xRTTypeTemplate.invokeAnnotate().
//        Type type = Item;
//        assert AnnotationTemplate reapplied := type.template.annotate(anno).annotated();
//        val values = reapplied.arguments;
//        assert values.size == 3;
//        assert values[0].value.as(String) == "test";
//        assert values[1].value.as(Int) == 3;
//        assert values[2].value.as(Char) == '?';
    }

    void shouldDescribePropertyAnnotation() {
        Type type = Item;
        assert Class clz := type.fromClass();
        val prop = clz.baseTemplate.properties[0];
        assert AnnotationTemplate anno := prop.findAnnotation("RO");
        assert anno.template.name == "RO";
        assert anno.arguments.empty;
    }

    void shouldOmitTrailingDefaults() {
        AnnotationTemplate anno = annotationFor(new @Label("test") Item());
        val args = anno.arguments;
        assert args.size == 1;
        assert args[0].value.as(String) == "test";
    }
}
