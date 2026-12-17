import ecstasy.io.BinaryInput;

import net.Host;
import net.HostPort;
import net.SocketAddress;

import web.Header;
import web.HttpMethod;
import web.HttpStatus;
import web.Protocol;
import web.Scheme;
import web.WebSocket;

import web.http.ConnectionSettings;
import web.http.HostInfo;
import web.http.ServerAnswers;

/**
 * An injectable HTTP/HTTPS server.
 */
interface HttpServer
        extends Closeable {

    // ----- network bindings ----------------------------------------------------------------------

    /**
     * A `ProxyCheck` is a function that identifies which addresses are trusted reverse proxies. If
     * an HTTP server is only reachable via secure reverse proxies, then each of those proxies is
     * considered to be a "trusted reverse proxy"; if an HTTP server is reachable in any other way,
     * then it is considered to have no "trusted reverse proxies", because the requests transmitted
     * to the HTTP server may have been forged.
     */
    typedef immutable function Boolean(IPAddress) as ProxyCheck;

    /**
     * A simple implementation of a ProxyCheck that does not recognize any trusted proxies.
     */
    static ProxyCheck NoTrustedProxies = _ -> False;

    /**
     * Bind the server to the specified address and ports to listen for HTTP requests on. When a
     * request arrives via a binding, an attempt will be made to route that request to a specific
     * handler using the "host route" information.
     *
     * @param binding       the HostInfo for server binding
     * @param reverseProxy  (optional) a function that identifies which addresses are trusted
     *                      proxies, but only if the server cannot be reached by a client without
     *                      going through these reverse proxies; the default is that there are no
     *                      trusted reverse proxies (or that a client can reach the server directly)
     * @param settings      (optional) the settings of the connections that the server accepts on
     *                      the binding, such as how long one may stay silent before the server
     *                      closes it; `Null` keeps the defaults (see [ConnectionSettings])
     */
    void bind(HostInfo binding, ProxyCheck reverseProxy = NoTrustedProxies,
              ConnectionSettings? settings = Null);

    /**
     * Unbind the server from the specified address and ports.
     *
     * @return `True` iff the server successfully unbound the specified address and ports (or if it
     *         was not bound); details of any failure would likely be located in a server log
     */
    Boolean unbind(HostInfo binding);

    /**
     * The information about the server's address/port bindings and the related reverse proxy
     * server validators.
     */
    @RO Map<HostInfo, ProxyCheck> bindings;

    // ----- host routes ---------------------------------------------------------------------------

    /**
     * An HTTP request handler that the HttpServer can deliver requests to.
     */
    static interface Handler extends Closeable {
        /**
         * Handle a received HTTP request.
         *
         * @param request  the [RequestInfo] that exposes all available HTTP request information
         */
        void handle(RequestInfo request);
    }

    /**
     * Add a host route for this server. Each incoming request that has a "Host" header value equal
     * to the specified 'hostName' and a matching port number will be passed to the specified
     * handler.
     *
     * @param route      the HostInfo for request routing that indicates which requests should be
     *                   delivered to the specified handler
     * @param handler    the request handler to route to
     * @param keystore   (optional) the KeyStore to use for https certificates and encryption;
     *                   if not specified, this route will not accept any https requests
     * @param tlsKey     (optional) the name of the key pair in the keystore to use for https;
     *                   if not specified, the keystore must have one and only one
     *                   [key-pair](crypto.KeyForm.Pair) entry, which will be used for https
     * @param cookieKey  (optional) the name of the secret key in the keystore to use for session
     *                   cookie encryption; if not specified, and the keystore contains one and only
     *                   one [secret](crypto.KeyForm.Secret) key, then that key will be used to
     *                   encrypt session cookies
     *
     * @return the `HostInfo` object created to represent the new route
     */
     void addRoute(HostInfo|String route, Handler handler, KeyStore? keystore = Null,
                   String? tlsKey = Null, String? cookieKey = Null);

    /**
     * Update an existing route such that it will now route to the specified `Handler`. The purpose
     * of this method is to (as much as possible) atomically update a route, instead of removing and
     * adding it, such that minimal interruption (if any) to service will occur.
     *
     * @param handler  the mew request `Handler` to associate with the existing host information
     *
     * @return `True` iff the server had an existing route for the host and successfully updated the
     *         route to use the specified `Handler`; details of any failures would likely be located
     *         in a server log
     */
    Boolean replaceRoute(HostInfo|String route, Handler handler);

    /**
     * Remove the specified route. After this method returns, no more requests are going to be
     * passed to this route's handler. However, it's a responsibility of the caller to shutdown
     * (deal with all in-flight requests for) the corresponding handler.
     *
     * @param route  the route information that was returned from the previous call to [addRoute]
     *
     * @return `True` iff the server successfully unregistered the route for the specified host (or
     *         if that host was not registered); details of any failures would likely be located in
     *         a server log
     */
    Boolean removeRoute(HostInfo|String route);

    /**
     * The information about the hosts that the server is currently routing for, and the `Handler`
     * for each host that requests will be routed to. A host is typically a domain name, like
     * `example.com`, or `api.example.com`.
     *
     * This design allows an `HttpServer` to handle HTTP requests for several different sub-domains,
     * or even different domains.
     *
     * As a precaution, the keystore information that was provided to the [addRoute] method is not
     * surfaced here.
     */
    @RO Map<HostInfo, Handler> routes;

    /**
     * Choose how the server sends the answers that it gives by itself, before routing a request,
     * which no [Handler] sees (see [ServerAnswers]). By default, they are the server's own: they
     * carry none of the application's headers, and an error answer has an HTML body.
     *
     * The answers of a request that a route has taken stay as they are, whether the server or the
     * application sends them: the server's error answers, such as the 500 when the handler fails
     * before it answers, and xenia's own, such as the 400 for a URI that xenia cannot parse, the
     * 500 for an unhandled exception and the 410 (Gone) while the handler closes.
     *
     * The server must be bound.
     *
     * @param answers  how the server sends those answers, or `Null` for its own
     */
    void configureServerAnswers(ServerAnswers? answers);

    // ----- request handling ----------------------------------------------------------------------

    /**
     * An object that provides access to low-level information about a request.
     */
    static interface RequestInfo {
        /**
         * The request's original URI string, before it was converted to a URI.
         */
        @RO String uriString;

        /**
         * The request's URI.
         */
        @RO Uri uri;

        /**
         * The request's HTTP method name.
         */
        @RO HttpMethod method;

        /**
         * Obtain the server IP address and port that the request was received on.
         *
         * @return this server IP address and port
         */
        @RO SocketAddress receivedAtAddress;

        /**
         * Obtain the IP address and port that the request was received from, which _may_ be the
         * user agent, a client proxy, a reverse proxy, or a load balancer.
         *
         * @return the immediately preceding sender's IP address and port
         */
        @RO SocketAddress receivedFromAddress;

        /**
         * The [HostInfo] that represents the network binding on which the request was received.
         */
        @RO HostInfo binding;

        /**
         * The [HostInfo] that represents the host information used to select the request [Handler].
         */
        @RO HostInfo route;

        /**
         * True indicates that the communication from the claimed client to either a trusted proxy
         * or this HTTP server was conducted using Transport Layer Security (TLS). Note that there
         * is no way to verify that the network hops that occurred before reaching the trusted proxy
         * or this HTTP server were TLS hops, because that information can itself be forged; in
         * other words, the only trustworthy information is that the communication from the
         * [clientAddress] machine to the trusted proxy or this HTTP server was TLS, and that there
         * was no record (in the request header) of hops preceding that using a non-TLS protocol.
         */
        @RO Boolean tls;

        /**
         * Obtain the IP address that the request claims that it was sent from. This address must
         * not be trusted, because it may use headers from the request itself, and any such headers
         * can be forged by the request originator or any untrusted proxy that the request is routed
         * through. This information is useful, though, to differentiate among multiple clients
         * behind a shared client proxy, even though that differentiation must not be considered to
         * be trustworthy information.
         *
         * @return the IP address that the request claims that the user agent resides at
         */
        @RO IPAddress userAgentAddress;

        /**
         * Obtain the IP address that the request was received from. The term "received" refers to
         * to the first _trusted proxy_ that the request was received on, or on this server (if the
         * message did not come through any trusted proxies). At the point that the request was
         * received, the address of the sender is recorded, and that address is the _client_.
         *
         * This address can be trusted, because it uses information from the HTTP server, or from
         * trusted proxy servers that route to the HTTP server. To obtain the _untrusted_ client
         * address information, use the [userAgentAddress] property, which may differ from this
         * `clientAddress` value if the request was transmitted through any untrusted proxies, if
         * those proxies included proxying information in the request's headers.
         *
         * @return the "trusted" client IP address
         */
        @RO IPAddress clientAddress;

        /**
         * The list of [IPAddress] objects representing the "hops" that the request took to arrive
         * at this server. This is a sequence of `IPAddress` objects representing each HTTP/HTTPS
         * hop, starting at the client end (which may include a user agent itself, then any number
         * of proxies), followed by any trusted reverse proxy servers. The array does not include
         * this server; that information is represented by the [receivedAtAddress] property.
         */
        @RO IPAddress[] routeTrace;

        /**
         * The host name. This is the name (or address) that the user agent used to submit the
         * original request to.
         */
        @RO String hostName;

        /**
         * The HTTP protocol name (such as "HTTP/1.1") that is indicated by the request. In HTTP
         * 1.1, this is part of the "request line", which is the first line of text in the request.
         */
        @RO String protocolString;

        /**
         * The HTTP protocol that is indicated by the request.
         */
        @RO Protocol protocol;

        /**
         * Build a URL that converts this request to a corresponding https request.
         *
         * @return a string holding an https request URL equivalent of this http request
         */
        @RO Uri httpsUrl.get() {
            Uri     uri      = this.uri;
            Scheme  scheme   = HTTPS;
            Host    host     = route.host;
            UInt16  tlsPort  = route.httpsPort;
            Boolean noPort   = tlsPort == 443;

            return uri.withoutPort().with(
                scheme = scheme.name,
                host   = host.toString(),
                port   = noPort ? Null : tlsPort,
            );
        }

        /**
         * The user agent string, if any.
         */
        @RO String? userAgent;

        /**
         * The message header names, as an array of String. The names in the array occur in the
         * order that they first occur in the received message; if the same name occurs multiple
         * times in the received message, then it will only occur once in the array. Names are
         * normalized, and treated case insensitively.
         */
        @RO String[] headerNames;

        /**
         * Obtain all of the values for the specified header name.
         *
         * @param name  the case-insensitive header name
         *
         * @return True if there is at least one header for the specified name
         * @return (conditional) an array of one or more values associated with the specified name
         */
        conditional String[] getHeaderValuesForName(String name);

        /**
         * Obtain all of the bytes in the request body.
         *
         * @return True iff there is a body
         * @return (conditional) an array of `Byte` representing the body content
         */
        conditional Byte[] getBodyBytes();

        /**
         * Obtain the [BinaryInput] from which the body content can be read (streamed).
         *
         * @return a `BinaryInput` object
         */
        @RO BinaryInput bodyReader;

        /**
         * Determine if the body contains nested information (e.g. multi-part) with its own headers,
         * etc.
         *
         * @return True if there is one or more nested bodies
         * @return (conditional) an array of `context` objects, each representing the one nested
         *         body
         */
        // conditional RequestInfo[] TODO GG recursive duck type
        Boolean containsNestedBodies();

        /**
         * Register an observer that will be notified when the request is [responded to](respond).
         *
         * @param notify  a function that will be passed the `Status-Code` of the response
         */
        void observe(function void(Int) notify);

        /**
         * Upgrade this HTTP connection to [WebSocket] and attach it to the application socket. If
         * the transport rejects the handshake, it sends an HTTP error response and leaves the
         * application socket unconnected.
         *
         * @param socket          the application service whose callbacks receive connection events
         * @param protocol        the subprotocol to negotiate, which the client must have offered;
         *                        Null selects no subprotocol
         * @param maxMessageSize  the maximum size of a complete incoming text or binary message, in
         *                        bytes; must be positive and at most 16 MiB (16*1024*1024 bytes)
         * @param headerNames     additional HTTP handshake response header names; Connection,
         *                        Upgrade, Content-Length, and Sec-WebSocket-* headers are managed
         *                        by the transport and ignored in this array
         * @param headerValues    the corresponding header values, in the same order and with the
         *                        same number of entries as headerNames
         */
        void upgradeWebSocket(WebSocket<String|Byte[]> socket, String? protocol, Int maxMessageSize,
                              String[] headerNames, String[] headerValues);

        /**
         * Instruct the server to send a response to a previously received request.
         *
         * @param status        the response `Status-Code`, as defined by rfc2616
         * @param headerNames   an array of `field-name` strings, each as defined by rfc2616
         * @param headerValues  an array of `field-value` corresponding to `headerNames`
         * @param body          the `message-body` (if any), as defined by rfc2616
         *
         * @throws Exception  if a response cannot be sent for any reason, this call _may_ raise an
         *                    exception; it is important to understand that the lack of an exception
         *                    does **not** indicate a successful response to a client
         */
        void respond(HttpStatus|Int status, String[] headerNames, String[] headerValues, Byte[]|String body) {
            Int    code  = status.is(HttpStatus) ? status.code : status;
            Byte[] bytes = body.is(String) ? body.utf8() : body;
            setHeaders(code, headerNames, headerValues, bytes.empty ? -1 : bytes.size);
            setBodyBytes(bytes);
        }

        /**
         * Instruct the server to add the specified headers to a response to a previously received
         * request.
         *
         * @param status          the response `Status-Code`, as defined by rfc2616
         * @param headerNames     an array of `field-name` strings, each as defined by rfc2616
         * @param headerValues    an array of `field-value` corresponding to `headerNames`
         * @param responseLength  if positive, specifies a fixed response body length;
         *                        if negative, then there is no response body;
         *                        if zero, then chunked encoding is used, and any number of bytes
         *                        may be written using [setBodyBytes] method
         */
        void setHeaders(Int status, String[] headerNames, String[] headerValues,
                        Int responseLength);

        /**
         * Instruct the server to add the specified body to a response to a previously received
         * request.
         *
         * @param bytes  the content of the body
         *
         * @throws Exception  if a response cannot be sent for any reason, this call _may_ raise an
         *                    exception; it is important to understand that the lack of an exception
         *                    does **not** indicate a successful response to a client
         */
        void setBodyBytes(Byte[] bytes);

        /**
         * Instruct the server to add the specified body to a response to a previously received
         * request.
         *
         * @param @param source  the `BinaryInput` that provides the bytes of the body
         *
         * @throws Exception  if a response cannot be sent for any reason, this call _may_ raise an
         *                    exception; it is important to understand that the lack of an exception
         *                    does **not** indicate a successful response to a client
         */
        void streamBodyBytes(BinaryInput source);
    }
}
