package dev.openkeyboard.ioskeyboard;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Dedicated high-priority single-thread actor that serializes all native {@code librime}
 * JNI operations completely off the Android UI thread.
 *
 * <p>Because every keystroke, schema switch, selection, reset, and teardown runs FIFO
 * on this single thread, keystrokes never race with selections and the UI thread never
 * stalls on dictionary lookup or LevelDB userdb flushes.
 */
final class RimeEngineActor {
    private static final RimeEngineActor INSTANCE = new RimeEngineActor();

    private final HandlerThread thread;
    private final Handler handler;

    private RimeEngineActor() {
        thread = new HandlerThread("rime-engine-actor", Process.THREAD_PRIORITY_URGENT_DISPLAY);
        thread.setDaemon(true);
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    static RimeEngineActor getInstance() {
        return INSTANCE;
    }

    void post(Runnable task) {
        if (task != null) {
            handler.post(task);
        }
    }

    /**
     * Runs {@code task} in strict FIFO order after all previously posted keystrokes,
     * waiting up to {@code timeoutMs} so the UI thread can never ANR even under heavy load.
     */
    <T> T callSync(Callable<T> task, long timeoutMs, T fallback) {
        if (Thread.currentThread() == thread) {
            try {
                return task.call();
            } catch (Exception ignored) {
                return fallback;
            }
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<T> result = new AtomicReference<>(fallback);
        handler.post(() -> {
            try {
                result.set(task.call());
            } catch (Exception ignored) {
            } finally {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                return fallback;
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return fallback;
        }
        return result.get();
    }
}
