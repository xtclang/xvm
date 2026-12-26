import net.Uri;

class UriTests {
    void run() {
        shouldIncludeQueryPrefixInOffset();
    }

    void shouldIncludeQueryPrefixInOffset() {
        val query = Uri.Section.Query;
        assert query.prefix == "?";
        assert query.end("x=1").offset == 4;
    }
}
