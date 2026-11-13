package tools;

/**
 * Samples the used Java heap on a background thread and keeps the maximum seen.
 *
 * <p>The same sampler is applied to every algorithm, so memory figures are measured
 * by one protocol instead of each SPMF class's own MemoryLogger calls (which are
 * placed at different points in different algorithms). The value is a sampled peak:
 * a short allocation spike between two samples can be missed, and the figure
 * includes garbage not yet collected. It is therefore an approximation reported
 * as "peak used heap (sampled)", not an exact live-set size.</p>
 */
public final class PeakHeapSampler implements AutoCloseable {
    /** Number of bytes in one mebibyte, used to convert samples to MB. */
    private static final double MB = 1024d * 1024d;

    /** Delay between two samples, in milliseconds. */
    private final long intervalMillis;

    /** Background thread that repeatedly reads the used heap. */
    private final Thread worker;

    /** Largest used-heap value observed so far, in bytes; written by both threads. */
    private volatile long peakBytes;

    /** Set to false to ask the background thread to stop. */
    private volatile boolean running = true;

    /**
     * Create and immediately start a sampler.
     *
     * @param intervalMillis delay between samples in milliseconds; must be positive
     * @throws IllegalArgumentException if the interval is not positive
     */
    public PeakHeapSampler(long intervalMillis) {
        // Step 1: validate the sampling period.
        if (intervalMillis <= 0) throw new IllegalArgumentException("Sampling interval must be positive");
        this.intervalMillis = intervalMillis;
        // Step 2: take a first sample so that the peak is never below the starting heap.
        peakBytes = usedBytes();
        // Step 3: start a daemon thread so that it can never keep the JVM alive.
        worker = new Thread(this::loop, "peak-heap-sampler");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Read the heap currently in use (allocated minus free) in bytes.
     *
     * @return used heap in bytes at the moment of the call
     */
    public static long usedBytes() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    /** Body of the background thread: sample until {@link #close()} is called. */
    private void loop() {
        while (running) {
            // Record the current value if it is a new maximum.
            sample();
            try {
                Thread.sleep(intervalMillis);
            } catch (InterruptedException interrupted) {
                // Interruption means the owner is closing the sampler.
                return;
            }
        }
    }

    /** Take one sample now and update the peak if the current value is larger. */
    public void sample() {
        long used = usedBytes();
        // Synchronize so that the calling thread and the worker cannot lose an update.
        synchronized (this) {
            if (used > peakBytes) peakBytes = used;
        }
    }

    /**
     * Restart the peak from the heap in use now, so that a new phase (for example the next
     * incremental update) gets its own peak.
     */
    public synchronized void reset() {
        peakBytes = usedBytes();
    }

    /**
     * Return the largest used heap observed so far.
     *
     * @return sampled peak used heap in MB
     */
    public double peakMegabytes() {
        return peakBytes / MB;
    }

    /**
     * Stop the background thread after one last sample.
     */
    @Override
    public void close() {
        // Step 1: final sample so that the end state of the run is included.
        sample();
        // Step 2: stop the worker and wait briefly for it to exit.
        running = false;
        worker.interrupt();
        try {
            worker.join(1000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
