package org.xvm.runtime;

import java.util.TimerTask;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Runtime#shutdownXVM()} cancels the runtime's timer before it shuts the executors down, so
 * no alarm or wake-up of its services falls due on a shut-down executor, and the timer's thread
 * ends. Each runtime has a timer of its own, so the alarms of another runtime still fall due.
 */
public class RuntimeShutdownTest {
    @Test
    public void shutdownCancelsTheTimerOfItsRuntimeOnly() throws InterruptedException {
        Runtime ended = new Runtime();
        Runtime other = new Runtime();
        try {
            ended.shutdownXVM();
            assertThrows(IllegalStateException.class, () -> ended.getTimer().schedule(task(() -> {}), 1));

            CountDownLatch due = new CountDownLatch(1);
            other.getTimer().schedule(task(due::countDown), 1);
            assertTrue(due.await(30, TimeUnit.SECONDS), "the other runtime's alarm did not fall due");
        } finally {
            other.shutdownXVM();
        }
    }

    private static TimerTask task(Runnable action) {
        return new TimerTask() {
            @Override
            public void run() {
                action.run();
            }
        };
    }
}
