import ecstasy.collections.CaseInsensitive;

import ecstasy.io.BinaryInput;

import libcrypto.Algorithm;
import libcrypto.CryptoKey;
import libcrypto.Decryptor;
import libcrypto.KeyStore;

import libnet.IPAddress;
import libnet.Host;
import libnet.SocketAddress;
import libnet.Uri;

import libweb.Header;
import libweb.HttpMethod;
import libweb.HttpStatus;
import libweb.Protocol;
import libweb.Scheme;
import libweb.WebSocket;

import libweb.http.DefaultSettings;
import libweb.http.HostInfo;
import libweb.http.ServerErrorHandler;
import libweb.http.ServerSettings;

/**
 * The native HttpServer service implementation.
 */
@Concurrent
service RTServer
        implements HttpServer {

    typedef immutable Object as RequestContext;

    @Override
    String toString() = "HttpServer";  // purposefully vague; do NOT leak any info!

    // ----- network bindings ----------------------------------------------------------------------

    @Override
    void bind(HostInfo binding, ProxyCheck reverseProxy=NoTrustedProxies,
              ServerSettings settings=DefaultSettings) {
        // at the moment we only support a single mapping
        assert bindings.empty as "Multiple bindings are not supported";

        String|IPAddress bindAddr = binding.host;
        if (!bindAddr.is(String)) {
            bindAddr = bindAddr.toString();
        }

        // a negative value keeps Jetty's default
        Int idleMillis        = settings.idleTimeout?.milliseconds : -1;
        Int requestHeaderSize = settings.requestHeaderSize ?: -1;
        ErrorWrapper? onError = Null;
        if (ServerErrorHandler handler ?= settings.onError) {
            onError = new ErrorWrapper(handler);
        }
        bindImpl(binding, bindAddr, binding.httpPort, binding.httpsPort, idleMillis,
                 requestHeaderSize, onError);
        bindings = bindings.put(binding, reverseProxy);
        assert bindings.is(immutable);
    }

    @Override
    Boolean unbind(HostInfo binding) {
        if (bindings.contains(binding)) {
            bindings = []; // at the moment we only support a single mapping
            close();
            return True;
        }
        return False;
    }

    @Override
    public/private Map<HostInfo, ProxyCheck> bindings = [];

    // ----- host routes ---------------------------------------------------------------------------

    /**
     * HttpRequest handler. This API must be equivalent (duck-type) to [xenia.HttpServer.Handler]
     * service API.
     */
    static interface Handler extends Closeable {
        void handle(RequestInfo request);
    }

    @Override
    void addRoute(HostInfo|String route, Handler handler, KeyStore? keystore = Null,
                  String? tlsKey = Null, String? cookieKey = Null) {

        import crypto.RTAlgorithms;
        import crypto.RTEncryptionAlgorithm;

        String hostName;
        if (route.is(String)) {
            hostName = route;
            route    = new HostInfo(route);
        } else {
            hostName = route.host.toString();
        }

        // we should be able to replace an exiting route, but must not add any ambiguous ones
        UInt16 httpPort  = route.httpPort;
        UInt16 httpsPort = route.httpsPort;
        if (!routes.contains(route)) {
            if (routes.keys.any(info -> info.host.toString() == hostName &&
                                       (info.httpPort == httpPort || info.httpsPort == httpsPort))) {
                throw new IllegalArgument($"Route is not unique: {route}");
            }
        }

        cookieDecryptor:
        if (keystore != Null && handler.is(DecryptorAware)) {
            CryptoKey secretKey;
            findKey:
            if (cookieKey == Null) {
                for (String keyName : keystore.keyNames) {
                    if (CryptoKey key := keystore.getKey(keyName), key.form == Secret) {
                        secretKey = key;
                        break findKey;
                    }
                }
                // no key - no cookie encryption
                break cookieDecryptor;
            } else {
                assert secretKey := keystore.getKey(cookieKey)
                        as $|Key is missing "{cookieKey}"
                           ;
                assert secretKey.form == Secret
                        as $|Key "{cookieKey}" must be a symmetrical secret key
                           ;
            }

            String algName                 = secretKey.algorithm;
            (Int blockSize, Object cipher) = RTAlgorithms.getAlgorithmInfo(algName, SymmetricCipher);

            Algorithm algorithm  = new RTEncryptionAlgorithm(algName, blockSize, secretKey.size, Secret, cipher);
            Decryptor decryptor  = algorithm.allocate(secretKey).as(Decryptor);

            handler.configure(decryptor);
        }

        addRouteImpl(hostName, httpPort, httpsPort, new HandlerWrapper(handler), keystore, tlsKey);

        routes = routes.put(route, handler);
        assert routes.is(immutable);
    }

    @Override
    Boolean replaceRoute(HostInfo|String route, Handler handler) {
        String hostName;
        if (route.is(String)) {
            hostName = route;
            route    = new HostInfo(route);
        } else {
            hostName = route.host.toString();
        }
        if (routes.contains(route)) {
            if (replaceRouteImpl(hostName, new HandlerWrapper(handler))) {
                routes = routes.put(route, handler);
                assert routes.is(immutable);
                return True;
            }
        }
        return False;
    }

    @Override
    Boolean removeRoute(HostInfo|String route) {
        String hostName;
        if (route.is(String)) {
            hostName = route;
            route    = new HostInfo(route);
        } else {
            hostName = route.host.toString();
        }

        if (routes.contains(route)) {
            routes = routes.remove(route);
            removeRouteImpl(hostName);
            return True;
        }
        return False;
    }

    @Override
    public/private Map<HostInfo, Handler> routes = [];

    @Override
    void close(Exception? cause = Null) {
        closeImpl();

        for (Handler handler : routes.values) {
            handler.close(cause);
        }
    }

    // ----- WebSocket support ---------------------------------------------------------------------

    /**
     * Upgrade a request and connect the application socket to its native implementation.
     *
     * @return True if the request was upgraded and the socket was connected
     */
    Boolean upgradeWebSocket(RequestContext context, WebSocket<String|Byte[]> socket,
                             String? protocol, Int maxMessageSize, String[] headerNames,
                             String[] headerValues) {
        Duration? idleTimeout = socket.idleTimeout;
        Int       idleMillis  = idleTimeout?.milliseconds : 0; // zero disables Jetty's idle timer

        if (Object socketContext ?= upgradeWebSocketImpl(
                        context, protocol, maxMessageSize, headerNames, headerValues, idleMillis)) {

            // the caller's WebSocket type may be wider than the endpoint's actual Message type
            Type<String|Byte[]> messageType = socket.Message;
            connectWebSocket(socketContext,
                    new RTWebSocket<messageType.DataType>(this, socketContext, protocol, maxMessageSize,
                            socket.as(WebSocket<messageType.DataType>), idleTimeout));
            return True;
        }
        return False;
    }

    // ----- request handling ----------------------------------------------------------------------

    /**
     * An object that provides access to low-level information about a request.
     * This API must be equivalent (duck-type) to [xenia.HttpServer.RequestInfo] interface.
     */
    static interface RequestInfo {
        @RO String uriString;
        @RO Uri uri;
        @RO HttpMethod method;
        @RO SocketAddress receivedAtAddress;
        @RO SocketAddress receivedFromAddress;
        @RO HostInfo binding;
        @RO HostInfo route;
        @RO Boolean tls;
        @RO IPAddress userAgentAddress;
        @RO IPAddress clientAddress;
        @RO IPAddress[] routeTrace;
        @RO String hostName;
        @RO String protocolString;
        @RO Protocol protocol;
        @RO Uri httpsUrl;
        @RO String? userAgent;
        @RO String[] headerNames;
        @RO BinaryInput bodyReader;
        conditional String[] getHeaderValuesForName(String name);
        conditional Byte[] getBodyBytes();
        Boolean containsNestedBodies();
        void observe(function void(Int) notify);
        void upgradeWebSocket(WebSocket<String|Byte[]> socket, String? protocol, Int maxMessageSize,
                              String[] headerNames, String[] headerValues);
        void respond(HttpStatus|Int status, String[] headerNames, String[] headerValues, Byte[]|String body);
        void setHeaders(Int status, String[] headerNames, String[] headerValues, Int responseLength);
        void setBodyBytes(Byte[] bytes);
        void streamBodyBytes(BinaryInput source);
    }

    // ----- native implementations all run on the service context ---------------------------------

    private void bindImpl(HostInfo binding, String bindAddr, UInt16 httpPort, UInt16 httpsPort,
                          Int idleMillis, Int requestHeaderSize, ErrorWrapper? onError)              = TODO("Native");
    private void addRouteImpl(String hostName, UInt16 httpPort, UInt16 httpsPort,
                              HandlerWrapper wrapper, KeyStore? keystore, String? tlsKey)            = TODO("Native");
    private Boolean replaceRouteImpl(String hostName, HandlerWrapper wrapper)                        = TODO("Native");
    private void removeRouteImpl(String hostName)                                                    = TODO("Native");
    (Byte[], UInt16) getReceivedAtAddress(RequestContext context)                                    = TODO("Native");
    (Byte[], UInt16) getReceivedFromAddress(RequestContext context)                                  = TODO("Native");
    conditional (String, UInt16) getHostInfo(RequestContext context)                                 = TODO("Native");
    String getProtocolString(RequestContext context)                                                 = TODO("Native");
    String[] getHeaderNames(RequestContext context)                                                  = TODO("Native");
    conditional String[] getHeaderValuesForName(RequestContext context, String name)                 = TODO("Native");
    Byte[] readBody(RequestContext context, Int size)                                                = TODO("Native");
    Boolean containsNestedBodies(RequestContext context)                                             = TODO("Native");
    void setHeaders(RequestContext context, Int status, String[] headerNames, String[] headerValues,
                    Int responseLength)                                                              = TODO("Native");
    void setBodyBytes(RequestContext context, Byte[] bytes, Boolean final)                           = TODO("Native");
    Object? upgradeWebSocketImpl(RequestContext context, String? protocol, Int maxMessageSize,
            String[] headerNames, String[] headerValues, Int idleMillis)                             = TODO("Native");
    void connectWebSocket(Object context, WebSocket socket)                                          = TODO("Native");
    void sendWebSocket(Object context, String|Byte[] message)                                        = TODO("Native");
    Boolean isWebSocketOpen(Object context)                                                          = TODO("Native");
    (Int bytesSendPending, Int messagesSendPending, Int bytesSent, Int messagesSent,
     Int bytesReceived, Int messagesReceived) getWebSocketStats(Object context)                      = TODO("Native");
    void closeWebSocket(Object context, UInt16 code, String reason)                                  = TODO("Native");
    private void closeImpl()                                                                         = TODO("Native");

    // ----- internal classes ----------------------------------------------------------------------

    service HandlerWrapper(Handler handler) {

        /**
         * This is the method called by the native request handler. It assumes that the handler
         * never throws -- which is the case in the only implementation today: xenia.HttpHandler.
         *
         * @param binding    the HTTP server binding that received the current request
         * @param context    the opaque RequestContext representing the current request
         * @param uriString  the requested URI
         * @param method     the HTTP method string, e.g. "GET"
         * @param tls        if the message was received (the last hop) over a TLS connection
         */
        void handle(HostInfo binding, RequestContext context, String uriString, String method, Boolean tls) {
            RequestInfo info = new RequestInfoImpl(this.RTServer,
                    binding, bindings.get(binding) ?: HttpServer.NoTrustedProxies,
                    context, uriString, HttpMethod.of(method), tls);
            handler.handle^(&info.maskAs(RequestInfo));
        }
    }

    /**
     * The bridge from the native server to the application's [ServerErrorHandler], which gives the
     * answers to the requests that the server answers by itself, before routing them.
     */
    service ErrorWrapper(ServerErrorHandler onError) {

        /**
         * This is the method called by the native server for a request that it answers by itself.
         * It checks that the server can send the handler's headers as they are: each name a token,
         * no control character in a value but the tab, no character above U+00FF, none of the
         * headers that the server sets itself, and at most 8 KiB together. The native server sends
         * its own answer instead if this method throws.
         *
         * @param status  the code of the answer's status
         *
         * @return the names of the answer's headers, their values, and the answer's body
         *
         * @throws IllegalArgument if the server cannot send the headers
         */
        Tuple<String[], String[], String> answer(Int status) {
            (Header.Entry[] headers, String body) = onError(HttpStatus.of(status));

            // the native code takes reified arrays
            String[] names  = new String[];
            String[] values = new String[];
            Int      size   = 0;
            for (Header.Entry entry : headers) {
                String name  = entry[0];
                String value = entry[1];
                if (String reason := Header.isInvalidHeaderName(name)) {
                    throw new IllegalArgument(reason);
                }
                assert:arg !ServerHeaders.any(own -> CaseInsensitive.areEqual(own, name))
                        as $"Header {name.quoted()} is the server's";
                for (Char char : value) {
                    Int codepoint = char.codepoint;
                    assert:arg codepoint == 0x09 || 0x20 <= codepoint <= 0xFF && codepoint != 0x7F
                            as $|Header {name.quoted()} contains a prohibited character in its\
                                | value: {char.quoted()}
                               ;
                }
                size += name.size + value.size + 4; // ": " and CRLF
                names.add(name);
                values.add(value);
            }
            assert:arg size <= 8Ki as $"The headers take {size} bytes; at most 8 KiB are allowed";
            return (names.freeze(inPlace=True), values.freeze(inPlace=True), body);
        }

        /**
         * The headers that the server sets on each answer itself.
         */
        static String[] ServerHeaders = ["Connection", Header.ContentLength, Header.TransferEncoding];
    }

    // ----- interfaces ----------------------------------------------------------------------------

    /**
     * Injectable server. This API must be equivalent (duck-type) to [xenia.HttpServer] interface.
     */
    static interface HttpServer
            extends Closeable {

        typedef function Boolean(IPAddress) as ProxyCheck;

        static ProxyCheck NoTrustedProxies = _ -> False;

        void bind(HostInfo binding, ProxyCheck reverseProxy=NoTrustedProxies,
                  ServerSettings settings=DefaultSettings);
        Boolean unbind(HostInfo binding);
        @RO Map<HostInfo, ProxyCheck> bindings;

        void addRoute(HostInfo|String route, Handler handler, KeyStore? keystore = Null,
                      String? tlsKey = Null, String? cookieKey = Null);
        Boolean replaceRoute(HostInfo|String route, Handler handler);
        Boolean removeRoute(HostInfo|String route);
        @RO Map<HostInfo, Handler> routes;
    }

    /**
     * This interface is used to duck-type to [xenia.HttpServer.Handler] service.
     */
    static interface DecryptorAware {
        void configure(Decryptor decryptor);
    }
}
