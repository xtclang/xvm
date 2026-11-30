package org.xvm.runtime;

import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Work that reaches a runtime after {@link Runtime#shutdownXVM()} is dropped. A service's wake-up
 * or alarm falls due on the timer that every runtime of a class loader shares ({@code
 * xLocalClock.TIMER}), and submits the service's work from the timer's thread; if the submission
 * threw, the exception would end that thread, and the timers of every later runtime with it.
 */
public class RuntimeShutdownTest {
    @Test
    public void workSubmittedAfterShutdownIsDropped() {
        Runtime       runtime = new Runtime();
        AtomicBoolean ran     = new AtomicBoolean();
        runtime.shutdownXVM();

        assertDoesNotThrow(() -> runtime.submitService(() -> ran.set(true)));
        assertFalse(ran.get());
    }
}
