package com.example.travelguide.places;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Background queues for {@link PlacesActivity}. Detail photos keep
 * their own single-thread queue: a slow photo download (including one
 * whose detail was already closed) must never hold up a new search,
 * and queued photos stay cancellable (issue #170).
 *
 * <p>Searches run on a cached pool instead of one thread. The SDK
 * search is a synchronous call that may not respond to interruption,
 * so on a single thread a superseded search that is stuck waiting for
 * its response left the new keyword queued behind it — the page
 * showed searching while the new query had not even started (issue
 * #247). On the pool the superseding search starts at once; the
 * stuck call may finish in the background, and the generation gate in
 * {@code PlacesSearchState} rejects its stale result. Threads are
 * daemon and idle ones are reaped by the pool, so a stuck call cannot
 * keep the process alive. Pure Java so the separation can be
 * host-tested without Android.
 */
final class PlacesWorkQueues {
    private final ExecutorService search =
        Executors.newCachedThreadPool(daemonThreads("places-search"));
    private final ExecutorService photos = Executors.newSingleThreadExecutor();

    Future<?> submitSearch(Runnable task) {
        return search.submit(task);
    }

    /** Queued photos stay cancellable, e.g. when their detail closes. */
    Future<?> submitPhoto(Runnable task) {
        return photos.submit(task);
    }

    void shutdownNow() {
        search.shutdownNow();
        photos.shutdownNow();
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
