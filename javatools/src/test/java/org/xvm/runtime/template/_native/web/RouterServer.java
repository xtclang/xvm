package org.xvm.runtime.template._native.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import java.net.Socket;
import java.net.SocketException;

import java.nio.charset.StandardCharsets;

import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;

import org.xvm.runtime.template._native.web.xRTServer.ConnectionSettings;
import org.xvm.runtime.template._native.web.xRTServer.Router;
import org.xvm.runtime.template._native.web.xRTServer.ServerErrors;

/**
 * A Jetty server made by {@link xRTServer#createServer}, as {@code xRTServer.invokeBind()} makes
 * it, with a {@link Router} that has no routes, on an ephemeral loopback port, for the tests of the
 * native web server. Its connector has no idle timeout unless its settings give one, so only the
 * code under test closes a connection.
 */
final class RouterServer
        implements AutoCloseable {
    /**
     * The loopback address that the server listens on.
     */
    private static final String HOST = "127.0.0.1";

    private final Router router;
    private final Server server;
    private final int    port;

    /**
     * Start a server.
     */
    RouterServer() throws Exception {
        this(null, null);
    }

    /**
     * Start a server with the application's answers to the requests that it answers by itself,
     * whose connections have the specified settings.
     *
     * @param errors    the application's answers, or null for the server's own
     * @param settings  the settings, as {@code HttpServer.bind} passes them, or null for Jetty's
     *                  defaults
     */
    RouterServer(ServerErrors errors, ConnectionSettings settings) throws Exception {
        var router = new Router(null, errors);
        var server = xRTServer.createServer(router);

        var config = new HttpConfiguration();
        config.setSendServerVersion(false);

        var connector = new ServerConnector(server, new HttpConnectionFactory(config));
        connector.setHost(HOST);
        connector.setPort(0);
        connector.setIdleTimeout(0);
        if (settings != null) {
            settings.applyTo(connector, config);
        }
        server.addConnector(connector);
        try {
            server.start();
        } catch (Exception e) {
            server.stop();
            throw e;
        }

        this.router = router;
        this.server = server;
        this.port   = connector.getLocalPort();
    }

    /**
     * @return the server's router
     */
    Router router() {
        return router;
    }

    /**
     * @param nStatus  an HTTP status, as Jetty's {@code HttpStatus} names it
     *
     * @return how an HTTP/1.1 answer with that status starts
     */
    static String statusLine(int nStatus) {
        return "HTTP/1.1 " + nStatus + ' ';
    }

    /**
     * Send the request and read the answer until the server closes the connection. A reset, as
     * when the server closes the connection with part of the request unread, ends the answer
     * too; a refused connection fails the caller, and the socket's timeout only bounds a server
     * that never closes the connection.
     *
     * @param request  the bytes to send, as ISO-8859-1 text
     *
     * @return what the server sent, as ISO-8859-1 text
     */
    String exchange(String request) throws IOException {
        var socket = new Socket(HOST, port);
        try (socket) {
            socket.setSoTimeout(30_000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));

            var received = new ByteArrayOutputStream();
            try {
                socket.getInputStream().transferTo(received);
            } catch (SocketException _) {
                // the server closed the connection with a reset
            }
            return received.toString(StandardCharsets.ISO_8859_1);
        }
    }

    @Override
    public void close() throws Exception {
        server.stop();
    }
}
