package org.xvm.runtime.template._native.web;

import java.io.IOException;
import java.io.InputStream;

import java.net.InetSocketAddress;
import java.net.Socket;

import java.nio.ByteBuffer;

import java.nio.charset.StandardCharsets;

import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.Principal;
import java.security.PrivateKey;

import java.security.cert.Certificate;
import java.security.cert.X509Certificate;

import java.time.Duration;

import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSession;
import javax.net.ssl.X509ExtendedKeyManager;

import org.eclipse.jetty.http.HostPortHttpField;
import org.eclipse.jetty.http.HttpField;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;

import org.eclipse.jetty.io.Content;

import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.SecureRequestCustomizer;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.SslConnectionFactory;

import org.eclipse.jetty.server.handler.ErrorHandler;

import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.IO;

import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.eclipse.jetty.util.thread.QueuedThreadPool;

import org.eclipse.jetty.websocket.server.ServerWebSocketContainer;

import org.jetbrains.annotations.VisibleForTesting;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Constants;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;
import org.xvm.runtime.ServiceContext;
import org.xvm.runtime.TypeComposition;
import org.xvm.runtime.Utils;

import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xBoolean.BooleanHandle;
import org.xvm.runtime.template.xException;
import org.xvm.runtime.template.xNullable;
import org.xvm.runtime.template.xObject;
import org.xvm.runtime.template.xService;

import org.xvm.runtime.template.collections.xArray.ArrayHandle;
import org.xvm.runtime.template.collections.xArray.Mutability;
import org.xvm.runtime.template.collections.xByteArray;
import org.xvm.runtime.template.collections.xTuple;
import org.xvm.runtime.template.collections.xTuple.TupleHandle;

import org.xvm.runtime.template.numbers.xInt64;
import org.xvm.runtime.template.numbers.xUInt16;

import org.xvm.runtime.template.text.xString;
import org.xvm.runtime.template.text.xString.StringHandle;

import org.xvm.runtime.template._native.collections.arrays.xRTStringDelegate.StringArrayHandle;

import org.xvm.runtime.template._native.crypto.xRTKeyStore.KeyStoreHandle;

import org.xvm.runtime.template._native.reflect.xRTFunction;
import org.xvm.runtime.template._native.reflect.xRTFunction.FunctionHandle;

import org.xvm.runtime.template._native.web.WebSocketConnection.WebSocketHandle;

import org.xvm.util.Handy;

/**
 * Native implementation of the RTServer.x service that uses Jetty Core.
 */
