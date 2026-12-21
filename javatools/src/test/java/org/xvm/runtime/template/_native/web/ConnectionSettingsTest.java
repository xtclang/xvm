package org.xvm.runtime.template._native.web;

import java.net.InetSocketAddress;

import java.security.GeneralSecurityException;

import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Server;

import org.junit.jupiter.api.Test;

import org.xvm.runtime.template._native.web.xRTServer.Binding;
import org.xvm.runtime.template._native.web.xRTServer.ConnectionSettings;
import org.xvm.runtime.template._native.web.xRTServer.Router;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The connection settings that {@code HttpServer.bind()} passes to the native server, the idle
 * timeout and the request header size, are set on both of its connectors, HTTP and HTTPS. The
 * negative one that a bind without the setting passes keeps Jetty's default.
 */
class ConnectionSettingsTest {
    @Test
    void theSettingsAreSetOnBothConnectors() throws GeneralSecurityException {
        assertSettings(configure(new ConnectionSettings(1_234, 16_384)), 1_234, 16_384);
        assertSettings(configure(new ConnectionSettings(-1, -1)), 30_000, 8_192); // Jetty's
    }

    private static Server configure(ConnectionSettings settings) throws GeneralSecurityException {
        var server  = new Server();
        var binding = new Binding(server, new Router(null, null), null);
        xRTServer.configureHttpServer (binding, new InetSocketAddress("127.0.0.1", 0), settings);
        xRTServer.configureHttpsServer(binding, new InetSocketAddress("127.0.0.1", 0), settings);
        return server;
    }

    private static void assertSettings(Server server, long cIdleMs, int cbRequestHeader) {
        Connector[] aConnectors = server.getConnectors();
        assertEquals(2, aConnectors.length);
        for (Connector connector : aConnectors) {
            HttpConfiguration config = connector.getConnectionFactory(HttpConnectionFactory.class)
                    .getHttpConfiguration();
            assertEquals(cIdleMs, connector.getIdleTimeout(), connector.toString());
            assertEquals(cbRequestHeader, config.getRequestHeaderSize(), connector.toString());
        }
    }
}
