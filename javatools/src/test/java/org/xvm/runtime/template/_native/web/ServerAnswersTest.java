package org.xvm.runtime.template._native.web;

import java.util.List;

import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpStatus;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.xvm.api.Connector;
import org.xvm.api.EmbeddingSupport;
import org.xvm.api.XdkModules;

import org.xvm.runtime.template._native.web.xRTServer.ConnectionSettings;
import org.xvm.runtime.template._native.web.xRTServer.ErrorAnswers;
import org.xvm.runtime.template._native.web.xRTServer.HttpContextHandle;
import org.xvm.runtime.template._native.web.xRTServer.RequestHandler;
import org.xvm.runtime.template._native.web.xRTServer.RouteInfo;
import org.xvm.runtime.template._native.web.xRTServer.Router;
import org.xvm.runtime.template._native.web.xRTServer.ServerAnswers;

import static org.eclipse.jetty.http.HttpStatus.BAD_REQUEST_400;
import static org.eclipse.jetty.http.HttpStatus.EXPECTATION_FAILED_417;
import static org.eclipse.jetty.http.HttpStatus.HTTP_VERSION_NOT_SUPPORTED_505;
import static org.eclipse.jetty.http.HttpStatus.INTERNAL_SERVER_ERROR_500;
import static org.eclipse.jetty.http.HttpStatus.MISDIRECTED_REQUEST_421;
import static org.eclipse.jetty.http.HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE_431;
import static org.eclipse.jetty.http.HttpStatus.UPGRADE_REQUIRED_426;
import static org.eclipse.jetty.http.HttpStatus.URI_TOO_LONG_414;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The answers that the server sends by itself before routing a request, which no handler sees:
 * the {@link Router}'s 421 for a request that no route takes, and Jetty's error answers, which go
 * through {@link ErrorAnswers}. By default they are Jetty's; once the application chooses, they
 * carry its headers, a plain text body and {@code Connection: close}, or the connection is closed
 * with nothing sent. The error answers of a request that a route has taken stay Jetty's.
 */
class ServerAnswersTest {
    private static final String CLOSE      = "Connection: close\r\n";
    private static final String NO_ROUTE   = get("/x?q=1", "");
    private static final String NO_HOST_11 = "GET /x HTTP/1.1\r\n\r\n";
    private static final String NOT_HTTP   = "NOT HTTP\r\n\r\n" + NO_ROUTE;
    private static final String DATE       = "Sun, 06 Nov 1994 08:49:37 GMT";

    private record Unrouted(String request, int status) {}

    // the requests that no handler sees, with the status of the application's answer. Jetty
    // refuses an Upgrade header that comes without "Connection: Upgrade", whatever it names, and
    // keeps the connection open after its own 400 for an illegal path and its 414, unless the
    // request closes it
    private static final List<Unrouted> UNROUTED = List.of(
            new Unrouted(NO_ROUTE, MISDIRECTED_REQUEST_421),
            new Unrouted(NO_HOST_11, BAD_REQUEST_400),
            new Unrouted(NOT_HTTP, BAD_REQUEST_400), // Jetty's is a 505
            new Unrouted(get("/x/../../y", ""), BAD_REQUEST_400),
            new Unrouted(get("/<script>x</script>", CLOSE), BAD_REQUEST_400),
            new Unrouted(get("/x", "Upgrade: websocket\r\n"), BAD_REQUEST_400),
            new Unrouted(get("/" + "x".repeat(2_048), CLOSE), URI_TOO_LONG_414),
            new Unrouted(get("/x", "Expect: unknown\r\n"), EXPECTATION_FAILED_417),
            new Unrouted("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n", UPGRADE_REQUIRED_426),
            new Unrouted(get("/x", "X-Large: " + "x".repeat(2_048) + "\r\n"),
                    REQUEST_HEADER_FIELDS_TOO_LARGE_431));

    // 1 KiB, so that the 414 and the 431 come from the setting: Jetty's 8 KiB would route them
    private static final ConnectionSettings SMALL_HEADERS = new ConnectionSettings(-1, 1_024);

    private static final ServerAnswers WITH_HEADERS = new ServerAnswers(
            HttpFields.build().add("X-Test", "one").add("Date", DATE).asImmutable(), false);
    private static final ServerAnswers CLOSING      = new ServerAnswers(HttpFields.EMPTY, true);

    private static Connector connector;