public class xRTServer
        extends xService {
    public static xRTServer INSTANCE;

    public xRTServer(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void initNative() {
        markNativeMethod("bindImpl"        , null, VOID);
        markNativeMethod("addRouteImpl"    , null, VOID);
        markNativeMethod("removeRouteImpl" , null, VOID);
        markNativeMethod("replaceRouteImpl", null, BOOLEAN);
        markNativeMethod("setHeaders"      , null, VOID);
        markNativeMethod("setBodyBytes"    , null, VOID);
        markNativeMethod("closeImpl"       , VOID, VOID);

        markNativeMethod("upgradeWebSocketImpl",    null, null);
        markNativeMethod("connectWebSocket",        null, VOID);
        markNativeMethod("sendWebSocket",           null, VOID);
        markNativeMethod("isWebSocketOpen",         null, BOOLEAN);
        markNativeMethod("closeWebSocket",          null, VOID);
        markNativeMethod("getWebSocketStats",       null, null);

        markNativeMethod("getReceivedAtAddress",   null, null);
        markNativeMethod("getReceivedFromAddress", null, null);
        markNativeMethod("getHostInfo",            null, null);
        markNativeMethod("getProtocolString",      null, null);
        markNativeMethod("getHeaderNames",         null, null);
        markNativeMethod("getHeaderValuesForName", null, null);
        markNativeMethod("readBody",               null, null);
        markNativeMethod("containsNestedBodies",   null, null);

        invalidateTypeInfo();
    }

    @Override
    public TypeConstant getCanonicalType() {
        TypeConstant type = m_typeCanonical;
        if (type == null) {
            m_typeCanonical = type = f_struct.getChild("HttpServer").getIdentityConstant().getType();
        }
        return type;
    }

    /**
     * Injection support method.
     */
    public ObjectHandle ensureServer(Frame frame, ObjectHandle hOpts) {
        TypeComposition clz     = getCanonicalClass();
        MethodStructure ctor    = getStructure().findConstructor();
        ServiceContext  context = f_container.createServiceContext("HttpServer");

        int iResult = context.sendConstructRequest(frame, clz, ctor, null,
                            new ObjectHandle[ctor.getMaxVars()], Op.A_STACK);
        return frame.popResult(iResult);
    }

    @Override
    protected ServiceHandle createStructHandle(TypeComposition clazz, ServiceContext context) {
        return new HttpServerHandle(clazz.ensureAccess(Constants.Access.STRUCT), context);
    }

    @Override
    public int invokeNative1(Frame frame, MethodStructure method,
                             ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        switch (method.getName()) {
        case "isWebSocketOpen":
            return frame.assignValue(iReturn,
                    xBoolean.makeHandle(((WebSocketHandle) hArg).f_connection.isOpen()));

        case "getProtocolString":
            return invokeGetProtocol(frame, (HttpContextHandle) hArg, iReturn);

        case "getHeaderNames":
            return invokeGetHeaderNames(frame, (HttpContextHandle) hArg, iReturn);

        case "containsNestedBodies":
            return invokeContainsBodies(frame, (HttpContextHandle) hArg, iReturn);

        case "removeRouteImpl":
            return invokeRemoveRoute((HttpServerHandle) hTarget, (StringHandle) hArg);
        }

        return super.invokeNative1(frame, method, hTarget, hArg, iReturn);
    }

    @Override
    public int invokeNativeN(Frame frame, MethodStructure method,
                             ObjectHandle hTarget, ObjectHandle[] ahArg, int iReturn) {
        HttpServerHandle hServer = (HttpServerHandle) hTarget;
        switch (method.getName()) {
        case "bindImpl":
            assert frame.f_context == hServer.f_context;
            return invokeBind(frame, hServer, ahArg);

        case "addRouteImpl":
            assert frame.f_context == hServer.f_context;
            return invokeAddRoute(frame, hServer, ahArg);

        case "replaceRouteImpl":
            assert frame.f_context == hServer.f_context;
            return invokeReplaceRoute(frame, hServer, ahArg, iReturn);

        case "setHeaders":
            return frame.f_context == hServer.f_context
                    ? invokeSetHeaders(frame, ahArg)
                    : xRTFunction.makeAsyncNativeHandle(method).
                            call1(frame, hServer, ahArg, iReturn);

        case "setBodyBytes":
            return frame.f_context == hServer.f_context
                    ? invokeSetBodyBytes(frame, ahArg)
                    : xRTFunction.makeAsyncNativeHandle(method).
                            call1(frame, hServer, ahArg, iReturn);

        case "readBody":
            return frame.f_context == hServer.f_context
                    ? invokeReadBody(frame, ahArg, iReturn)
                    : xRTFunction.makeAsyncNativeHandle(method).
                            call1(frame, hServer, ahArg, iReturn);

        case "connectWebSocket":
            return invokeWebSocketConnect(frame, ahArg);

        case "upgradeWebSocketImpl":
            return frame.f_context == hServer.f_context
                    ? invokeUpgradeWebSocket(frame, ahArg, iReturn)
                    : xRTFunction.makeAsyncNativeHandle(method).call1(frame, hServer, ahArg, iReturn);

        case "sendWebSocket":
        case "closeWebSocket":
            return frame.f_context == hServer.f_context
                    ? invokeWebSocketSend(frame, method.getName(), ahArg)
                    : xRTFunction.makeAsyncNativeHandle(method).
                            call1(frame, hServer, ahArg, iReturn);

        case "closeImpl":
            assert frame.f_context == hServer.f_context;
            return invokeClose(frame, hServer);
        }

        return super.invokeNativeN(frame, method, hTarget, ahArg, iReturn);
    }

    @Override
    public int invokeNativeNN(Frame frame, MethodStructure method, ObjectHandle hTarget,
                              ObjectHandle[] ahArg, int[] aiReturn) {
        switch (method.getName()) {
        case "getWebSocketStats":
            WebSocketConnection connection = ((WebSocketHandle) ahArg[0]).f_connection;
            return frame.assignValues(aiReturn,
                    xInt64.makeHandle(connection.getBytesSendPending()),
                    xInt64.makeHandle(connection.getMessagesSendPending()),
                    xInt64.makeHandle(connection.getBytesSent()),
                    xInt64.makeHandle(connection.getMessagesSent()),
                    xInt64.makeHandle(connection.getBytesReceived()),
                    xInt64.makeHandle(connection.getMessagesReceived()));

        case "getReceivedAtAddress":
            return invokeGetReceivedAtAddress(frame, (HttpContextHandle) ahArg[0], aiReturn);

        case "getReceivedFromAddress":
            return invokeGetReceivedFromAddress(frame, (HttpContextHandle) ahArg[0], aiReturn);

        case "getHostInfo":
            return invokeGetHostInfo(frame, (HttpContextHandle) ahArg[0], aiReturn);

        case "getHeaderValuesForName":
            return invokeGetHeaderValues(frame, (HttpContextHandle) ahArg[0],
                    (StringHandle) ahArg[1], aiReturn);
        }

        return super.invokeNativeNN(frame, method, hTarget, ahArg, aiReturn);
    }

    // ----- native implementations ----------------------------------------------------------------

    /**
     * Implementation of "void bindImpl(HostInfo binding, String bindAddr, UInt16 httpPort,
     * UInt16 httpsPort, Int idleMillis, Int requestHeaderSize, ErrorWrapper? onError)" method.
     */
    private int invokeBind(Frame frame, HttpServerHandle hServer, ObjectHandle[] ahArg) {
        if (hServer.getBinding() != null) {
            return frame.raiseException(xException.illegalState(frame, "Server is already configured"));
        }

        ObjectHandle hBinding   =                   ahArg[0];
        String       sBindAddr  = ((StringHandle)   ahArg[1]).getStringValue();
        int          nHttpPort  = (int) ((JavaLong) ahArg[2]).getValue();
        int          nHttpsPort = (int) ((JavaLong) ahArg[3]).getValue();
        long         cIdleMs    = ((JavaLong) ahArg[4]).getValue();
        int          cbHeader   = (int) ((JavaLong) ahArg[5]).getValue(); // at most 1 MiB
        ServerErrors errors     = ahArg[6] instanceof ServiceHandle hWrapper
                ? createServerErrors(frame, hWrapper)
                : null;
        Container    container  = frame.f_context.f_container;

        Router             router   = new Router(hBinding, errors);
        Server             server   = createServer(router);
        Binding            binding  = new Binding(server, router, null);
        ConnectionSettings settings = new ConnectionSettings(cIdleMs, cbHeader);

        hServer.setBinding(binding);

        try {
            configureHttpServer (binding, new InetSocketAddress(sBindAddr, nHttpPort), settings);
            configureHttpsServer(binding, new InetSocketAddress(sBindAddr, nHttpsPort), settings);
        } catch (GeneralSecurityException e) {
            hServer.setBinding(null);
            return frame.raiseException(xException.obscureIoException(frame, e.getMessage()));
        }

        CompletableFuture<Void> cf = container.scheduleIO(() -> {
            try {
                server.start();
            } catch (Exception e) {
                try {
                    server.stop();
                } catch (Exception eStop) {
                    e.addSuppressed(eStop);
                }
                throw e;
            }
            return null;
        });

        return frame.waitForIO(cf, frameCaller -> {
            try {
                cf.get();
                if (hServer.getBinding() != binding || !server.isStarted()) {
                    return frameCaller.raiseException(xException.obscureIoException(frameCaller,
                            "Server closed while binding"));
                }

                // prevent the container from being terminated
                container.registerNativeCallback();
                router.f_fRegistered.set(true);
                return Op.R_NEXT;
            } catch (Exception e) {
                hServer.clear(binding);
                return raiseIOException(frameCaller, e);
            }
        });
    }

    /**
     * Create the Jetty server for a binding: its handler is the router, and if the application
     * gives the answers that the server sends by itself, its error handler asks the router's
     * {@link ServerErrors} for them.
     *
     * @param router  the binding's router
     *
     * @return the server, with no connectors yet
     */
    @VisibleForTesting
    static Server createServer(Router router) {
        QueuedThreadPool pool = new QueuedThreadPool();
        pool.setName("HttpHandler");
        pool.setDaemon(true);

        Server server = new Server(pool);
        server.setStopTimeout(STOP_TIMEOUT_MS);
        server.setStopAtShutdown(true); // send WebSocket close frames when the server or JVM stops
        server.setHandler(router);
        if (router.errors() != null) {
            server.setErrorHandler(new ErrorAnswers(router.errors()));
        }
        ServerWebSocketContainer.ensure(server);
        return server;
    }

    private void configureHttpServer(Binding binding, InetSocketAddress addr,
                                     ConnectionSettings settings) {
        HttpConfiguration config    = new HttpConfiguration();
        Server            server    = binding.server();
        ServerConnector   connector = new ServerConnector(server, new HttpConnectionFactory(config));

        config.setSendServerVersion(false);
        connector.setHost(addr.getHostString());
        connector.setPort(addr.getPort());
        settings.applyTo(connector, config);
        server.addConnector(connector);
    }

    private void configureHttpsServer(Binding binding, InetSocketAddress addr,
                                      ConnectionSettings settings)
            throws GeneralSecurityException {
        SSLContext ctxSSL = SSLContext.getInstance("TLS");
        Server     server = binding.server();

        KeyManager[] aKeyManagers = new KeyManager[] {new SimpleKeyManager(binding.router())};
        ctxSSL.init(aKeyManagers, null, null);

        SslContextFactory.Server ssl = new SslContextFactory.Server();
        ssl.setSslContext(ctxSSL);
        ssl.setNeedClientAuth(false);

        HttpConfiguration       config     = new HttpConfiguration();
        SecureRequestCustomizer customizer = new SecureRequestCustomizer();

        // certificate selection and host routing are handled by our key manager and router
        customizer.setSniHostCheck(false);
        config.addCustomizer(customizer);
        config.setSendServerVersion(false);

        HttpConnectionFactory http11    = new HttpConnectionFactory(config);
        ServerConnector       connector = new ServerConnector(server,
                new SslConnectionFactory(ssl, http11.getProtocol()), http11);
        connector.setHost(addr.getHostString());
        connector.setPort(addr.getPort());
        settings.applyTo(connector, config);
        server.addConnector(connector);
    }

    /**
     * Implementation of "void addRouteImpl(String hostName, UInt16 httpPort, UInt16 httpsPort,
     *                     HandlerWrapper wrapper, KeyStore keystore, String? tlsKey=Null)" method.
     */
    private int invokeAddRoute(Frame frame, HttpServerHandle hServer, ObjectHandle[] ahArg) {
        String         sHostName  = ((StringHandle) ahArg[0]).getStringValue();
        int            nHttpPort  = (int) ((JavaLong) ahArg[1]).getValue();
        int            nHttpsPort = (int) ((JavaLong) ahArg[2]).getValue();
        ServiceHandle  hWrapper   = (ServiceHandle) ahArg[3];
        KeyStoreHandle hKeystore  = ahArg[4] instanceof KeyStoreHandle hK ? hK : null;
        String         sTlsKey    = ahArg[5] instanceof StringHandle hS ? hS.getStringValue() : null;
        Binding        binding    = hServer.getBinding();

        if (binding == null) {
            return frame.raiseException(xException.illegalState(frame, "Server is not bound"));
        }

        Router router = binding.router();

        if (hKeystore != null) {
            KeyStore keystore = hKeystore.f_keyStore;
            if (sTlsKey != null && !isValidPair(hKeystore, sTlsKey)) {
                return frame.raiseException("Invalid or missing entry for Tls key: \"" + sTlsKey + '"');
            }

            if (sTlsKey == null && !router.hasRoutes()) {
                // find a public/private key pair that could be used to encrypt tls communications
                try {
                    for (Enumeration<String> it = keystore.aliases(); it.hasMoreElements();) {
                        String sName = it.nextElement();
                        if (isValidPair(hKeystore, sName)) {
                            sTlsKey = sName;
                            break;
                        }
                    }
                } catch (KeyStoreException ignore) {}

                if (sTlsKey == null) {
                    return frame.raiseException("The Tls key name must be specified");
                }
            }
        }

        RequestHandler handler = createRequestHandler(frame, hWrapper, router.getBinding());
        RouteInfo      route   = new RouteInfo(handler, nHttpPort, nHttpsPort, hKeystore, sTlsKey);

        ServerConnector connector = (ServerConnector) binding.server().getConnectors()[0];
        if (connector.getHost().equals(sHostName)) {
            // the "direct" route is only used by the KeyManager when a host name is missing
            router.setDirectRoute(route);
        }

        router.addRoute(sHostName, route);
        return Op.R_NEXT;
    }

    private boolean isValidPair(KeyStoreHandle hKeystore, String sName) {
        KeyStore keystore = hKeystore.f_keyStore;
        try {
            return keystore.isKeyEntry(sName) &&
                   hKeystore.getKey(sName) instanceof PrivateKey &&
                   keystore.getCertificate(sName) != null;
        } catch (GeneralSecurityException e) {return false;}
    }

    /**
     * Implementation of "Boolean replaceRouteImpl(String hostName, HandlerWrapper wrapper)" method.
     */
    private int invokeReplaceRoute(Frame frame, HttpServerHandle hServer, ObjectHandle[] ahArg, int iResult) {
        String        sHostName = ((StringHandle) ahArg[0]).getStringValue();
        ServiceHandle hWrapper  = (ServiceHandle) ahArg[1];
        Binding       binding   = hServer.getBinding();

        if (binding == null) {
            return frame.assignValue(iResult, xBoolean.FALSE);
        }

        Router    router = binding.router();
        RouteInfo info   = router.getRoute(sHostName);
        if (info == null) {
            return frame.assignValue(iResult, xBoolean.FALSE);
        }

        RequestHandler handler = createRequestHandler(frame, hWrapper, router.getBinding());
        router.addRoute(sHostName,
            new RouteInfo(handler, info.nHttpPort, info.nHttpsPort, info.hKeyStore, info.sTlsKey));
        return frame.assignValue(iResult, xBoolean.TRUE);
    }

    private RequestHandler createRequestHandler(Frame frame, ServiceHandle hWrapper, ObjectHandle hBinding) {
        ClassStructure  clzHandler = hWrapper.getTemplate().getStructure();
        MethodStructure method     = clzHandler.findMethodDeep("handle", m -> m.getParamCount() == 5);
        assert method != null;

        FunctionHandle hFunction =
                xRTFunction.makeInternalHandle(frame, method).bindTarget(frame, hWrapper);
        return new RequestHandler(hWrapper.f_context, hFunction, hBinding);
    }

    private ServerErrors createServerErrors(Frame frame, ServiceHandle hWrapper) {
        ClassStructure  clzWrapper = hWrapper.getTemplate().getStructure();
        MethodStructure method     = clzWrapper.findMethodDeep("answer", m -> m.getParamCount() == 1);
        assert method != null;

        FunctionHandle hFunction =
                xRTFunction.makeInternalHandle(frame, method).bindTarget(frame, hWrapper);
        return new ServerErrors(hWrapper.f_context, hFunction);
    }

    /**
     * Implementation of "void removeRouteImpl(String hostName)" method.
     */
    private int invokeRemoveRoute(HttpServerHandle hServer, StringHandle hHostName) {
        Binding binding = hServer.getBinding();
        if (binding != null) {
            binding.router().removeRoute(hHostName.getStringValue());
        }
        return Op.R_NEXT;
    }

    /**
     * Implementation of "(Byte[], UInt16) getReceivedAtAddress(RequestContext context)" method.
     */
    private int invokeGetReceivedAtAddress(Frame frame, HttpContextHandle hCtx, int[] aiResult) {
        InetSocketAddress addr  = (InetSocketAddress)
                                    hCtx.f_request.getConnectionMetaData().getLocalSocketAddress();
        byte[]            ab    = addr.getAddress().getAddress();
        int               nPort = addr.getPort();

        return frame.assignValues(aiResult,
                xByteArray.makeByteArrayHandle(ab, Mutability.Constant),
                xUInt16.INSTANCE.makeJavaLong(nPort));
    }

    /**
     * Implementation of "(Byte[], UInt16) getReceivedFromAddress(RequestContext context)" method.
     */
    private int invokeGetReceivedFromAddress(Frame frame, HttpContextHandle hCtx, int[] aiResult) {
        InetSocketAddress addr  = (InetSocketAddress)
                                    hCtx.f_request.getConnectionMetaData().getRemoteSocketAddress();
        byte[]            ab    = addr.getAddress().getAddress();
        int               nPort = addr.getPort();

        return frame.assignValues(aiResult,
                xByteArray.makeByteArrayHandle(ab, Mutability.Constant),
                xUInt16.INSTANCE.makeJavaLong(nPort));
    }

    /**
     * Implementation of "conditional (String, Uint16) getHostInfo(RequestContext context)" method.
     */
    private int invokeGetHostInfo(Frame frame, HttpContextHandle hCtx, int[] aiResult) {
        Request           request = hCtx.f_request;
        HostPortHttpField host    = (HostPortHttpField) request.getHeaders().getField(HttpHeader.HOST);
        String            sName   = extractHostName(host);
        int               nPort   = extractHostPort(host, request.isSecure());

        return sName == null
            ? frame.assignValue(aiResult[0], xBoolean.FALSE)
            : frame.assignValues(aiResult, xBoolean.TRUE,
                    xString.makeHandle(sName), xUInt16.INSTANCE.makeJavaLong(nPort));
    }

    /**
     * Implementation of "String getProtocolString(RequestContext context)" method.
     */
    private int invokeGetProtocol(Frame frame, HttpContextHandle hCtx, int iResult) {
        String sProtocol = hCtx.f_request.getConnectionMetaData().getProtocol();

        return frame.assignValue(iResult, xString.makeHandle(sProtocol));
    }

    /**
     * Implementation of "String[] getHeaderNames(RequestContext context)" method.
     */
    private int invokeGetHeaderNames(Frame frame, HttpContextHandle hCtx, int iResult) {
        HttpFields headers = hCtx.f_request.getHeaders();

        return frame.assignValue(iResult,
                xString.makeArrayHandle(headers.getFieldNamesCollection().toArray(Utils.NO_NAMES)));
    }

    /**
     * Implementation of "conditional String[] getHeaderValuesForName(RequestContext context,
     * String name)" method.
     */
    private int invokeGetHeaderValues(Frame frame, HttpContextHandle hCtx,
                                      StringHandle hName, int[] aiResult) {
        HttpFields headers = hCtx.f_request.getHeaders();
        String     sName   = hName.getStringValue();

        List<String> listValues = headers.getValuesList(sName);
        if (listValues.isEmpty()) {
            return frame.assignValue(aiResult[0], xBoolean.FALSE);
        }

        return frame.assignValues(aiResult, xBoolean.TRUE,
                xString.makeArrayHandle(listValues.toArray(Utils.NO_NAMES)));
    }

    /**
     * Implementation of "Byte[] readBody(RequestContext context, Int size)" method.
     */
    private int invokeReadBody(Frame frame, ObjectHandle[] ahArg, int iResult) {
        HttpContextHandle hCtx = (HttpContextHandle) ahArg[0];
        long              cb   = ((JavaLong) ahArg[1]).getValue();

        CompletableFuture<byte[]> cf = frame.f_context.f_container.scheduleIO(
                () -> hCtx.readBody((int) Math.min(cb, Integer.MAX_VALUE)));
        return frame.waitForIO(cf, frameCaller -> {
            try {
                byte[] ab = cf.get();
                return frameCaller.assignValue(iResult, ab.length == 0
                        ? xByteArray.ensureEmptyByteArray()
                        : xByteArray.makeByteArrayHandle(ab, Mutability.Constant));
            } catch (Exception e) {
                return raiseIOException(frameCaller, e);
            }
        });
    }

    /**
     * Implementation of
     *  "Boolean containsNestedBodies(RequestContext context)" method.
     */
    private int invokeContainsBodies(Frame frame, HttpContextHandle hCtx, int iResult) {
        // TODO implement
        return frame.assignValue(iResult, xBoolean.FALSE);
    }

    /**
     * Implementation of "closeImpl()" method.
     */
    private int invokeClose(Frame frame, HttpServerHandle hServer) {
        Binding binding = hServer.getBinding();
        if (binding == null) {
            return Op.R_NEXT;
        }

        if (binding.closing() != null) {
            return frame.waitForExternalCompletion(binding.closing(), Op.A_IGNORE, _ -> Op.R_NEXT);
        }

        CompletableFuture<ObjectHandle> cfClosing = new CompletableFuture<>();
        Binding                         closing   = binding.stopping(cfClosing);
        hServer.setBinding(closing);

        CompletableFuture<Void> cfStop = frame.f_context.f_container.scheduleIO(() -> {
            binding.server().stop();
            return null;
        });

        return frame.waitForIO(cfStop, frameCaller -> {
            try {
                cfStop.get();
                return Op.R_NEXT;
            } catch (Exception e) {
                return raiseIOException(frameCaller, e);
            } finally {
                Router router = closing.router();
                if (router.f_fRegistered.compareAndSet(true, false)) {
                    frameCaller.f_context.f_container.unregisterNativeCallback();
                }
                router.clearRoutes();
                hServer.clear(closing);

                // notify other close callers after cleanup
                if (frameCaller.m_hException == null) {
                    cfClosing.complete(xTuple.H_VOID);
                } else {
                    cfClosing.completeExceptionally(frameCaller.m_hException.getException());
                }
            }
        });
    }

    /**
     * Implementation of "void setHeaders(RequestContext context, Int status, String[] names,
     *                                    String[] values, Int responseLength)" method.
     */
    private int invokeSetHeaders(Frame frame, ObjectHandle[] ahArg) {
        HttpContextHandle hCtx          = (HttpContextHandle) ahArg[0];
        long              nStatus       = ((JavaLong) ahArg[1]).getValue();
        StringArrayHandle hHeaderNames  = (StringArrayHandle) ((ArrayHandle) ahArg[2]).m_hDelegate;
        StringArrayHandle hHeaderValues = (StringArrayHandle) ((ArrayHandle) ahArg[3]).m_hDelegate;
        long              nLength       = ((JavaLong) ahArg[4]).getValue();

        try {
            synchronized (hCtx) {
                if (hCtx.m_stage == Stage.COMPLETED) {
                    throw new IOException("HTTP exchange already completed");
                }
                if (hCtx.m_stage != Stage.OPEN) {
                    throw new IOException("HTTP response already started");
                }

                Response           response = hCtx.f_response;
                HttpFields.Mutable headers  = response.getHeaders();

                response.setStatus((int) nStatus);
                for (long i = 0, c = hHeaderNames.m_cSize; i < c; i++) {
                    headers.add(hHeaderNames.get(i), hHeaderValues.get(i));
                }
                if (nLength > 0) {
                    headers.put(HttpHeader.CONTENT_LENGTH, nLength);
                }
                hCtx.m_stage = Stage.HEADERS_SET;
            }
            return Op.R_NEXT;
        } catch (Exception e) {
            hCtx.complete(e);
            return raiseIOException(frame, e);
        }
    }

    /**
     * Implementation of "void setBodyBytes(RequestContext context, Byte[] bytes, Boolean final)"
     * method.
     */
    private int invokeSetBodyBytes(Frame frame, ObjectHandle[] ahArg) {
        HttpContextHandle hCtx   = (HttpContextHandle) ahArg[0];
        ArrayHandle       hBody  = (ArrayHandle) ahArg[1];
        boolean           fFinal = ((BooleanHandle) ahArg[2]).get();

        byte[]                  abBody = xByteArray.getBytes(hBody);
        CompletableFuture<Void> cf     = hCtx.writeBody(abBody, fFinal);
        return frame.waitForIO(cf, frameCaller -> {
            try {
                cf.get();
                return Op.R_NEXT;
            } catch (Exception e) {
                return raiseIOException(frameCaller, e);
            }
        });
    }

    /**
     * Implementation of "Object? upgradeWebSocketImpl(RequestContext context,
     *      String? protocol, Int maxMessageSize, String[] headerNames, String[] headerValues,
     *      Int idleMillis)"
     * method.
     *
     * <p/>Return a {@code Null} context object on failure.
     */
    private int invokeUpgradeWebSocket(Frame frame, ObjectHandle[] ahArg, int iReturn) {
        HttpContextHandle hCtx      = (HttpContextHandle) ahArg[0];
        String            sProtocol = ahArg[1] instanceof StringHandle hS ? hS.getStringValue() : null;
        long              cbMax     = ((JavaLong) ahArg[2]).getValue();
        String[]          asNames   = getStrings((ArrayHandle) ahArg[3]);
        String[]          asValues  = getStrings((ArrayHandle) ahArg[4]);
        Duration          idleTime  = Duration.ofMillis(((JavaLong) ahArg[5]).getValue());

        CompletableFuture<WebSocketHandle> cf =
                hCtx.upgradeWebSocket(sProtocol, cbMax, asNames, asValues, idleTime);
        return frame.waitForIO(cf, frameCaller -> {
            try {
                WebSocketHandle hSocket = cf.get();
                return frameCaller.assignValue(iReturn, hSocket == null ? xNullable.NULL : hSocket);
            } catch (Exception e) {
                return raiseIOException(frameCaller, e);
            }
        });
    }

    /**
     * Implementation of "void connectWebSocket(Object context, WebSocket implementation)" method.
     * Message delivery starts after the implementation's {@code onConnect()} call completes.
     */
    private int invokeWebSocketConnect(Frame frame, ObjectHandle[] ahArg) {
        WebSocketHandle  hSocket = (WebSocketHandle) ahArg[0];
        ServiceHandle    hImpl   = (ServiceHandle) ahArg[1];
        WebSocketHandler handler = new WebSocketHandler(hSocket.f_connection, hImpl.f_context,
                bindWebSocketCallback(frame, hImpl, "onConnect", 0),
                bindWebSocketCallback(frame, hImpl, "onMessage", 1),
                bindWebSocketCallback(frame, hImpl, "onError", 2),
                bindWebSocketCallback(frame, hImpl, "onDisconnect", 2));
        hSocket.f_connection.connect(handler);
        return Op.R_NEXT;
    }

    /**
     * Implementation of "void sendWebSocket(Object context, String|Byte[] message)" and
     * "void closeWebSocket(Object context, UInt16 code, String reason)" methods.
     * Suspends the calling fiber until the Jetty send or close callback completes.
     */
    private int invokeWebSocketSend(Frame frame, String sMethod, ObjectHandle[] ahArg) {
        WebSocketConnection connection = ((WebSocketHandle) ahArg[0]).f_connection;
        CompletableFuture<Void> cf;
        try {
            if (sMethod.equals("sendWebSocket")) {
                Object message = ahArg[1] instanceof StringHandle hText ? hText.getStringValue()
                        : xByteArray.getBytes((ArrayHandle) ahArg[1]);
                cf = connection.send(message);
            } else {
                int    nCode   = (int) ((JavaLong) ahArg[1]).getValue();
                String sReason = ((StringHandle) ahArg[2]).getStringValue();
                cf = connection.close(nCode, sReason);
            }
        } catch (Exception e) {
            return raiseIOException(frame, e);
        }
        return frame.waitForIO(cf, frameCaller -> {
            try {
                cf.get();
                return Op.R_NEXT;
            } catch (Exception e) {
                return raiseIOException(frameCaller, e);
            }
        });
    }

    // ----- helper methods ------------------------------------------------------------------------

    private static String[] getStrings(ArrayHandle hArray) {
        StringArrayHandle hValues = (StringArrayHandle) hArray.m_hDelegate;
        String[]          asValue = new String[(int) hValues.m_cSize];
        for (int i = 0; i < asValue.length; i++) {
            asValue[i] = hValues.get(i);
        }
        return asValue;
    }

    private static int raiseIOException(Frame frame, Exception e) {
        Throwable cause = e instanceof ExecutionException ? e.getCause() : e;
        return frame.raiseException(xException.obscureIoException(frame, cause.getMessage()));
    }

    private static String extractHostName(HostPortHttpField host) {
        if (host == null) {
            return null;
        }

        // match HostInfo.host.toString(), which omits IPv6 brackets
        String sName = host.getHost();
        return sName != null && sName.startsWith("[")
                ? sName.substring(1, sName.length() - 1)
                : sName;
    }

    private static int extractHostPort(HostPortHttpField host, boolean fTls) {
        int nDefaultPort = fTls ? 443 : 80;
        return host == null ? nDefaultPort : host.getPort(nDefaultPort);
    }

    /**
     * Bind a callback on the native RTWebSocket service.
     */
    private static FunctionHandle bindWebSocketCallback(Frame frame, ServiceHandle hRTSocket,
                                                        String name, int cParams) {
        MethodStructure method = hRTSocket.getTemplate().getStructure().
                findMethodDeep(name, m -> m.getParamCount() == cParams);
        return xRTFunction.makeInternalHandle(frame, method).bindTarget(frame, hRTSocket);
    }

    // ----- helper classes ------------------------------------------------------------------------

    /**
     * The bridge that handles requests from Jetty and calls the natural HttpServer.Handler
     * "handle()" method.
     */
    protected static class RequestHandler {
        public RequestHandler(ServiceContext context, FunctionHandle hFunction, ObjectHandle hBinding) {
            f_context   = context;
            f_hFunction = hFunction;
            f_hBinding  = hBinding;
        }

        public void handle(HttpContextHandle hCtx) {
            try (var _ = ConstantPool.withPool(f_context.f_pool)) {
                // call the Handler handle method
                ObjectHandle[] hArgs = createArguments(hCtx);
                f_context.postRequest(null, f_hFunction, hArgs, 0).handle((response, err) -> {
                    // process the response (or error) from calling the Handler handle method
                    // TODO: this should be sent to the natural "unhandledException" handler
                    if (err != null) {
                        sendError(hCtx, err);
                    }
                    return null;
                });
            } catch (Throwable t) {
                sendError(hCtx, t);
            }
        }

        private ObjectHandle[] createArguments(HttpContextHandle hCtx) {
            Request       request = hCtx.f_request;
            StringHandle  hURI    = xString.makeHandle(request.getHttpURI().getPathQuery());
            StringHandle  hMethod = xString.makeHandle(request.getMethod());
            BooleanHandle hTls    = xBoolean.makeHandle(request.isSecure());
            return new ObjectHandle[]{f_hBinding, hCtx, hURI, hMethod, hTls};
        }

        private void sendError(HttpContextHandle hCtx, Throwable t) {
            t.printStackTrace();
            boolean fStarted;
            synchronized (hCtx) {
                if (hCtx.m_stage == Stage.COMPLETED) {
                    return;
                }
                fStarted = hCtx.f_response.isCommitted() || hCtx.m_stage != Stage.OPEN;
                if (!fStarted) {
                    hCtx.f_response.setStatus(500);
                    hCtx.m_stage = Stage.HEADERS_SET;
                }
            }
            if (fStarted) {
                hCtx.complete(t);
            } else {
                hCtx.writeBody(Handy.EMPTY_BYTE_ARRAY, true);
            }
        }

        private final ServiceContext f_context;
        private final FunctionHandle f_hFunction;
        private final ObjectHandle   f_hBinding;
    }

    /**
     * X509ExtendedKeyManager based on a single key/certificate.
     */
    protected static class SimpleKeyManager
            extends X509ExtendedKeyManager {
        public SimpleKeyManager(Router router) {
            f_router = router;
        }

        @Override
        public String[] getClientAliases(String keyType, Principal[] issuers) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String chooseEngineClientAlias(String[] asKeyType, Principal[] issuers, SSLEngine engine) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String chooseClientAlias(String[] asKeyType, Principal[] issuers, Socket socket) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String[] getServerAliases(String keyType, Principal[] issuers) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String chooseEngineServerAlias(String keyType, Principal[] issuers, SSLEngine engine) {
            SSLSession session = engine.getHandshakeSession();
            if (session instanceof ExtendedSSLSession sessionEx) {
                List<SNIServerName> listNames = sessionEx.getRequestedServerNames();

                String sHost = listNames.isEmpty()
                        ? null
                        : ((SNIHostName) listNames.get(0)).getAsciiName();

                // the main reason the server name may be missing is for an HTTPS request that
                // goes directly against the IP address (e.g. "https://129.168.1.30:8081/nginx")
                RouteInfo route = sHost == null
                        ? f_router.getDirectRoute()
                        : f_router.getRoute(sHost);
                if (route == null) {
                    // TODO: REMOVE
                    System.err.println(Handy.logTime() + " Trace: Handshake with unknown host: " + sHost);
                } else {
                    f_tloKeyStore.set(route.hKeyStore);
                    return route.sTlsKey;
                }
            } else {
                // TODO: REMOVE
                System.err.println(Handy.logTime() + " Trace: Handshake from unknown session " +
                    (session == null ? "" : session.getClass().getName()));
            }
            return null;
        }

        @Override
        public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) {
            throw new UnsupportedOperationException();
        }

        @Override
        public X509Certificate[] getCertificateChain(String sAlias) {
            try {
                Certificate[] aCerts = f_tloKeyStore.get().f_keyStore.getCertificateChain(sAlias);
                if (aCerts instanceof X509Certificate[] aX509Certs) {
                    return aX509Certs;
                }
                int               cCerts     = aCerts.length;
                X509Certificate[] aX509Certs = new X509Certificate[cCerts];

                // this call also asserts that all certificates are X509Certificate instances
                System.arraycopy(aCerts, 0, aX509Certs, 0, cCerts);
                return aX509Certs;
            } catch (KeyStoreException e) {
                return new X509Certificate[0];
            }
        }

        @Override
        public PrivateKey getPrivateKey(String sAlias) {
            try {
                KeyStoreHandle hKeyStore = f_tloKeyStore.get();
                return (PrivateKey) hKeyStore.getKey(sAlias);
            } catch (GeneralSecurityException e) {
                return null;
            }
        }

        // ----- data fields -----------------------------------------------------------------------

        /**
         * The router for this server binding.
         */
        private final Router f_router;

        /**
         * The key store handle used by the current thread.
         */
        private final ThreadLocal<KeyStoreHandle> f_tloKeyStore = new ThreadLocal<>();
    }

    // ---- Router ---------------------------------------------------------------------------------

    protected static class Router
            extends Handler.Abstract.NonBlocking {
        public Router(ObjectHandle hBinding, ServerErrors errors) {
            f_hBinding = hBinding;
            f_errors   = errors;
        }

        private final Map<String, RouteInfo> mapRoutes = new ConcurrentHashMap<>();

        private final AtomicBoolean f_fRegistered = new AtomicBoolean();

        private final ObjectHandle f_hBinding;

        private RouteInfo m_routeDirect;

        /**
         * The name of the attribute that marks a request that a route has taken.
         */
        static final String ROUTED = Router.class.getName() + ".routed";

        /**
         * The application's answers to the requests that the server answers by itself, or null
         * for the server's own.
         */
        private final ServerErrors f_errors;

        @Override
        public boolean handle(Request request, Response response, Callback callback) {
            boolean           fTls  = request.isSecure();
            HostPortHttpField host  = (HostPortHttpField) request.getHeaders().getField(HttpHeader.HOST);
            String            sName = extractHostName(host);
            int               nPort = extractHostPort(host, fTls);
            RouteInfo         route = sName == null ? null : getRoute(sName);

            if (route == null || nPort != (fTls ? route.nHttpsPort : route.nHttpPort)) {
                String sHost = host == null ? null : host.getValue();
                System.err.println(Handy.logTime() + " Trace: Request for unregistered route: "
                    + (fTls ? "https://" : "http://") + sHost + request.getHttpURI().getPathQuery() + " from "
                    + Request.getRemoteAddr(request));
                if (f_errors == null) {
                    misdirected(request, response, callback);
                } else {
                    f_errors.send(request, response, callback, HttpStatus.MISDIRECTED_REQUEST_421,
                            Router::misdirected);
                }
            } else {
                // from here on, the request's errors are the application's, not the server's
                request.setAttribute(ROUTED, Boolean.TRUE);
                route.handler.handle(new HttpContextHandle(request, response, callback));
            }
            return true;
        }

        protected boolean hasRoutes() {
            return !mapRoutes.isEmpty();
        }

        protected RouteInfo getRoute(String sHostName) {
            return mapRoutes.get(sHostName);
        }

        protected void addRoute(String sHostName, RouteInfo route) {
            mapRoutes.put(sHostName, route);
        }

        protected void removeRoute(String sHostName) {
            mapRoutes.remove(sHostName);
        }

        protected void clearRoutes() {
            mapRoutes.clear();
        }

        protected ObjectHandle getBinding() {
            return f_hBinding;
        }

        protected RouteInfo getDirectRoute() {
            return m_routeDirect;
        }

        protected void setDirectRoute(RouteInfo route) {
            m_routeDirect = route;
        }

        protected ServerErrors errors() {
            return f_errors;
        }

        /**
         * The server's own answer to a request that no route takes: a 421 with no body.
         *
         * @return true, as a {@link Request.Handler} does once it has taken the request
         */
        private static boolean misdirected(Request request, Response response, Callback callback) {
            response.setStatus(HttpStatus.MISDIRECTED_REQUEST_421);
            response.write(true, null, callback);
            return true;
        }
    }

    /**
     * The server's error handler when the application gives the answers that the server sends by
     * itself: it sends the error answers that Jetty gives before routing a request, such as the
     * 400 for a request that is not HTTP, as the application's {@link ServerErrors} give them. The
     * error answers of a request that a route has taken, such as the 500 when its handler fails,
     * stay Jetty's.
     *
     * @param errors  the application's answers
     */
    protected record ErrorAnswers(ServerErrors errors)
            implements Request.Handler {
        private static final ErrorHandler JETTY_ANSWERS = new ErrorHandler();

        @Override
        public boolean handle(Request request, Response response, Callback callback)
                throws Exception {
            if (request.getAttribute(Router.ROUTED) != null) {
                return JETTY_ANSWERS.handle(request, response, callback);
            }

            // an unsupported version is answered as any other request that could not be read
            int nStatus = response.getStatus();
            return errors.send(request, response, callback,
                    nStatus == HttpStatus.HTTP_VERSION_NOT_SUPPORTED_505
                            ? HttpStatus.BAD_REQUEST_400
                            : nStatus,
                    JETTY_ANSWERS);
        }
    }

    /**
     * The settings of a binding's connections, as {@code HttpServer.bind} passes them from its
     * {@code ServerSettings}: each is set only if it is positive, so the -1 that a bind without the
     * setting passes keeps Jetty's default, and Jetty never gets the zero that it takes as no
     * limit.
     *
     * @param cIdleMs          how long a connection may stay idle before it is closed, in
     *                         milliseconds
     * @param cbRequestHeader  the most bytes that a request's line and headers may take together
     */
    protected record ConnectionSettings(long cIdleMs, int cbRequestHeader) {
        /**
         * Set the settings on a connector and on the HTTP configuration of its connections.
         *
         * @param connector  the connector
         * @param config     the HTTP configuration of the connector's connections
         */
        @VisibleForTesting
        void applyTo(ServerConnector connector, HttpConfiguration config) {
            if (cIdleMs > 0) {
                connector.setIdleTimeout(cIdleMs);
            }
            if (cbRequestHeader > 0) {
                config.setRequestHeaderSize(cbRequestHeader);
            }
        }
    }

    /**
     * The bridge that asks the natural "ErrorWrapper.answer()" method, which calls the
     * application's {@code ServerErrorHandler}, for the answers that the server sends by itself,
     * before routing a request, which no handler sees.
     */
    protected static class ServerErrors {
        public ServerErrors(ServiceContext context, FunctionHandle hFunction) {
            f_context   = context;
            f_hFunction = hFunction;
        }

        /**
         * Send the application's answer with the specified status, and then close the connection;
         * or, if the application's handler fails or gives an answer that the server cannot send,
         * the server's own.
         *
         * @param nStatus   the answer's status
         * @param fallback  the handler that sends the server's own answer
         *
         * @return true, as a {@link Request.Handler} does once it has taken the request
         */
        boolean send(Request request, Response response, Callback callback, int nStatus,
                     Request.Handler fallback) {
            answer(nStatus).whenComplete((answer, failure) -> {
                if (failure == null) {
                    answer.send(response, callback, nStatus);
                    return;
                }

                // the exception names itself, as its message alone may say nothing
                Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
                System.err.println(Handy.logTime() + " Error: The server's error handler gave no answer"
                    + " with status " + nStatus + ", so the server sends its own: " + cause);
                try {
                    fallback.handle(request, response, callback);
                } catch (Throwable t) {
                    callback.failed(t);
                }
            });
            return true;
        }

        /**
         * Ask the application for its answer with the specified status.
         *
         * @param nStatus  the answer's status
         *
         * @return the application's answer, which fails if its handler fails or gives an answer
         *         that the server cannot send, as the natural code checks it
         */
        @VisibleForTesting
        protected CompletableFuture<ErrorAnswer> answer(int nStatus) {
            try (var _ = ConstantPool.withPool(f_context.f_pool)) {
                CompletableFuture<ObjectHandle> future = f_context.postRequest(null, f_hFunction,
                        new ObjectHandle[]{xInt64.makeHandle(nStatus)}, 1);
                return future == null
                        ? CompletableFuture.failedFuture(
                                new IllegalStateException("The error handler's service has terminated"))
                        : future.thenApply(hAnswer -> ErrorAnswer.of((TupleHandle) hAnswer));
            }
        }

        private final ServiceContext f_context;
        private final FunctionHandle f_hFunction;
    }

    /**
     * An answer that the application gives to a request that the server answers by itself: its
     * headers and its body.
     *
     * @param headers  the answer's headers
     * @param sBody    the answer's body
     */
    protected record ErrorAnswer(HttpFields headers, String sBody) {
        /**
         * @param hAnswer  the result of "Tuple<String[], String[], String> answer(Int status)",
         *                 whose headers the natural code has checked
         *
         * @return the answer that the result describes
         */
        static ErrorAnswer of(TupleHandle hAnswer) {
            ObjectHandle[] ahValue = hAnswer.m_ahValue;
            return of(getStrings((ArrayHandle) ahValue[0]), getStrings((ArrayHandle) ahValue[1]),
                    ((StringHandle) ahValue[2]).getStringValue());
        }

        /**
         * @param asNames   the names of the answer's headers
         * @param asValues  their values
         * @param sBody     the answer's body
         *
         * @return the answer
         */
        @VisibleForTesting
        static ErrorAnswer of(String[] asNames, String[] asValues, String sBody) {
            HttpFields.Mutable headers = HttpFields.build();
            for (int i = 0; i < asNames.length; i++) {
                headers.add(asNames[i], asValues[i]);
            }
            return new ErrorAnswer(headers.asImmutable(), sBody);
        }

        /**
         * Send the answer with the specified status, and then close the connection.
         *
         * @param nStatus  the answer's status
         */
        void send(Response response, Callback callback, int nStatus) {
            byte[]             abBody = sBody.getBytes(StandardCharsets.UTF_8);
            HttpFields.Mutable fields = response.getHeaders();

            response.setStatus(nStatus);
            // an application's first field of a name replaces any that Jetty has set, such as
            // Date, which only a put can replace; its later fields of that name add to it
            Set<String> setNames = new HashSet<>();
            for (HttpField field : headers) {
                if (setNames.add(field.getLowerCaseName())) {
                    fields.put(field);
                } else {
                    fields.add(field);
                }
            }
            if (!headers.contains(HttpHeader.CONTENT_TYPE)) {
                fields.put(HttpHeader.CONTENT_TYPE, "text/plain; charset=utf-8");
            }
            fields.put(HttpFields.CONNECTION_CLOSE);
            fields.put(HttpHeader.CONTENT_LENGTH, abBody.length);
            response.write(true, ByteBuffer.wrap(abBody), callback);
        }
    }

    protected record RouteInfo(RequestHandler handler, int nHttpPort, int nHttpsPort,
                               KeyStoreHandle hKeyStore, String sTlsKey) {}

    /**
     * The native state associated with a server binding. Replaced when shutdown starts and
     * cleared when it completes.
     */
    protected record Binding(Server server, Router router, CompletableFuture<ObjectHandle> closing) {
        Binding stopping(CompletableFuture<ObjectHandle> cf) {
            return new Binding(server, router, cf);
        }
    }

    // ----- ObjectHandles -------------------------------------------------------------------------

    /**
     * A {@link ServiceHandle} for the HttpServer service.
     */
    protected static class HttpServerHandle
            extends ServiceHandle {
        /**
         * The underlying native state is shared, so cloning the handle does not splinter it.
         * Updates are serialized by the server's service context.
         */
        private final AtomicReference<Binding> f_binding = new AtomicReference<>();

        protected HttpServerHandle(TypeComposition clazz, ServiceContext context) {
            super(clazz, context);
        }

        /**
         * @return the current server binding, or null if unbound
         */
        protected Binding getBinding() {
            return f_binding.get();
        }

        /**
         * Replace the current server binding.
         */
        protected void setBinding(Binding binding) {
            f_binding.set(binding);
        }

        /**
         * Clear the binding only if it is still the specified one.
         */
        protected void clear(Binding binding) {
            f_binding.compareAndSet(binding, null);
        }

        @Override
        public String toString() {
            Binding binding = getBinding();
            return "HttpServer" + (binding == null
                    ? ""
                    : "@" + ((ServerConnector) binding.server().getConnectors()[0]).getHost());
        }
    }

    /**
     * Native handle holding the Jetty request and its response completion.
     */
    protected static class HttpContextHandle
                extends ObjectHandle {
        public HttpContextHandle(Request request, Response response, Callback callback) {
            super(xObject.INSTANCE.getCanonicalClass());

            f_request  = request;
            f_response = response;
            f_callback = callback;
            m_fMutable = false;

            // allow slow handlers; pending reads and writes still time out
            request.addIdleTimeoutListener(_ -> false);
            request.addFailureListener(this::complete);
        }

        protected CompletableFuture<WebSocketHandle> upgradeWebSocket(String sProtocol,
                long cbMax, String[] asNames, String[] asValues, Duration idleTime) {
            WebSocketConnection                conn = new WebSocketConnection((int) cbMax, idleTime);
            CompletableFuture<WebSocketHandle> cf   = conn.getOpenedFuture();
            try {
                synchronized (this) {
                    if (m_stage != Stage.OPEN || m_fReading) {
                        throw new IOException("HTTP request already has a response or pending read");
                    }
                    m_fUpgrading = true;
                    m_stage      = Stage.FINAL_WRITE_PENDING;
                }

                Callback callback = Callback.from(() -> complete(null), e -> {
                    cf.completeExceptionally(e);
                    complete(e);
                });

                ServerWebSocketContainer sockets = ServerWebSocketContainer.get(f_request.getContext());
                boolean fAccepted = sockets.upgrade((request, response, cb) -> {
                    for (int i = 0; i < asNames.length; i++) {
                        response.getHeaders().add(asNames[i], asValues[i]);
                    }
                    if (sProtocol != null) {
                        response.setAcceptedSubProtocol(sProtocol);
                    }
                    return conn;
                }, f_request, f_response, callback);

                if (!fAccepted) {
                    synchronized (this) {
                        if (m_stage == Stage.COMPLETED) {
                            throw new IOException("HTTP exchange already completed");
                        }
                        m_stage      = Stage.OPEN;
                        m_fUpgrading = false;
                    }
                    cf.complete(null);
                }
            } catch (Exception e) {
                complete(e);
                cf.completeExceptionally(e);
            }
            return cf;
        }

        /**
         * Read at most the requested number of body bytes using Jetty's blocking input stream.
         * Wait for the requested byte count or the end of the body. A partly consumed chunk is
         * retained for the next read.
         */
        protected byte[] readBody(int cb)
                throws IOException {
            InputStream in;
            synchronized (this) {
                if (cb < 0 || m_fReading || m_stage == Stage.COMPLETED || m_fUpgrading) {
                    throw new IOException("Invalid HTTP body read");
                }
                if (cb == 0) {
                    return Handy.EMPTY_BYTE_ARRAY;
                }
                if (m_in == null) {
                    m_in = Content.Source.asInputStream(f_request);
                }
                in         = m_in;
                m_fReading = true;
            }

            try {
                if (cb == Integer.MAX_VALUE) {
                    return in.readAllBytes();
                }
                // we cannot simply call
                //     return in.readNBytes(cb);
                // due to a bug in Jetty's ContentSourceInputStream that can block on that extra
                // zero-length read issued by readNBytes(int)
                byte[] ab     = new byte[cb];
                int    cbRead = in.readNBytes(ab, 0, cb);
                return cbRead == cb ? ab : Arrays.copyOf(ab, cbRead);
            } catch (Throwable e) {
                complete(e);
                throw e;
            } finally {
                boolean fClose;
                synchronized (this) {
                    m_fReading = false;
                    fClose     = m_stage == Stage.COMPLETED;
                }
                if (fClose) {
                    IO.close(in);
                }
            }
        }

        /**
         * Write response body bytes asynchronously. A final write completes the HTTP exchange.
         *
         * @param ab      the response body bytes
         * @param fFinal  true if this is the last write
         *
         * @return a future completed when the write finishes
         */
        protected CompletableFuture<Void> writeBody(byte[] ab, boolean fFinal) {
            CompletableFuture<Void> cf = new CompletableFuture<>();
            try {
                synchronized (this) {
                    if (m_stage != Stage.HEADERS_SET) {
                        throw new IOException("Invalid HTTP response write");
                    }
                    m_stage = fFinal ? Stage.FINAL_WRITE_PENDING : Stage.HEADERS_SET;
                }

                // fFinal marks Xenia's last write and tells us to complete the handler callback;
                // when the GET length is unknown, we send the HEAD response without the
                // "Content-Length" header by passing last=false to Jetty even when fFinal is true,
                // which prevents Jetty from computing a length of zero from the empty write
                boolean fEmpty        = ab.length == 0;
                boolean fCanMarkFinal = !fEmpty
                        || !HttpMethod.HEAD.is(f_request.getMethod())
                        || f_response.getHeaders().contains(HttpHeader.CONTENT_LENGTH);
                f_response.write(fFinal && fCanMarkFinal,
                        fEmpty ? null : ByteBuffer.wrap(ab),
                        Callback.from(() -> {
                            if (fFinal) {
                                complete(null);
                            }
                            cf.complete(null);
                        }, e -> {
                            complete(e);
                            cf.completeExceptionally(e);
                        }));
            } catch (Throwable e) {
                complete(e);
                cf.completeExceptionally(e);
            }
            return cf;
        }

        /**
         * Complete Jetty's handler only when the response is sent or the exchange fails.
         */
        protected void complete(Throwable e) {
            InputStream in;
            synchronized (this) {
                if (m_stage == Stage.COMPLETED) {
                    return;
                }
                m_stage = Stage.COMPLETED;
                in      = m_fReading ? null : m_in;
                m_in    = null;
            }
            IO.close(in);
            if (e == null) {
                f_callback.succeeded();
            } else {
                f_callback.failed(e);
            }
        }

        /**
         * The wrapped Jetty request, response, and completion callback.
         */
        public final Request  f_request;
        public final Response f_response;
        public final Callback f_callback;

        /**
         * State guarded by this handle's monitor.
         */
        private Stage        m_stage = Stage.OPEN;
        private InputStream  m_in;
        private boolean      m_fReading;
        private boolean      m_fUpgrading;
    }

    private enum Stage {OPEN, HEADERS_SET, FINAL_WRITE_PENDING, COMPLETED}

    // ----- data fields and constants -------------------------------------------------------------

    /**
     * Maximum time, in milliseconds, for Jetty's graceful shutdown phase. Shutdown should finish
     * sooner; stopping the remaining components can take additional time.
     */
    private static final int STOP_TIMEOUT_MS = 5_000;

    /**
     * Cached canonical type.
     */
    private TypeConstant m_typeCanonical;
}
