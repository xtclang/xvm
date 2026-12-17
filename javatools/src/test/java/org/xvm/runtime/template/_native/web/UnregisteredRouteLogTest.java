package org.xvm.runtime.template._native.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;

import java.nio.charset.StandardCharsets;

import java.util.List;

import org.eclipse.jetty.http.HttpStatus;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.xvm.runtime.template._native.web.xRTServer.RouteInfo;
import org.xvm.runtime.template._native.web.xRTServer.Router;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The trace that the {@link Router} prints for a request that no route takes carries neither the
 * Host header, nor the path, nor the query: they are the client's text, and a server's operator
 * may be bound not to log them. It says where the request arrived, where it came from, and why no
 * route took it.
 */
class UnregisteredRouteLogTest {
    private static final String QUERY      = "GET /secret-path?token=query-secret HTTP/1.1\r\n";
    private static final String CLOSE      = "Connection: close\r\n\r\n";
    private static final String REGISTERED = QUERY + "Host: registered.example\r\n" + CLOSE;

    private final PrintStream           originalErr = System.err;
    private final ByteArrayOutputStream errContent  = new ByteArrayOutputStream();

    @BeforeEach
    void captureErr() {
        System.setErr(new PrintStream(errContent, true, StandardCharsets.UTF_8));
    }

    @AfterEach
    void restoreErr() {
        System.setErr(originalErr);
    }

    @Test
    void aRequestForAnotherHostIsLoggedWithoutItsHostPathOrQuery() throws Exception {
        try (RouterServer server = new RouterServer()) {
            assertMisrouted(server, QUERY + "Host: header-secret.example\r\n" + CLOSE, "http",
                    "(no route for its host)");
        }
    }

    @Test
    void aRequestWithNoHostIsLoggedWithoutItsPathOrQuery() throws Exception {
        try (RouterServer server = new RouterServer()) {
            assertMisrouted(server, "GET /secret-path?token=query-secret HTTP/1.0\r\n\r\n",
                    "http", "(no Host header)");
        }
    }

    @Test
    void aRequestForAnotherPortOfARouteNamesTheRoutesPort() throws Exception {
        try (RouterServer server = new RouterServer()) {
            addRoute(server.router());
            assertMisrouted(server, REGISTERED, "http", "(its host's route takes port 8080)");
        }
    }

    @Test
    void aSecureRequestForAnotherPortOfARouteNamesTheRoutesHttpsPort() throws Exception {
        try (RouterServer server = new RouterServer(true)) {
            addRoute(server.router());
            assertMisrouted(server, REGISTERED, "https", "(its host's route takes port 8443)");
        }
    }

    /**
     * Register a route for "registered.example" on ports 8080 and 8443, which the requests never
     * name, so its request handler is never reached.
     */
    private static void addRoute(Router router) {
        router.addRoute("registered.example", new RouteInfo(null, 8080, 8443, null, null));
    }

    /**
     * Check that the request gets the 421, and a trace with the scheme, the server's address, the
     * client's address and the reason, but none of the request's text.
     */
    private void assertMisrouted(RouterServer server, String sRequest, String sScheme,
                                 String sReason) throws IOException {
        String answer = server.exchange(sRequest);
        assertTrue(answer.startsWith(RouterServer.statusLine(HttpStatus.MISDIRECTED_REQUEST_421)),
                answer);

        String log = errContent.toString(StandardCharsets.UTF_8);
        assertTrue(log.contains(" Trace: Request for unregistered route: " + sScheme + " at " +
                RouterServer.HOST + ':' + server.port() + " from 127.0.0.1 " + sReason), log);
        List.of("header-secret", "secret-path", "query-secret", "registered.example")
                .forEach(secret -> assertFalse(log.contains(secret), log));
    }
}
