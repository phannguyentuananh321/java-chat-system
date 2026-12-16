package edu.hcmus.chat.user.ui;

import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Small bridge between background work and the Swing UI.
 *
 * <p>Contract:</p>
 * <ul>
 *   <li>Must be called from the EDT; other threads get an {@link IllegalStateException}.</li>
 *   <li>{@code backgroundWork} runs on a background thread: never read/write
 *       Swing components there.</li>
 *   <li>{@code onSuccess}/{@code onFailure} run inside {@code done()}, i.e.
 *       on the EDT, so they may update the UI.</li>
 * </ul>
 *
 * <p>Every background exception is unwrapped to its root cause before
 * being passed to {@code onFailure}.</p>
 */
public final class AsyncUi {

    private AsyncUi() {
    }

    public static <T> void runAsync(Supplier<T> backgroundWork,
                                    Consumer<? super T> onSuccess,
                                    Consumer<Throwable> onFailure) {
        requireEventDispatchThread();
        Objects.requireNonNull(backgroundWork, "backgroundWork");
        Objects.requireNonNull(onSuccess, "onSuccess");
        Objects.requireNonNull(onFailure, "onFailure");

        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() {
                return backgroundWork.get();
            }

            @Override
            protected void done() {
                try {
                    onSuccess.accept(get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    onFailure.accept(e);
                } catch (ExecutionException e) {
                    onFailure.accept(rootCause(e));
                } catch (CancellationException e) {
                    onFailure.accept(e);
                }
            }
        }.execute();
    }

    public static void runAsync(Runnable backgroundWork,
                                Runnable onSuccess,
                                Consumer<Throwable> onFailure) {
        Objects.requireNonNull(backgroundWork, "backgroundWork");
        Objects.requireNonNull(onSuccess, "onSuccess");
        runAsync(() -> {
            backgroundWork.run();
            return null;
        }, ignored -> onSuccess.run(), onFailure);
    }

    /**
     * Unwraps nested {@link ExecutionException}s so the UI receives the real
     * business exception (e.g. {@code DataAccessException}) instead of the
     * {@link SwingWorker#get()} wrapper.
     */
    static Throwable rootCause(Throwable throwable) {
        Throwable cause = throwable;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static void requireEventDispatchThread() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("AsyncUi.runAsync phải được gọi từ EDT");
        }
    }
}
