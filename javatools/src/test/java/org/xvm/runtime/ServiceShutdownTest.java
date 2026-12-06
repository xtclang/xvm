package org.xvm.runtime;

import java.util.List;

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

import org.xvm.runtime.Fiber.FiberStatus;
import org.xvm.runtime.ServiceContext.CallLaterRequest;

import org.xvm.runtime.template.xService;

import org.xvm.testing.Await;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A service's shutdown, which its container's kill waits for, completes when the service's
 * construction ended without a handle and when the service has shut itself down already; a step of
 * it that fails is reported as the runtime's failure; and the trace of a call that it ends reaches
 * the call's caller, even one that waits in its top-level frame. A test holds a service's
 * scheduling lock where a worker would, so the order of the steps is the test's, not the machine's.
 */
public class ServiceShutdownTest {
    private static EmbeddingSupport support;
    private static NativeContainer  container;

    @BeforeAll
    static void startRuntime() throws Exception {
        // a runtime of the test's own, as the API's tests make; it starts it as runs do, through the
        // API package's ensureConnector, and closing the instance shuts it down
        support = new EmbeddingSupport(XdkModules.repository());
        var ensure = EmbeddingSupport.class.getDeclaredMethod("ensureConnector");
        ensure.setAccessible(true);
        var connector = (Connector) ensure.invoke(support);
        var field = connector.getClass().getDeclaredField("f_containerNative");
        field.setAccessible(true);
        container = (NativeContainer) field.get(connector);
    }

    @AfterAll
    static void stopRuntime() {
        support.close();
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
        try (var _ = ConstantPool.withPool(container.getConstantPool())) {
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
    public void theTraceOfACallWhoseCallerWaitsInItsTopLevelFrameEndsWithTheCaller() {
        // a caller's fiber that waits in its top-level frame, which has no frame before it
        ServiceContext caller = container.createServiceContext("Caller");
        Fiber fiberCaller =
                caller.createFiber(new CallLaterRequest(null, null, new ObjectHandle[0], 0));
        Frame frameCaller =
                new Frame(fiberCaller, 0, new Op[0], new ObjectHandle[0], Op.A_IGNORE, null);
        fiberCaller.setStatus(FiberStatus.Paused, 0);
        caller.suspendFiber(frameCaller);
        fiberCaller.setStatus(FiberStatus.Waiting, 0);
        assertSame(frameCaller, fiberCaller.getFrame());

        // the call it waits for, as a shutdown that ends the call traces it
        ServiceContext callee = container.createServiceContext("Callee");
        Fiber fiber =
                callee.createFiber(new CallLaterRequest(frameCaller, null, new ObjectHandle[0], 0));
        Frame frame = new Frame(fiber, 0, new Op[0], new ObjectHandle[0], Op.A_IGNORE, null);

        assertEquals(List.of("at ^Callee", "    =========", "at ^Caller"),
                List.of(frame.getStackTraceArray()));
        Frame.StackFrame[] frames = frame.getStackFrameArray();
        assertEquals(2, frames.length);
        assertNull(frames[1].frame, "the caller's entry, which has no frame to show");
    }

    @Test
    public void aShutdownThatFailsIsReportedAsTheRuntimesFailure() throws Exception {
        assertTrue(ServiceContext.class.desiredAssertionStatus(),
                "the failure here is the shutdown's check that it ended every fiber");
        var reports = new LinkedBlockingQueue<String>();
        Consumer<String> prior = Runtime.setFailureReporter(reports::add);
        try {
            ServiceContext service = container.createServiceContext("Failing");
            // a fiber that no queue of the service holds, so its shutdown cannot end it
            service.createFiber(new CallLaterRequest(null, null, new ObjectHandle[0], 0));

            service.requestShutdown();
            String report = Await.poll(reports, "the report of the failed shutdown");
            assertTrue(report.startsWith("Unexpected service execution failure: Failing"), report);
            assertTrue(report.contains("AssertionError"), report);
        } finally {
            Runtime.setFailureReporter(prior);
        }
    }
}
