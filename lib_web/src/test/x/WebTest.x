/**
 * Unit tests for the web module.
 */
module WebTest {
    package web   import web.xtclang.org;
    package xunit import xunit.xtclang.org;

    import web.Header;
    import web.HttpStatus;

    import web.http.DefaultSettings;
    import web.http.ServerErrorHandler;
    import web.http.ServerSettings;

    import xunit.assertions.assertThrows;

    /**
     * [ServerSettings] take only settings in their ranges, and the default sets none.
     */
    class ServerSettingsTest {
        @Test
        void theDefaultSetsNothing() {
            assert DefaultSettings.idleTimeout == Null && DefaultSettings.requestHeaderSize == Null
                    && DefaultSettings.onError == Null;
        }

        @Test
        void theRangesEndsAreTaken() {
            ServerSettings settings = new ServerSettings(Duration.Second, 1Ki);
            assert settings.idleTimeout == Duration.Second && settings.requestHeaderSize == 1Ki;
            assert new ServerSettings(requestHeaderSize=1Mi).requestHeaderSize == 1Mi;
        }

        @Test
        void settingsOutsideTheRangesAreRejected() {
            for (Int size : [1Ki - 1, 1Mi + 1]) {
                IllegalArgument e = assertThrows(() -> new ServerSettings(requestHeaderSize=size));
            }
            IllegalArgument e = assertThrows(() -> new ServerSettings(Duration.ofMillis(999)));
        }

        @Test
        void theErrorHandlerIsKept() {
            ServerErrorHandler onError  = status -> ([], status.reason);
            ServerSettings     settings = new ServerSettings(onError=onError);
            assert ServerErrorHandler handler ?= settings.onError;
            (Header.Entry[] headers, String body) = handler(HttpStatus.MisdirectedRequest);
            assert headers.empty && body == "Misdirected Request";
        }
    }
}
