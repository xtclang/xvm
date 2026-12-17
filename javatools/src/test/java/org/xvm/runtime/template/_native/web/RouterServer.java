package org.xvm.runtime.template._native.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import java.net.Socket;
import java.net.SocketException;

import java.nio.charset.StandardCharsets;

import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;

import org.eclipse.jetty.util.thread.QueuedThreadPool;

import org.eclipse.jetty.websocket.server.ServerWebSocketContainer;

import org.xvm.runtime.template._native.web.xRTServer.Router;

/**
 * A Jetty server set up as {@code xRTServer.invokeBind()} sets it up, with a {@link Router} that
 * has no routes, or another handler in its place, on an ephemeral loopback port, for the tests of
 * the native web server. Its connector has no idle timeout, so only the code under test closes a
 * connection.
 */
final class RouterServer
        implements AutoCloseable {
    /**
     * The loopback address that the server listens on.
     */
    static final String HOST = "127.0.0.1";

    private final Router router = new Router(null);
    private final Server server;
    private final int    port;

    /**
     * Start a server whose requests report the scheme they arrived with.
     */
    RouterServer() throws Exception {
        this(false);
    }

    /**
     * Start a server.
     *
     * @param fSecure  true to have every request report itself as secure, as one received over
     *                 TLS does, without a certificate
     */
    RouterServer(boolean fSecure) throws Exception {
        this(null, fSecure);
    }

    /**
     * Start a server whose requests go to the specified handler instead of its router.
     *
     * @param handler  the handler for every request
     */
    RouterServer(Handler handler) throws Exception {
        this(handler, false);
    }

    /**
     * Start a server.
     *
     * @param handler  the handler for every request, or null for the router
     * @param fSecure  true to have every request report itself as secure
     */
    private RouterServer(Handler handler, boolean fSecure) throws Exception {
        var pool = new QueuedThreadPool();
        pool.setName("HttpHandler");
        pool.setDaemon(true);

        var server = new Server(pool);
        server.setHandler(handler == null ? router : handler);
        ServerWebSocketContainer.ensure(server);

        var config = new HttpConfiguration();
        config.setSendServerVersion(false);
        if (fSecure) {
            config.addCustomizer((request, _) -> new Request.Wrapper(request) {
                @Override
                public boolean isSecure() {
                    return true;
                }
            });
        }

        var connector = new ServerConnector(server, new HttpConnectionFactory(config));
        connector.setHost(HOST);
        connector.setPort(0);
        connector.setIdleTimeout(0);
        server.addConnector(connector);
        try {
            server.start();
        } catch (Exception e) {
            server.stop();
            throw e;
        }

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
     * @return the port that the server listens on
     */
    int port() {
        return port;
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