    /**
     * Start a runtime, whose templates the {@link HttpContextHandle} of a routed request needs.
     */
    @BeforeAll
    static void startRuntime() throws Exception {
        // an interpreter of the test's own, as the API's tests make; its constructor is the API
        // package's
        var make = EmbeddingSupport.class.getDeclaredConstructor();
        make.setAccessible(true);
        connector = make.newInstance()
                .configure(XdkModules.repository(), null)
                .ensureConnector();
    }

    @AfterAll
    static void stopRuntime() {
        connector.shutdown();
    }

    @Test
    void byDefaultTheAnswersAreJettys() throws Exception {
        try (RouterServer server = new RouterServer(SMALL_HEADERS)) {
            String answer = server.exchange(get("/x", CLOSE));
            assertTrue(answer.startsWith(RouterServer.statusLine(MISDIRECTED_REQUEST_421)), answer);
            assertFalse(answer.contains("\r\nContent-Type:"), answer);
            assertTrue(answer.endsWith("\r\n\r\n"), answer); // with no body

            assertJettys(server.exchange(NOT_HTTP), HTTP_VERSION_NOT_SUPPORTED_505, "");
            assertJettys(server.exchange(NO_HOST_11), BAD_REQUEST_400, "No Host");
        }
    }

    @Test
    void theApplicationsChoiceAppliesToEveryUnroutedRequest() throws Exception {
        try (RouterServer server = new RouterServer(SMALL_HEADERS)) {
            for (Unrouted unrouted : UNROUTED) {
                server.router().setAnswers(WITH_HEADERS);
                assertAnswer(server.exchange(unrouted.request()), unrouted.status());

                server.router().setAnswers(CLOSING);
                assertEquals("", server.exchange(unrouted.request()), unrouted.request());
            }
        }
    }

    @Test
    void theErrorAnswerOfARoutedRequestStaysJettys() throws Exception {
        try (RouterServer server = new RouterServer()) {
            // a handler that fails before it answers, as one does whose application code throws
            server.router().addRoute("routed.example",
                    new RouteInfo(new RequestHandler(null, null, null) {
                        @Override
                        public void handle(HttpContextHandle hCtx) {
                            hCtx.complete(new IllegalStateException("the handler failed"));
                        }
                    }, 80, 443, null, null));

            String request = "GET /x HTTP/1.1\r\nHost: routed.example\r\n" + CLOSE + "\r\n";
            for (ServerAnswers answers : List.of(WITH_HEADERS, CLOSING)) {
                server.router().setAnswers(answers);
                assertJettys(server.exchange(request), INTERNAL_SERVER_ERROR_500,
                        "java.lang.IllegalStateException: the handler failed");
            }
        }
    }

    /**
     * @return a request for a host that no route takes, with these header lines besides its Host
     */
    private static String get(String sPath, String sHeaders) {
        return "GET " + sPath + " HTTP/1.1\r\nHost: other.example\r\n" + sHeaders + "\r\n";
    }

    /**
     * Check that the answer is Jetty's own error answer, with this status and a message that starts
     * as specified, an HTML body, and none of the application's headers.
     */
    private static void assertJettys(String answer, int nStatus, String sMessage) {
        assertTrue(answer.startsWith(RouterServer.statusLine(nStatus)), answer);
        assertTrue(answer.contains("\r\nContent-Type: text/html"), answer);
        assertTrue(answer.contains("<h2>HTTP ERROR " + nStatus + ' ' + sMessage), answer);
        assertFalse(answer.contains("X-Test"), answer);
    }

    /**
     * Check that all that came back is one answer with this status, the application's headers,
     * its Date in place of Jetty's, {@code Connection: close} and the status's reason phrase as a
     * plain text body, which holds nothing of the request.
     */
    private static void assertAnswer(String answer, int nStatus) {
        String[] asParts = answer.split("\r\n\r\n", 2);
        assertEquals(2, asParts.length, answer);

        List<String> listFields = List.of(asParts[0].split("\r\n"));
        assertTrue(listFields.getFirst().startsWith(RouterServer.statusLine(nStatus)), answer);
        assertTrue(listFields.containsAll(List.of("X-Test: one", "Date: " + DATE,
                "Connection: close", "Content-Type: text/plain; charset=utf-8")), answer);
        assertEquals(1, listFields.stream()
                .filter(sField -> sField.regionMatches(true, 0, "Date:", 0, 5)).count(), answer);
        assertEquals(HttpStatus.getMessage(nStatus) + '\n', asParts[1], answer);
    }
}
