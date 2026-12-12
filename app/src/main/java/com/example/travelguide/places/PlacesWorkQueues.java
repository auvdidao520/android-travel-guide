package com.example.travelguide.places;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Background queues for {@link PlacesActivity}. Place search and detail
 * photos each get their own single-thread queue: a slow photo download
 * (including one whose detail was already closed) must never hold up a
 * new search, and searches stay serialized so a superseded query can be
 * cancelled before it starts. Pure Java so the separation can be
 * host-tested without Android.
 */
final class PlacesWorkQueues {
    private final ExecutorService search = Executors.newSingleThreadExecutor();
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
}
