package com.example.travelguide.places;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
        closedDetailRunningPhotoDoesNotBlockNextPhoto();
        supersedingSearchStartsBehindStuckSearch();
        pinImportDoesNotBlockLocalSave();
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

    // Issue #468: closing a detail cancels its photo Future, but the
    // download may not respond to interruption at once. The next
    // detail's photo must still start instead of queueing behind the
    // closed detail's stuck read on a shared single thread.
    private static void closedDetailRunningPhotoDoesNotBlockNextPhoto() throws Exception {
        PlacesWorkQueues work = new PlacesWorkQueues();
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        try {
            Future<?> closed = work.submitPhoto(() -> {
                firstStarted.countDown();
                // Uninterruptible wait: keep waiting through interrupts
                // until released, like a socket read that has not yet
                // noticed the cancellation.
                boolean done = false;
                while (!done) {
                    try {
                        done = releaseFirst.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        // The download does not respond to interruption.
                    }
                }
            });
            check(firstStarted.await(5, TimeUnit.SECONDS), "first photo never started");
            check(closed.cancel(true), "closed detail photo was not cancellable");

            CountDownLatch nextStarted = new CountDownLatch(1);
            work.submitPhoto(nextStarted::countDown);
            check(nextStarted.await(2, TimeUnit.SECONDS),
                "next detail photo queued behind closed detail's stuck photo");
            cases++;
        } finally {
            releaseFirst.countDown();
            work.shutdownNow();
        }
    }

    // Issue #247: the old search is stuck in a synchronous call that
    // ignores interruption (the latch await below re-waits after an
    // interrupt, like a blocking SDK read). Cancelling it and
    // submitting the new keyword must still start the new search.
    private static void supersedingSearchStartsBehindStuckSearch() throws Exception {
        PlacesWorkQueues work = new PlacesWorkQueues();
        CountDownLatch oldStarted = new CountDownLatch(1);
        CountDownLatch releaseOld = new CountDownLatch(1);
        try {
            Future<?> old = work.submitSearch(() -> {
                oldStarted.countDown();
                // Uninterruptible wait: keep waiting through interrupts
                // until released, as a stuck synchronous SDK call would.
                boolean done = false;
                while (!done) {
                    try {
                        done = releaseOld.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        // The SDK call does not respond to interruption.
                    }
                }
            });
            check(oldStarted.await(5, TimeUnit.SECONDS), "old search never started");
            old.cancel(true);

            CountDownLatch newStarted = new CountDownLatch(1);
            work.submitSearch(newStarted::countDown);
            check(newStarted.await(2, TimeUnit.SECONDS),
                "new search queued behind stuck superseded search");
            cases++;
        } finally {
            releaseOld.countDown();
            work.shutdownNow();
        }
    }

    // #845: the user saves and leaves while a document provider is
    // still reading. The file cannot hold the form or its store open.
    private static void pinImportDoesNotBlockLocalSave() throws Exception {
        ExecutorService local = PlacesWorkQueues.Pins.local;
        CountDownLatch reading = new CountDownLatch(1), release = new CountDownLatch(1);
        CountDownLatch imported = new CountDownLatch(1);
        List<String> writes = new ArrayList<>();
        try {
            PlacesWorkQueues.Pins.importFile(() -> {
                reading.countDown();
                await(release);
                return "import";
            }, data -> {
                writes.add(data);
                imported.countDown();
            });
            check(reading.await(5, TimeUnit.SECONDS), "file did not start");
            local.execute(() -> writes.add("manual"));
            local.submit(() -> writes.add("close")).get(5, TimeUnit.SECONDS);
            check(writes.equals(List.of("manual", "close")), "panel waited for the file");
        } finally {
            release.countDown();
        }
        check(imported.await(5, TimeUnit.SECONDS), "validated import lost on close");
        check(writes.equals(List.of("manual", "close", "import")), "wrong store order: " + writes);
        cases++;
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
