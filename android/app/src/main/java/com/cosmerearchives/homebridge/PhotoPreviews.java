package com.cosmerearchives.homebridge;

import android.graphics.Bitmap;
import android.media.ThumbnailUtils;
import android.os.CancellationSignal;
import android.util.LruCache;
import android.util.Size;
import android.view.View;
import android.widget.ImageView;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.*;

final class PhotoPreviews {
    private record Key(Path path, long modified, long length, int pixels) {}
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 10, TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(), r -> new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "Photo preview"));
    private final LruCache<Key, Bitmap> cache = new LruCache<>((int)Math.min(
        Runtime.getRuntime().maxMemory() / 8, 24L * 1024 * 1024)) {
        @Override protected int sizeOf(Key key, Bitmap image) { return image.getAllocationByteCount(); }
    };

    void bind(ImageView image, Path path, long modified, long length, int pixels) {
        var key = new Key(path, modified, length, Math.min(512, pixels));
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            CancellationSignal signal;
            Runnable task;
            @Override public void onViewAttachedToWindow(View v) {
                Bitmap cached = cache.get(key);
                if (cached != null) { image.setImageBitmap(cached); return; }
                if (workers.isShutdown()) return;
                var token = new CancellationSignal();
                signal = token;
                task = () -> {
                    try {
                        Bitmap bitmap = ThumbnailUtils.createImageThumbnail(path.toFile(),
                            new Size(key.pixels, key.pixels), token);
                        if (token.isCanceled() || bitmap == null) return;
                        cache.put(key, bitmap);
                        image.post(() -> {
                            if (signal == token && image.isAttachedToWindow()) image.setImageBitmap(bitmap);
                        });
                    } catch (IOException | RuntimeException ignored) {
                        // Keep the type icon when the image is unavailable or unsupported.
                    }
                };
                workers.execute(task);
            }
            @Override public void onViewDetachedFromWindow(View v) {
                if (task != null) workers.remove(task);
                if (signal != null) signal.cancel();
                signal = null;
                task = null;
                image.setImageDrawable(null);
            }
        });
    }

    void close() { workers.shutdownNow(); cache.evictAll(); }
}
