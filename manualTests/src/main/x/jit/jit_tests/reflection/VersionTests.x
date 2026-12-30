/**
 * Tests for reflection.Version.
 */
class VersionTests {
    import ecstasy.reflect.Version;

    void run() {
        shouldParseVersion();
        shouldRejectInvalidVersion();
        shouldNormalizeVersion();
        shouldCompareVersions();
        shouldCheckCompatibility();
        shouldFormatVersion();
    }

    void shouldParseVersion() {
        Version version = new Version("1.2.3+build7");
        assert version.GA;
        assert version.size == 3;
        assert version.number == 3;
        assert version.build == "build7";
        assert Version minor ?= version.parent;
        assert minor.number == 2;
        assert Version major ?= minor.parent;
        assert major.number == 1;
        assert major.parent == Null;
    }

    void shouldRejectInvalidVersion() {
        try {
            new Version(".1");
        } catch (IllegalArgument e) {
            return;
        }
        assert False;
    }

    void shouldNormalizeVersion() {
        Version normalized = new Version("1.2.0.0+build7").normalize();
        assert normalized.size == 2;
        assert normalized.toString() == "1.2";
        assert new Version("1.2+build7").normalize().build == Null;
    }

    void shouldCompareVersions() {
        assert new Version("1.2") == new Version("1.2.0");
        assert new Version("1.2+one") == new Version("1.2+two");
        assert new Version("1.9") < new Version("1.10");
        assert new Version("1.2-rc1") < new Version("1.2");
    }

    void shouldCheckCompatibility() {
// TODO the JIT cannot compile Version.satisfies() as it fails to correctly narrow a != Null check
//        Version actual = new Version("1.2.3");
//        assert actual.satisfies(new Version("1.2"));
//        assert actual.satisfies(new Version("1.2.2"));
//        assert !actual.satisfies(new Version("1.2.4"));
//        assert !actual.satisfies(new Version("1.1.3"));
    }

    void shouldFormatVersion() {
        Version version = new Version("1.2.3+build7");
        assert version.toString() == "1.2.3+build7";
        assert version.estimateStringLength() == version.toString().size;

        StringBuffer buf = new StringBuffer();
        version.appendTo(buf, True);
        assert buf.toString() == "1.2.3";
    }
}
