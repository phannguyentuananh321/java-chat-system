package edu.hcmus.chat.user.ui;

import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsyncUiTest {

    @Test
    void rejectsCallsFromNonEventDispatchThread() throws Exception {
        AtomicReference<Throwable> thrown = new AtomicReference<>();

        Thread worker = new Thread(() -> {
            try {
                AsyncUi.runAsync(() -> 1, value -> { }, error -> { });
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        worker.start();
        worker.join(3_000);

        assertInstanceOf(IllegalStateException.class, thrown.get());
    }

    @Test
    void deliversResultAndRunsCallbackOnEventDispatchThread() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Integer> value = new AtomicReference<>();
        AtomicBoolean callbackOnEdt = new AtomicBoolean(false);

        SwingUtilities.invokeAndWait(() -> AsyncUi.runAsync(
                () -> 42,
                result -> {
                    value.set(result);
                    callbackOnEdt.set(SwingUtilities.isEventDispatchThread());
                    done.countDown();
                },
                error -> done.countDown()));

        assertTrue(done.await(3, TimeUnit.SECONDS));
        assertEquals(42, value.get());
        assertTrue(callbackOnEdt.get());
    }

    @Test
    void unwrapsExecutionExceptionToRootCause() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        IllegalStateException root = new IllegalStateException("boom");

        SwingUtilities.invokeAndWait(() -> AsyncUi.runAsync(
                () -> {
                    throw new RuntimeException("wrapper", root);
                },
                value -> done.countDown(),
                error -> {
                    failure.set(error);
                    done.countDown();
                }));

        assertTrue(done.await(3, TimeUnit.SECONDS));
        assertSame(root, failure.get());
    }

    @Test
    void rootCauseStopsAtDeepestCause() {
        Throwable deepest = new IllegalStateException("root");
        Throwable middle = new RuntimeException("middle", deepest);
        Throwable top = new RuntimeException("top", middle);

        assertSame(deepest, AsyncUi.rootCause(top));
    }
}
