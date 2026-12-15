
package com.theolincke.jlocalstorage.bytesdb;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A central hub for java executors
 */
public class AppExecutors {

    /**
     * Executor for I/O operations Optimized for blocking I/O work. For Java < 21 Creates a thread pool optimized for
     * IO-bound tasks. Uses cached thread pool that creates threads on demand and reuses them. For Java >= 21 - this
     * would be a great place for VirtualThreadExecutor
     */
    public static final ExecutorService IO = Executors.newCachedThreadPool(new ThreadFactory() {
        private final AtomicInteger counter = new AtomicInteger(0);

        @Override
        public Thread newThread(Runnable r) {
            Thread thread = new Thread(r);
            thread.setName("io-worker-" + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        }
    });

    /**
     * Executor for CPU-intensive operations (bounded thread pool). Limited to number of CPU cores.
     */
    public static final ExecutorService CPU =
        Executors.newFixedThreadPool(
            Runtime.getRuntime().availableProcessors(),
            new ThreadFactory() {
                private final AtomicInteger counter = new AtomicInteger(0);

                @Override
                public Thread newThread(Runnable r) {
                    Thread thread = new Thread(r);
                    thread.setName("cpu-worker-" + counter.getAndIncrement());
                    thread.setDaemon(false);
                    return thread;
                }
            }
        );

    private AppExecutors() {
    }

    /**
     * Shutdown all dispatchers
     */
    public static void shutdownAll() {
        IO.shutdown();
        CPU.shutdown();
    }
}