package org.xvm.runtime.template._native.web;

import java.util.List;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import java.util.function.IntFunction;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.xvm.api.Connector;
import org.xvm.api.EmbeddingSupport;
import org.xvm.api.XdkModules;

import org.xvm.runtime.template._native.web.xRTServer.ConnectionSettings;
import org.xvm.runtime.template._native.web.xRTServer.ErrorAnswer;
import org.xvm.runtime.template._native.web.xRTServer.ErrorAnswers;
import org.xvm.runtime.template._native.web.xRTServer.HttpContextHandle;
import org.xvm.runtime.template._native.web.xRTServer.RequestHandler;
import org.xvm.runtime.template._native.web.xRTServer.RouteInfo;
import org.xvm.runtime.template._native.web.xRTServer.Router;
import org.xvm.runtime.template._native.web.xRTServer.ServerErrors;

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
 * through {@link ErrorAnswers}. By default they are Jetty's; when the application gives them
 * through its {@link ServerErrors}, they carry its headers and body and {@code Connection: close},
 * and if its handler fails, or gives an answer that the server cannot send, they are the server's
 * own again. The error answers of a request that a route has taken stay Jetty's.
 */
class ServerErrorsTest {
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
        try (RouterServer server = new RouterServer(null, SMALL_HEADERS)) {
            assertMisdirected(server.exchange(get("/x", CLOSE)));
            assertJettys(server.exchange(NOT_HTTP), HTTP_VERSION_NOT_SUPPORTED_505, "");
            assertJettys(server.exchange(NO_HOST_11), BAD_REQUEST_400, "No Host");
        }
    }

    @Test
    void theApplicationsAnswerAppliesToEveryUnroutedRequest() throws Exception {
        List<Integer> listAsked = new CopyOnWriteArrayList<>();
        ServerErrors  errors    = answering(nStatus -> {
            listAsked.add(nStatus);
            return ErrorAnswer.of(new String[] {"X-Test", "Date"}, new String[] {"one", DATE},
                    "status " + nStatus + '\n');
        });

        try (RouterServer server = new RouterServer(errors, SMALL_HEADERS)) {
            for (Unrouted unrouted : UNROUTED) {
                String[] asParts = assertAnswer(server.exchange(unrouted.request()),
                        unrouted.status(), "text/plain; charset=utf-8");
                assertTrue(asParts[0].contains("\r\nX-Test: one\r\n"), asParts[0]);
                assertEquals(List.of("Date: " + DATE), fields(asParts[0], "Date"), asParts[0]);
                assertEquals("status " + unrouted.status() + '\n', asParts[1], asParts[0]);
            }
        }
        assertEquals(UNROUTED.stream().map(Unrouted::status).toList(), listAsked);
    }

    @Test
    void theApplicationsHeadersAreSentAsGivenAndTheBodyIsUtf8() throws Exception {
        ServerErrors errors = answering(_ -> ErrorAnswer.of(
                new String[] {"Content-Type", "X-Test", "X-Test"},
                new String[] {"application/json", "one", "two"}, "\"café\""));

        try (RouterServer server = new RouterServer(errors, null)) {
            String[] asParts = assertAnswer(server.exchange(NO_ROUTE), MISDIRECTED_REQUEST_421,
                    "application/json");
            assertEquals(List.of("X-Test: one", "X-Test: two"), fields(asParts[0], "X-Test"),
                    asParts[0]);
            assertEquals(List.of("Content-Length: 7"), fields(asParts[0], "Content-Length"),
                    asParts[0]);
            // the answer is read as ISO-8859-1: these are the two bytes of the "é" in UTF-8
            assertEquals("\"cafÃ©\"", asParts[1], asParts[0]);
        }
    }

    @Test
    void withNoAnswerFromTheApplicationTheServerSendsItsOwn() throws Exception {
        ServerErrors errors = answering(_ -> {
            throw new IllegalStateException("the error handler failed");
        });

        try (RouterServer server = new RouterServer(errors, null)) {
            assertMisdirected(server.exchange(get("/x", CLOSE)));
            assertJettys(server.exchange(NOT_HTTP), HTTP_VERSION_NOT_SUPPORTED_505, "");
            assertJettys(server.exchange(NO_HOST_11), BAD_REQUEST_400, "No Host");
        }
    }

    @Test
    void theErrorAnswerOfARoutedRequestStaysJettys() throws Exception {
        ServerErrors errors = answering(_ -> ErrorAnswer.of(
                new String[] {"X-Test"}, new String[] {"one"}, "the application's"));

        try (RouterServer server = new RouterServer(errors, null)) {
            // a handler that fails before it answers, as one does whose application code throws
            server.router().addRoute("routed.example",
                    new RouteInfo(new RequestHandler(null, null, null) {
                        @Override
                        public void handle(HttpContextHandle hCtx) {
                            hCtx.complete(new IllegalStateException("the handler failed"));
                        }
                    }, 80, 443, null, null));

            String request = "GET /x HTTP/1.1\r\nHost: routed.example\r\n" + CLOSE + "\r\n";
            assertJettys(server.exchange(request), INTERNAL_SERVER_ERROR_500,
                    "java.lang.IllegalStateException: the handler failed");
        }
    }

    /**
     * @return the application's answers as a test gives them: from a function of the status, on
     *         another thread, as the application's service gives them
     */
    private static ServerErrors answering(IntFunction<ErrorAnswer> answers) {
        return new ServerErrors(null, null) {
            @Override
            protected CompletableFuture<ErrorAnswer> answer(int nStatus) {
                return CompletableFuture.supplyAsync(() -> answers.apply(nStatus));
            }
        };
    }

    /**
     * @return a request for a host that no route takes, with these header lines besides its Host
     */
    private static String get(String sPath, String sHeaders) {
        return "GET " + sPath + " HTTP/1.1\r\nHost: other.example\r\n" + sHeaders + "\r\n";
    }

    /**
     * @return the fields of the head with this name, in any case
     */
    private static List<String> fields(String sHead, String sName) {
        return List.of(sHead.split("\r\n")).stream()
                .filter(sField -> sField.regionMatches(true, 0, sName + ':', 0, sName.length() + 1))
                .toList();
    }

    /**
     * Check that the answer is the server's own 421 for a request that no route takes, with no
     * body.
     */
    private static void assertMisdirected(String answer) {
        assertTrue(answer.startsWith(RouterServer.statusLine(MISDIRECTED_REQUEST_421)), answer);
        assertFalse(answer.contains("\r\nContent-Type:"), answer);
        assertTrue(answer.endsWith("\r\n\r\n"), answer);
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
     * Check that all that came back is one answer from the application, with this status, this
     * content type as its only one, and {@code Connection: close}.
     *
     * @return the answer's head and its body
     */
    private static String[] assertAnswer(String answer, int nStatus, String sContentType) {
        String[] asParts = answer.split("\r\n\r\n", 2);
        assertEquals(2, asParts.length, answer);
        assertTrue(asParts[0].startsWith(RouterServer.statusLine(nStatus)), answer);
        assertEquals(List.of("Content-Type: " + sContentType), fields(asParts[0], "Content-Type"),
                answer);
        assertEquals(List.of("Connection: close"), fields(asParts[0], "Connection"), answer);
        assertFalse(asParts[1].contains("\r\nHTTP/1.1 "), answer); // a second answer
        return asParts;
    }
}
