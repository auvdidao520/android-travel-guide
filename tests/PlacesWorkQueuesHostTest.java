package com.example.travelguide.places;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Regression for issue #170: place search and detail-photo downloads shared
 * one single-thread queue in PlacesActivity. Closing a detail did not cancel
 * its photo, and starting a new search only cancelled the old search, so
 * photos from already-closed details ran (or timed out) one by one before
 * the new search could even start, while the page already showed searching.
 *
 * Search and photo work must therefore run on separate queues, and a queued
 * photo whose detail was closed must be cancellable so it cannot hold up
 * the next detail's photo either.
 */
public final class PlacesWorkQueuesHostTest {
    private static int cases;

    public static void main(String[] args) throws Exception {
        closedDetailPhotosDoNotBlockSearch();
        cancelledQueuedPhotoDoesNotBlockNextPhoto();
        System.out.println("PASS_PLACES_WORK_QUEUES (" + cases + " cases)");
    }

    // Three details opened and closed with slow photos, then a new search:
    // the search must start while the first photo is still downloading.
    private static void closedDetailPhotosDoNotBlockSearch() throws Exception {
        PlacesWorkQueues work = new PlacesWorkQueues();
        CountDownLatch photoStarted = new CountDownLatch(1);
        CountDownLatch releasePhoto = new CountDownLatch(1);
        try {
            for (int i = 0; i < 3; i++) {
                work.submitPhoto(() -> {
                    photoStarted.countDown();
                    await(releasePhoto);
                });
            }
            check(photoStarted.await(5, TimeUnit.SECONDS), "first photo never started");

            CountDownLatch searchRan = new CountDownLatch(1);
            work.submitSearch(searchRan::countDown);
            check(searchRan.await(5, TimeUnit.SECONDS),
                "search blocked behind closed-detail photos");
            cases++;
        } finally {
            releasePhoto.countDown();
            work.shutdownNow();
        }
    }

    // Closing a detail cancels its still-queued photo: that photo must not
    // run, and the next detail's photo must not wait behind it.
    private static void cancelledQueuedPhotoDoesNotBlockNextPhoto() throws Exception {
        PlacesWorkQueues work = new PlacesWorkQueues();
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicBoolean cancelledRan = new AtomicBoolean();
        try {
            work.submitPhoto(() -> {
                firstStarted.countDown();
                await(releaseFirst);
            });
            check(firstStarted.await(5, TimeUnit.SECONDS), "first photo never started");

            Future<?> queued = work.submitPhoto(() -> cancelledRan.set(true));
            check(queued.cancel(true), "queued photo was not cancellable");

            CountDownLatch nextRan = new CountDownLatch(1);
            work.submitPhoto(nextRan::countDown);
            releaseFirst.countDown();
            check(nextRan.await(5, TimeUnit.SECONDS),
                "next photo blocked behind cancelled photo");
            check(!cancelledRan.get(), "cancelled photo still ran");
            cases++;
        } finally {
            releaseFirst.countDown();
            work.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
