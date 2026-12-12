package edu.hcmus.chat.user.ui;

import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Cầu nối nhỏ giữa công việc nền và giao diện Swing.
 *
 * <p>Quy ước:</p>
 * <ul>
 *   <li>Phải gọi từ EDT; gọi từ luồng khác sẽ ném {@link IllegalStateException}.</li>
 *   <li>{@code backgroundWork} chạy ở luồng nền nên tuyệt đối không đọc/ghi
 *       component Swing trong đó.</li>
 *   <li>{@code onSuccess}/{@code onFailure} chạy trong {@code done()}, tức là
 *       trên EDT, nên được phép cập nhật UI.</li>
 * </ul>
 *
 * <p>Mọi exception từ luồng nền đều được bóc tới nguyên nhân gốc trước khi
 * chuyển cho {@code onFailure}.</p>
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
     * Bóc {@link ExecutionException} nhiều lớp để UI nhận đúng exception
     * nghiệp vụ (ví dụ {@code DataAccessException}) thay vì wrapper của
     * {@link SwingWorker#get()}.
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
