package org.xvm.runtime;

import java.util.concurrent.LinkedBlockingQueue;

import java.util.function.Consumer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.xvm.api.Connector;
import org.xvm.api.EmbeddingSupport;
import org.xvm.api.XdkModules;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.Op;

import org.xvm.runtime.ServiceContext.CallLaterRequest;

import org.xvm.runtime.template.xService;

import org.xvm.testing.Await;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A service's shutdown, which its container's kill waits for, completes however it goes: when the
 * service's construction ended without a handle, when the service has shut itself down already,
 * and when a step of it fails, which the runtime then reports as its own failure. The
 * test holds a service's scheduling lock where a worker would, so the order of the steps is the
 * test's, not the machine's.
 */
public class ServiceShutdownTest {
    private static Connector       connector;
    private static NativeContainer container;

    @BeforeAll
    static void startRuntime() throws Exception {
        // an interpreter of the test's own, as the API's tests make: its constructor is the API package's
        var make = EmbeddingSupport.class.getDeclaredConstructor();
        make.setAccessible(true);
        connector = make.newInstance()
                .configure(XdkModules.repository(), null)
                .ensureConnector();
        var field = connector.getClass().getDeclaredField("f_containerNative");
        field.setAccessible(true);
        container = (NativeContainer) field.get(connector);
    }

    @AfterAll
    static void stopRuntime() {
        container.f_runtime.shutdownXVM();
    }

    @Test
    public void aShutdownRequestedOfAServiceWhoseConstructionEndedWithoutAHandleIsPerformed()
            throws Exception {
        ServiceContext service = container.createServiceContext("Unconstructed");
        // its worker runs the constructor's frame, whose fiber ends before the service has a
        // handle, as when the construction times out; then the worker finds nothing more to do
        assertTrue(service.tryAcquireSchedulingLock());
        Fiber fiber = service.createFiber(new CallLaterRequest(null, null, new ObjectHandle[0], 0));
        Frame frame = new Frame(fiber, 0, new Op[0], new ObjectHandle[0], Op.A_IGNORE, null);
        service.terminateFiber(frame.f_fiber, 0);
        service.execute(true);
        assertFalse(container.getServices().contains(service));

        // a request from a container's kill that listed the service before its worker removed it
        Await.get(service.requestShutdown(), "the shutdown of a service never constructed");
    }

    @Test
    public void aShutdownRequestedOfAServiceThatShutItselfDownIsThatShutdown() throws Exception {
        ServiceContext service = container.createServiceContext("ShutItself");
        try (var ignored = ConstantPool.withPool(container.getConstantPool())) {
            xService.INSTANCE.createServiceHandle(service, xService.INSTANCE.getCanonicalClass(),
                    xService.INSTANCE.getCanonicalType());
        }
        // its worker runs a fiber that shuts the service down, as ServiceControl's shutdown() does;
        // then the fiber ends, and the worker finds nothing more to do
        assertTrue(service.tryAcquireSchedulingLock());
        Fiber fiber = service.createFiber(new CallLaterRequest(null, null, new ObjectHandle[0], 0));
        service.shutdown(new Frame(fiber, 0, new Op[0], new ObjectHandle[0], Op.A_IGNORE, null));
        service.terminateFiber(fiber, 0);
        service.execute(true);
        assertFalse(container.getServices().contains(service));

        // a request from a container's kill that listed the service before it shut itself down
        Await.get(service.requestShutdown(), "the shutdown of a service that shut itself down");
    }

    @Test
    public void aShutdownThatFailsCompletesAndIsReportedAsTheRuntimesFailure() throws Exception {
        assertTrue(ServiceContext.class.desiredAssertionStatus(),
                "the failure here is the shutdown's check that it ended every fiber");
        var reports = new LinkedBlockingQueue<String>();
        Consumer<String> prior = Runtime.setFailureReporter(reports::add);
        try {
            ServiceContext service = container.createServiceContext("Failing");
            // a fiber that no queue of the service holds, so its shutdown cannot end it
            service.createFiber(new CallLaterRequest(null, null, new ObjectHandle[0], 0));

            Await.get(service.requestShutdown(), "the shutdown of a service whose shutdown fails");
            String report = Await.poll(reports, "the report of the failed shutdown");
            assertTrue(report.startsWith("Unexpected service execution failure: Failing"), report);
            assertTrue(report.contains("AssertionError"), report);
        } finally {
            Runtime.setFailureReporter(prior);
        }
    }
}
