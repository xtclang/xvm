/**
 * Tests for reflection.Mixin.
 */
class MixinTests {
    import ecstasy.reflect.Mixin;

    void run() {
        shouldDescribeMixin();
        shouldFormatMixin();
    }

    static mixin Feature {}

    void shouldDescribeMixin() {
        Mixin info = new Mixin(Feature);
        assert info.mixinClass.baseTemplate.name == "Feature";
        assert info.mixinClass.baseTemplate.format == Mixin;
    }

    void shouldFormatMixin() {
        Class  feature  = Feature;
        Mixin  info     = new Mixin(feature);
        String expected = "mixin " + feature.displayName;
        assert info.estimateStringLength() == expected.size;
        assert info.toString() == expected;

        StringBuffer buf = new StringBuffer();
        buf.addAll("prefix ");
        info.appendTo(buf);
        assert buf.toString() == "prefix " + expected;
    }
}
