package org.xvm.runtime.template._native.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;

import java.nio.charset.StandardCharsets;

import java.util.List;

import org.junit.jupiter.api.Test;

import org.xvm.runtime.template._native.web.xRTServer.RouteInfo;

import static org.eclipse.jetty.http.HttpStatus.MISDIRECTED_REQUEST_421;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The trace that the {@link xRTServer.Router} prints for a request that no route takes carries
 * neither the Host header, nor the path, nor the query: they are the client's text, and a server's
 * operator may be bound not to log them. It says where the request arrived, where it came from,
 * and why no route took it.
 */
class UnregisteredRouteLogTest {
    private static final String QUERY = "GET /secret-path?token=query-secret HTTP/1.1\r\n";
    private static final String CLOSE = "Connection: close\r\n\r\n";

    @Test
    void theTraceCarriesNeitherTheHostNorThePathNorTheQuery() throws Exception {
        PrintStream originalErr = System.err;
        var         errContent  = new ByteArrayOutputStream();
        System.setErr(new PrintStream(errContent, true, StandardCharsets.UTF_8));
        try (RouterServer server = new RouterServer()) {
            // a route on ports that the requests never name, so its handler is never reached
            server.router().addRoute("registered.example",
                    new RouteInfo(null, 8080, 8443, null, null));

            assertMisdirected(server, QUERY + "Host: header-secret.example\r\n" + CLOSE);
            assertMisdirected(server, "GET /secret-path?token=query-secret HTTP/1.0\r\n\r\n");
            assertMisdirected(server, QUERY + "Host: registered.example\r\n" + CLOSE);

            String log    = errContent.toString(StandardCharsets.UTF_8);
            String sTrace = " Trace: Request for unregistered route: http at " +
                    RouterServer.HOST + ':' + server.port() + " from 127.0.0.1 ";
            for (String sReason : List.of("(no route for its host)", "(no Host header)",
                    "(its host's route takes port 8080)")) {
                assertTrue(log.contains(sTrace + sReason), log);
            }
            for (String sSecret : List.of("header-secret", "secret-path", "query-secret",
                    "registered.example")) {
                assertFalse(log.contains(sSecret), log);
            }
        } finally {
            System.setErr(originalErr);
        }
    }

    private static void assertMisdirected(RouterServer server, String sRequest)
            throws IOException {
        String answer = server.exchange(sRequest);
        assertTrue(answer.startsWith(RouterServer.statusLine(MISDIRECTED_REQUEST_421)), answer);
    }
}
