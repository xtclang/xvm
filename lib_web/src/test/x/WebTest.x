/**
 * Unit tests for the web module.
 */
module WebTest {
    package web   import web.xtclang.org;
    package xunit import xunit.xtclang.org;

    import web.http.ConnectionSettings;
    import web.http.ServerAnswers;

    import xunit.assertions.assertThrows;

    /**
     * [ConnectionSettings] take only settings in their ranges.
     */
    class ConnectionSettingsTest {
        @Test
        void theRangesEndsAreTaken() {
            ConnectionSettings settings = new ConnectionSettings(Duration.Second, 1Ki);
            assert settings.idleTimeout == Duration.Second && settings.requestHeaderSize == 1Ki;
            assert new ConnectionSettings(requestHeaderSize=1Mi).requestHeaderSize == 1Mi;
        }

        @Test
        void settingsOutsideTheRangesAreRejected() {
            for (Int size : [1Ki - 1, 1Mi + 1]) {
                IllegalArgument e = assertThrows(
                        () -> new ConnectionSettings(requestHeaderSize=size));
            }
            IllegalArgument e = assertThrows(() -> new ConnectionSettings(Duration.ofMillis(999)));
        }
    }

    /**
     * [ServerAnswers] take only headers that a server can send as they are.
     */
    class ServerAnswersTest {
        @Test
        void headersWithTabsAndLatin1AreTaken() {
            ServerAnswers answers = new ServerAnswers(["X-Test"="one\ttwo", "X-Name"="café"]);
            assert answers.headers == ["X-Test"="one\ttwo", "X-Name"="café"];
            assert !answers.close;
        }

        @Test
        void aClosedConnectionTakesNoHeaders() {
            assert new ServerAnswers(close=True).close;
            IllegalArgument e = assertThrows(() -> new ServerAnswers(["X-Test"="one"], close=True));
        }

        @Test
        void theServersOwnHeadersAreRejectedInAnyCase() {
            for (String name : ["Connection", "content-length", "CONTENT-TYPE", "Transfer-Encoding"]) {
                IllegalArgument e = assertThrows(() -> new ServerAnswers([name="x"]));
                assert e.message.indexOf(name.quoted());
            }
        }

        @Test
        void invalidNamesAndValuesAreRejected() {
            // control characters, DEL, and code points above 0xFF
            for (String value : ["one\r\nX-Injected: two", "one\d", "oneĀ"]) {
                IllegalArgument e = assertThrows(() -> new ServerAnswers(["X-Test"=value]));
            }
            IllegalArgument e = assertThrows(() -> new ServerAnswers(["X\r\nTest"="x"]));
        }

        @Test
        void theHeadersTakeAtMost8KiB() {
            // the name, ": ", the value and CRLF
            assert new ServerAnswers(["X"="v" * (8Ki - 5)]).headers.size == 1;
            IllegalArgument e = assertThrows(() -> new ServerAnswers(["X"="v" * (8Ki - 4)]));
        }
    }
}
