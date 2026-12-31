package org.xtclang.plugin.runtime;

import java.lang.management.ManagementFactory;

import com.sun.management.HotSpotDiagnosticMXBean;

/**
 * The maximum heap of this JVM, the daemon or a compiler process, as it was configured. {@code Runtime.maxMemory()}
 * reports less than {@code -Xmx} under the serial and parallel collectors, which leave out a survivor space, so a 512 MiB
 * daemon could look smaller than 512 MiB.
 */
public final class DaemonHeap {
    private DaemonHeap() {
    }

    /**
     * @return the configured maximum heap, in bytes; {@code Runtime.maxMemory()} if the JVM does not say
     */
    public static long maximum() {
        try {
            return Long.parseLong(ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class)
                .getVMOption("MaxHeapSize").getValue());
        } catch (final RuntimeException e) {
            return Runtime.getRuntime().maxMemory();
        }
    }
}
