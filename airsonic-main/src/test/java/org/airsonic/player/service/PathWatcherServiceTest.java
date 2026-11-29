package org.airsonic.player.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PathWatcherServiceTest {

    private static final BiConsumer<Path, WatchEvent<Path>> NOOP = (path, event) -> {
    };

    @TempDir
    private Path firstDir;

    @TempDir
    private Path secondDir;

    private PathWatcherService pathWatcherService;

    @BeforeEach
    public void setup() throws Exception {
        pathWatcherService = new PathWatcherService();
    }

    @AfterEach
    public void cleanup() throws Exception {
        ((WatchService) ReflectionTestUtils.getField(pathWatcherService, "watchService")).close();
        ((ExecutorService) ReflectionTestUtils.getField(pathWatcherService, "watcherThread")).shutdownNow();
        ((ExecutorService) ReflectionTestUtils.getField(pathWatcherService, "watcherFunctionThreadPool")).shutdownNow();
    }

    @SuppressWarnings("unchecked")
    private Map<String, WatchKey> watchNames() {
        return (Map<String, WatchKey>) ReflectionTestUtils.getField(pathWatcherService, "watchNames");
    }

    @SuppressWarnings("unchecked")
    private Map<WatchKey, ?> watchFunctions() {
        return (Map<WatchKey, ?>) ReflectionTestUtils.getField(pathWatcherService, "watchFunctions");
    }

    @Test
    public void testRemoveWatcherCancelsKeyAndForgetsName() throws Exception {
        pathWatcherService.setWatcher("watcher", firstDir, NOOP, null, NOOP, null);
        WatchKey key = watchNames().get("watcher");
        assertTrue(key.isValid());

        pathWatcherService.removeWatcher("watcher");

        assertFalse(key.isValid());
        assertTrue(watchNames().isEmpty());
        assertTrue(watchFunctions().isEmpty());
    }

    @Test
    public void testRemoveWatcherWithUnknownNameIsNoOp() {
        assertDoesNotThrow(() -> pathWatcherService.removeWatcher("never registered"));
        assertTrue(watchNames().isEmpty());
    }

    @Test
    public void testSetWatcherTwiceUnderOneNameLeavesOneLiveRegistration() throws Exception {
        pathWatcherService.setWatcher("watcher", firstDir, NOOP, null, NOOP, null);
        WatchKey firstKey = watchNames().get("watcher");

        pathWatcherService.setWatcher("watcher", secondDir, NOOP, null, NOOP, null);
        WatchKey secondKey = watchNames().get("watcher");

        assertFalse(firstKey.isValid());
        assertTrue(secondKey.isValid());
        assertEquals(secondDir, secondKey.watchable());
        assertEquals(1, watchNames().size());
        assertEquals(1, watchFunctions().size());
        assertTrue(watchFunctions().containsKey(secondKey));
    }

    // #243: handlers are bounded at this layer

    private static final int PERMITS = PathWatcherService.MAX_CONCURRENT_HANDLERS;
    private static final long WAIT_SECONDS = 30;

    private Semaphore handlerPermits() {
        return (Semaphore) ReflectionTestUtils.getField(pathWatcherService, "handlerPermits");
    }

    // Waits for a state to be reached, up to WAIT_SECONDS; the outcome is asserted by the caller.
    private static void awaitState(BooleanSupplier reached) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!reached.getAsBoolean() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
    }

    @Test
    public void testConcurrentHandlersNeverExceedThePermits() throws Exception {
        int events = PERMITS * 3;
        AtomicInteger running = new AtomicInteger();
        AtomicInteger mostAtOnce = new AtomicInteger();
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(events);
        BiConsumer<Path, WatchEvent<Path>> handler = (path, event) -> {
            mostAtOnce.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                gate.await(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                running.decrementAndGet();
                finished.countDown();
            }
        };

        for (int i = 0; i < events; i++) {
            pathWatcherService.dispatch(handler, firstDir, null);
        }

        // settled: either the bound holds with every other event queued for a permit, or it was
        // exceeded
        awaitState(() -> mostAtOnce.get() > PERMITS
                || (running.get() == PERMITS && handlerPermits().getQueueLength() == events - PERMITS));
        assertEquals(PERMITS, mostAtOnce.get());

        gate.countDown();
        assertTrue(finished.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(PERMITS, mostAtOnce.get());
    }

    @Test
    public void testEveryEventReachesItsHandler() throws Exception {
        int events = PERMITS * 3;
        Set<Path> handled = ConcurrentHashMap.newKeySet();
        CountDownLatch finished = new CountDownLatch(events);
        BiConsumer<Path, WatchEvent<Path>> handler = (path, event) -> {
            handled.add(path);
            finished.countDown();
        };

        for (int i = 0; i < events; i++) {
            pathWatcherService.dispatch(handler, firstDir.resolve("event-" + i), null);
        }

        assertTrue(finished.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(events, handled.size());
    }

    @Test
    public void testDispatchReturnsWhileAllPermitsAreHeld() throws Exception {
        CountDownLatch allPermitsHeld = new CountDownLatch(PERMITS);
        CountDownLatch gate = new CountDownLatch(1);
        BiConsumer<Path, WatchEvent<Path>> blocking = (path, event) -> {
            allPermitsHeld.countDown();
            try {
                gate.await(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        for (int i = 0; i < PERMITS; i++) {
            pathWatcherService.dispatch(blocking, firstDir, null);
        }
        assertTrue(allPermitsHeld.await(WAIT_SECONDS, TimeUnit.SECONDS));

        CountDownLatch lateHandled = new CountDownLatch(1);
        assertTimeoutPreemptively(Duration.ofSeconds(WAIT_SECONDS),
                () -> pathWatcherService.dispatch((path, event) -> lateHandled.countDown(), secondDir, null));

        gate.countDown();
        assertTrue(lateHandled.await(WAIT_SECONDS, TimeUnit.SECONDS));
    }
}
