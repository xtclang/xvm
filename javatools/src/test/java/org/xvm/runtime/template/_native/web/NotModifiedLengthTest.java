package org.xvm.runtime.template._native.web;

import java.io.IOException;

import java.util.List;

import org.eclipse.jetty.http.HttpFields;

import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;

import org.eclipse.jetty.util.Callback;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.xvm.runtime.template._native.web.xRTServer.HttpContextHandle;

import static org.eclipse.jetty.http.HttpStatus.NOT_FOUND_404;
import static org.eclipse.jetty.http.HttpStatus.NOT_MODIFIED_304;
import static org.eclipse.jetty.http.HttpStatus.NO_CONTENT_204;
import static org.eclipse.jetty.http.HttpStatus.OK_200;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A 304 (Not Modified) answer that the application gives no Content-Length goes out with none:
 * Jetty would add {@code Content-Length: 0}, which RFC 9110 section 8.6 does not allow on a 304
 * for a resource that is not empty. The tests send raw requests to a {@link RouterServer} whose
 * handler ends each answer with {@link HttpContextHandle#writeResponse}, as the bridge's last
 * body write does, since an {@link HttpContextHandle} itself needs a running Ecstasy runtime. The
 * request's {@value #STATUS} header names the status, {@value #LENGTH} a Content-Length to set as
 * the application's headers are set, and {@value #JETTY} has Jetty write the answer alone.
 */
class NotModifiedLengthTest {
    private static final String STATUS         = "Test-Status";
    private static final String LENGTH         = "Test-Length";
    private static final String JETTY          = "Test-Jetty";
    private static final String CONTENT_LENGTH = "Content-Length:";

    private static RouterServer server;

    @BeforeAll
    static void startServer() throws Exception {
        server = new RouterServer(new Handler.Abstract.NonBlocking() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) {
                HttpFields fields  = request.getHeaders();
                String     sLength = fields.get(LENGTH);
                response.setStatus(Integer.parseInt(fields.get(STATUS)));
                if (sLength != null) {
                    response.getHeaders().add("Content-Length", sLength);
                }
                if (fields.contains(JETTY)) {
                    response.write(true, null, callback);
                } else {
                    HttpContextHandle.writeResponse(response, true, null, callback);
                }
                return true;
            }
        });
    }

    @AfterAll
    static void stopServer() throws Exception {
        if (server != null) {
            server.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD"})
    void a304WithoutALengthGoesOutWithoutOne(String sMethod) throws IOException {
        List<String> heads = heads(exchange(request(sMethod, NOT_MODIFIED_304, ""),
                                            request("GET", OK_200, "")));

        assertTrue(heads.getFirst().startsWith(RouterServer.statusLine(NOT_MODIFIED_304)),
                heads.getFirst());
        assertEquals(List.of(), contentLengths(heads.getFirst()));
    }

    @Test
    void aLengthThatTheApplicationSetIsKept() throws IOException {
        List<String> heads = heads(exchange(request("GET", NOT_MODIFIED_304, LENGTH + ": 1234\r\n"),
                                            request("GET", OK_200, "")));

        assertTrue(heads.getFirst().startsWith(RouterServer.statusLine(NOT_MODIFIED_304)),
                heads.getFirst());
        assertEquals(List.of("1234"), contentLengths(heads.getFirst()));
    }

    /**
     * The cause: if this fails, Jetty no longer adds the length on its own, and the empty write
     * that {@link HttpContextHandle#writeResponse} commits a 304's headers with may be dropped.
     */
    @Test
    void jettyAloneGivesA304AZeroLength() throws IOException {
        List<String> heads = heads(exchange(request("GET", NOT_MODIFIED_304, JETTY + ": true\r\n"),
                                            request("GET", OK_200, "")));

        assertEquals(List.of("0"), contentLengths(heads.getFirst()));
    }

    @ParameterizedTest
    @CsvSource({"GET, " + OK_200, "GET, " + NO_CONTENT_204, "GET, " + NOT_FOUND_404,
                "HEAD, " + OK_200, "HEAD, " + NO_CONTENT_204})
    void otherAnswersAreTheOnesJettySendsAlone(String sMethod, int nStatus) throws IOException {
        String sJetty = withoutDate(exchange(request(sMethod, nStatus, JETTY + ": true\r\n")));

        assertTrue(sJetty.startsWith(RouterServer.statusLine(nStatus)), sJetty);
        assertEquals(sJetty, withoutDate(exchange(request(sMethod, nStatus, ""))));
    }

    /**
     * @param sMethod   the request's method
     * @param nStatus   the status for the server to answer with
     * @param sHeaders  more header lines, each ending with CRLF
     *
     * @return the request's head without the blank line that ends it
     */
    private static String request(String sMethod, int nStatus, String sHeaders) {
        return "%s / HTTP/1.1\r\nHost: %s\r\n%s: %d\r\n%s".formatted(
                sMethod, RouterServer.HOST, STATUS, nStatus, sHeaders);
    }

    /**
     * Send the requests on one connection, the last of them with {@code Connection: close}, and
     * read the answers until the server closes the connection.
     *
     * @param asRequests  the requests' heads, as {@link #request} makes them
     *
     * @return what the server sent, as ISO-8859-1 text
     */
    private static String exchange(String... asRequests) throws IOException {
        return server.exchange(String.join("\r\n", asRequests) + "Connection: close\r\n\r\n");
    }

    /**
     * @param sAnswer  an answer, as {@link #exchange} returns it
     *
     * @return the answer without its Date header line, which Jetty sets from the clock
     */
    private static String withoutDate(String sAnswer) {
        return sAnswer.replaceAll("(?m)^Date: [^\r\n]*\r\n", "");
    }

    /**
     * Split the answers to a request and to the GET answered with 200 that follows it on the same
     * connection into their heads. Neither answer has a body, so they come back as two heads only
     * if the first one is framed right.
     *
     * @param sAnswers  the answers, as {@link #exchange} returns them
     *
     * @return the answers' status and header lines
     */
    private static List<String> heads(String sAnswers) {
        assertTrue(sAnswers.endsWith("\r\n\r\n"), sAnswers);
        List<String> heads = List.of(sAnswers.split("\r\n\r\n"));
        assertEquals(2, heads.size(), sAnswers);
        assertTrue(heads.getLast().startsWith(RouterServer.statusLine(OK_200)), sAnswers);
        return heads;
    }

    /**
     * @param sHead  an answer's head
     *
     * @return the values of its Content-Length header lines
     */
    private static List<String> contentLengths(String sHead) {
        return sHead.lines()
                .filter(sLine -> sLine.regionMatches(true, 0, CONTENT_LENGTH, 0,
                        CONTENT_LENGTH.length()))
                .map(sLine -> sLine.substring(CONTENT_LENGTH.length()).trim())
                .toList();
    }
}
