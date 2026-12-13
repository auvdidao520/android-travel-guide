package com.example.travelguide.places;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Background queues for {@link PlacesActivity}. Detail photos keep
 * their own queue, separate from search: a slow photo download
 * (including one whose detail was already closed) must never hold up
 * a new search, and photos stay cancellable (issue #170).
 *
 * <p>Both queues are cached pools instead of one thread. The SDK
 * search is a synchronous call that may not respond to interruption,
 * so on a single thread a superseded search that is stuck waiting for
 * its response left the new keyword queued behind it — the page
 * showed searching while the new query had not even started (issue
 * #247). The same held between two details' photos: closing a detail
 * only cancels its Future, and a download that has not yet responded
 * to interruption kept the single photo thread, so the next detail
 * showed loading while its own download had not started (issue
 * #468). On the pools the superseding search / next detail's photo
 * starts at once; the stuck call may finish in the background (its
 * connect/read timeouts still bound it), and the generation gate in
 * {@code PlacesSearchState} rejects a stale search result. Threads
 * are daemon and idle ones are reaped by the pool, so a stuck call
 * cannot keep the process alive. Pure Java so the separation can be
 * host-tested without Android.
 */
final class PlacesWorkQueues {
    private final ExecutorService search =
        Executors.newCachedThreadPool(daemonThreads("places-search"));
    private final ExecutorService photos =
        Executors.newCachedThreadPool(daemonThreads("places-photo"));

    Future<?> submitSearch(Runnable task) {
        return search.submit(task);
    }

    /** Photos stay cancellable, e.g. when their detail closes. */
    Future<?> submitPhoto(Runnable task) {
        return photos.submit(task);
    }

    void shutdownNow() {
        search.shutdownNow();
        photos.shutdownNow();
    }

    /**
     * Like the single-flight pin import, these queues outlive one panel.
     * Only validated data joins manual saves, reads and store closes on
     * the local queue. A provider blocked on open/read/close (#845)
     * occupies at most one file worker, never one per recreation.
     */
    static final class Pins {
        static final ExecutorService local = serial("pin-store");
        private static final ExecutorService files = serial("pin-file");

        private static ExecutorService serial(String name) {
            return new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(), daemonThreads(name));
        }

        static <T> void importFile(Supplier<T> read, Consumer<T> save) {
            files.execute(() -> {
                T data = read.get();
                if (data != null) local.execute(() -> save.accept(data));
            });
        }
    }

    private static ThreadFactory daemonThreads(String prefix) {
        AtomicInteger next = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(task, prefix + "-" + next.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
