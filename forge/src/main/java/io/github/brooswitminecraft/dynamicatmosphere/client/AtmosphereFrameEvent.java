package io.github.brooswitminecraft.dynamicatmosphere.client;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import jdk.jfr.Category;
import jdk.jfr.DataAmount;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

@Name("dynamicatmosphere.RenderFrame")
@Label("Atmosphere Render Frame")
@Category("Dynamic Atmosphere")
@StackTrace(false)
final class AtmosphereFrameEvent extends Event {
    private static final EventType TYPE = EventType.getEventType(AtmosphereFrameEvent.class);
    private static final ThreadMXBean THREADS = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);

    @Label("Generated slices") int generatedSlices;
    @Label("Zero-alpha slices skipped") int skippedSlices;
    @Label("Vertices submitted") int vertices;
    @Label("Render-thread allocated bytes") @DataAmount long allocatedBytes;
    private transient long startBytes;

    static AtmosphereFrameEvent start() {
        if (!TYPE.isEnabled()) return null;
        var event = new AtmosphereFrameEvent();
        event.startBytes = allocation();
        event.begin();
        return event;
    }

    void finish(int generated, int skipped, int submitted) {
        end();
        generatedSlices = generated;
        skippedSlices = skipped;
        vertices = submitted;
        long endBytes = allocation();
        allocatedBytes = startBytes >= 0 && endBytes >= startBytes ? endBytes - startBytes : -1;
        commit();
    }

    private static long allocation() {
        return THREADS != null && THREADS.isThreadAllocatedMemorySupported() && THREADS.isThreadAllocatedMemoryEnabled()
            ? THREADS.getCurrentThreadAllocatedBytes() : -1;
    }
}
