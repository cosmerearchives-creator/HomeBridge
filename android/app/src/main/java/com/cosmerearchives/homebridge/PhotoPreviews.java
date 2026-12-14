package com.cosmerearchives.homebridge;

import android.graphics.Bitmap;
import android.media.ThumbnailUtils;
import android.os.CancellationSignal;
import android.os.PowerManager;
import android.util.LruCache;
import android.util.Size;
import android.view.View;
import android.widget.ImageView;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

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

    void bind(ImageView image, Path path, long modified, long length, int pixels, boolean video,
              boolean directory, boolean cycle, Predicate<Boolean> idle) {
        int size = Math.min(directory ? 256 : 512, pixels);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            final PowerManager power = image.getContext().getSystemService(PowerManager.class);
            final int delay = 6000 + Math.floorMod(path.hashCode(), 3000);
            final Runnable tick = this::advance;
            CancellationSignal signal;
            Runnable task;
            List<Key> candidates;
            int index;
            int attempted;

            @Override public void onViewAttachedToWindow(View v) {
                signal = new CancellationSignal();
                candidates = directory ? null : List.of(new Key(path, modified, length, size));
                index = attempted = 0;
                if (directory || video) image.postDelayed(tick, 180);
                else advance();
            }

            private void advance() {
                if (signal == null || workers.isShutdown()) return;
                // Explorer reloads the listing on resume, so stop callbacks in the background.
                if (image.getWindowVisibility() != View.VISIBLE) return;
                if ((directory || video) && (!idle.test(attempted > 0) || !image.isShown()
                        || (attempted > 0 && power.isPowerSaveMode()))) {
                    image.postDelayed(tick, attempted == 0 ? 600 : delay);
                    return;
                }
                if (candidates != null) {
                    Bitmap cached = cache.get(candidates.get(index));
                    if (cached != null) {
                        display(cached);
                        return;
                    }
                    // Once through the set, never decode again just to keep cycling.
                    if (attempted >= candidates.size()) return;
                }
                var token = signal;
                var known = candidates;
                int position = index;
                task = () -> {
                    List<Key> keys = known == null ? new ArrayList<>() : known;
                    Bitmap bitmap = null;
                    try {
                        if (known == null) {
                            for (Path file : PreviewFiles.covers(path, token::isCanceled)) {
                                var f = file.toFile();
                                keys.add(new Key(file, f.lastModified(), f.length(), size));
                            }
                        }
                        if (keys.isEmpty() || token.isCanceled()) return;
                        var key = keys.get(position);
                        bitmap = cache.get(key);
                        if (bitmap == null) {
                            var bounds = new Size(size, size);
                            bitmap = video ? ThumbnailUtils.createVideoThumbnail(key.path.toFile(), bounds, token)
                                : ThumbnailUtils.createImageThumbnail(key.path.toFile(), bounds, token);
                            if (!token.isCanceled() && bitmap != null) cache.put(key, bitmap);
                        }
                    } catch (IOException | RuntimeException ignored) {
                        // Keep the type icon for inaccessible folders or unsupported media.
                    }
                    if (token.isCanceled() || keys.isEmpty()) return;
                    Bitmap result = bitmap;
                    image.post(() -> {
                        if (signal != token || !image.isAttachedToWindow()) return;
                        candidates = keys;
                        if (attempted > 0 && !idle.test(true)) image.postDelayed(tick, delay);
                        else display(result);
                    });
                };
                workers.execute(task);
            }

            private void display(Bitmap bitmap) {
                if (bitmap != null) image.setImageBitmap(bitmap);
                attempted++;
                index = (index + 1) % candidates.size();
                if (cycle && candidates.size() > 1) image.postDelayed(tick, delay);
            }

            @Override public void onViewDetachedFromWindow(View v) {
                image.removeCallbacks(tick);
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
