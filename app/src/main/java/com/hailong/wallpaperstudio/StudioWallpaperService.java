package com.hailong.wallpaperstudio;

import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;
import android.graphics.*;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import java.io.File;

public class StudioWallpaperService extends WallpaperService {
    @Override public Engine onCreateEngine() { return new StudioEngine(); }

    private class StudioEngine extends Engine {
        private final Handler handler = new Handler(Looper.getMainLooper());
        private Bitmap bitmap;
        private Movie movie;
        private MediaPlayer player;
        private boolean playerPrepared;
        private boolean surfaceReady;
        private long movieStart;
        private boolean visible;
        // 24 fps is sufficient for the subtle still-image motion and GIF
        // playback while avoiding an unnecessary 30+ wakeups per second.
        private static final long FRAME_INTERVAL_MS = 42;
        private final Runnable drawTask = new Runnable() {
            @Override public void run() {
                drawFrame();
                if (visible && (movie != null || bitmap != null))
                    handler.postDelayed(this, FRAME_INTERVAL_MS);
            }
        };

        @Override public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            surfaceReady = holder.getSurface() != null && holder.getSurface().isValid();
            if (visible && surfaceReady) loadContent();
        }

        @Override public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            surfaceReady = holder.getSurface() != null && holder.getSurface().isValid();
            if (!surfaceReady) return;
            if (player != null) {
                try {
                    player.setDisplay(holder);
                    if (playerPrepared && visible && !player.isPlaying()) player.start();
                } catch (IllegalStateException | IllegalArgumentException e) {
                    reportPlaybackError("视频画面连接失败，请重新打开动态壁纸预览。");
                    releasePlayer();
                }
            }
            loadContent();
            drawFrame();
        }

        @Override public void onVisibilityChanged(boolean isVisible) {
            visible = isVisible;
            if (isVisible) {
                handler.removeCallbacks(drawTask);
                if (surfaceReady && getSurfaceHolder().getSurface() != null
                        && getSurfaceHolder().getSurface().isValid()) {
                    loadContent();
                    handler.post(drawTask);
                    if (player != null && playerPrepared && !player.isPlaying()) {
                        try { player.start(); }
                        catch (IllegalStateException e) {
                            reportPlaybackError("视频启动失败，请重新设置动态壁纸。");
                            releasePlayer();
                        }
                    }
                }
            } else {
                handler.removeCallbacks(drawTask);
                if (player != null && playerPrepared) {
                    try { if (player.isPlaying()) player.pause(); }
                    catch (IllegalStateException ignored) {}
                }
            }
        }

        @Override public void onSurfaceDestroyed(SurfaceHolder holder) {
            surfaceReady = false;
            handler.removeCallbacks(drawTask);
            releasePlayer();
            releaseVisuals();
            super.onSurfaceDestroyed(holder);
        }

        @Override public void onDestroy() {
            surfaceReady = false;
            handler.removeCallbacks(drawTask);
            releasePlayer();
            releaseVisuals();
            super.onDestroy();
        }

        private void releaseVisuals() {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            bitmap = null;
            movie = null;
        }

        private void loadContent() {
            if (!surfaceReady || player != null || bitmap != null || movie != null) return;
            SurfaceHolder holder = getSurfaceHolder();
            if (holder.getSurface() == null || !holder.getSurface().isValid()) return;
            String path = getSharedPreferences("wallpaper", MODE_PRIVATE).getString("path", null);
            if (path == null) {
                reportPlaybackError("没有找到已选择的壁纸文件，请返回应用重新选择。");
                return;
            }
            File file = new File(path);
            if (!file.exists() || !file.isFile()) {
                reportPlaybackError("找不到已导入的视频文件，请重新导入。");
                return;
            }
            String name = file.getName().toLowerCase(java.util.Locale.ROOT);
            try {
                if (name.endsWith(".mp4") || name.endsWith(".webm")) {
                    final MediaPlayer newPlayer = new MediaPlayer();
                    player = newPlayer;
                    playerPrepared = false;
                    newPlayer.setOnPreparedListener(mp -> {
                        if (player != mp) return;
                        playerPrepared = true;
                        try {
                            if (surfaceReady && holder.getSurface() != null && holder.getSurface().isValid()) {
                                mp.setDisplay(holder);
                                if (visible && !mp.isPlaying()) mp.start();
                            }
                            // If the surface is temporarily unavailable during a
                            // preview transition, onSurfaceChanged() will attach it
                            // and start playback once the new surface is valid.
                        } catch (IllegalStateException | IllegalArgumentException e) {
                            reportPlaybackError("视频已解码，但无法输出到动态壁纸画面。");
                            releasePlayer();
                        }
                    });
                    newPlayer.setOnErrorListener((mp, what, extra) -> {
                        if (player == mp) {
                            reportPlaybackError("视频解码或播放失败（" + what + "/" + extra
                                    + "）。请尝试相机原始 MP4 文件，或重新导入视频。");
                            releasePlayer();
                        }
                        return true;
                    });
                    newPlayer.setOnInfoListener((mp, what, extra) -> false);
                    newPlayer.setDataSource(file.getAbsolutePath());
                    newPlayer.setLooping(true);
                    newPlayer.setVolume(0f, 0f);
                    newPlayer.setDisplay(holder);
                    newPlayer.prepareAsync();
                } else if (name.endsWith(".gif")) {
                    movie = Movie.decodeFile(file.getAbsolutePath());
                    if (movie == null || movie.width() <= 0 || movie.height() <= 0) {
                        movie = null;
                        reportPlaybackError("GIF 文件无法解码，请重新导入或尝试其他 GIF。");
                    } else {
                        movieStart = android.os.SystemClock.uptimeMillis();
                    }
                } else {
                    bitmap = decodeWallpaperBitmap(file.getAbsolutePath());
                    if (bitmap == null) reportPlaybackError("图片无法解码，请重新导入。");
                }
            } catch (OutOfMemoryError memoryError) {
                reportPlaybackError("加载壁纸时手机内存不足，请尝试较小的文件。");
                releasePlayer();
                releaseVisuals();
            } catch (Exception e) {
                reportPlaybackError("壁纸加载失败：" +
                        (e.getMessage() == null ? "媒体文件或画面连接不受支持" : e.getMessage()));
                releasePlayer();
                releaseVisuals();
            }
        }

        private Bitmap decodeWallpaperBitmap(String path) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            Rect frame = getSurfaceHolder().getSurfaceFrame();
            int targetW = frame != null && frame.width() > 0
                    ? frame.width() : getResources().getDisplayMetrics().widthPixels;
            int targetH = frame != null && frame.height() > 0
                    ? frame.height() : getResources().getDisplayMetrics().heightPixels;
            targetW = Math.max(1, targetW * 2);
            targetH = Math.max(1, targetH * 2);
            int sample = 1;
            while (bounds.outWidth / sample > targetW * 2
                    || bounds.outHeight / sample > targetH * 2) sample *= 2;
            while (sample > 0) {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = sample;
                options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                try {
                    Bitmap decoded = BitmapFactory.decodeFile(path, options);
                    if (decoded != null) return decoded;
                } catch (OutOfMemoryError memoryError) {
                    // Retry with a smaller decoded image.
                }
                if (sample > (1 << 20)) break;
                sample *= 2;
            }
            return null;
        }

        private void reportPlaybackError(String message) {
            getSharedPreferences("wallpaper", MODE_PRIVATE).edit().putString("last_error", message).apply();
        }

        private void releasePlayer() {
            MediaPlayer old = player;
            player = null;
            playerPrepared = false;
            if (old != null) {
                try { old.setDisplay(null); } catch (Exception ignored) {}
                try { if (old.isPlaying()) old.stop(); } catch (Exception ignored) {}
                try { old.reset(); } catch (Exception ignored) {}
                try { old.release(); } catch (Exception ignored) {}
            }
        }

        private void drawFrame() {
            if (!visible || player != null || !surfaceReady) return;
            SurfaceHolder holder = getSurfaceHolder();
            Canvas canvas = null;
            try {
                canvas = holder.lockCanvas();
                if (canvas == null) return;
                canvas.drawColor(Color.BLACK);
                if (movie != null) {
                    int duration = Math.max(1, movie.duration());
                    int time = (int) ((android.os.SystemClock.uptimeMillis() - movieStart) % duration);
                    movie.setTime(time);
                    drawCentered(canvas, movie.width(), movie.height(),
                            (target, x, y) -> movie.draw(target, x, y));
                } else if (bitmap != null && !bitmap.isRecycled()) {
                    float progress = (float) ((Math.sin(android.os.SystemClock.uptimeMillis() / 5000.0) + 1) / 2);
                    drawBitmap(canvas, bitmap, 1.02f + progress * 0.09f);
                }
            } catch (Exception ignored) {
            } finally {
                if (canvas != null) try { holder.unlockCanvasAndPost(canvas); } catch (Exception ignored) {}
            }
        }

        private interface DrawContent { void draw(Canvas canvas, float x, float y); }

        private void drawCentered(Canvas canvas, int width, int height, DrawContent content) {
            float scale = Math.max(canvas.getWidth() / (float) Math.max(1, width),
                    canvas.getHeight() / (float) Math.max(1, height));
            canvas.save();
            canvas.translate((canvas.getWidth() - width * scale) / 2,
                    (canvas.getHeight() - height * scale) / 2);
            canvas.scale(scale, scale);
            content.draw(canvas, 0, 0);
            canvas.restore();
        }

        private void drawBitmap(Canvas canvas, Bitmap image, float scale) {
            float factor = Math.max(canvas.getWidth() / (float) image.getWidth(),
                    canvas.getHeight() / (float) image.getHeight()) * scale;
            float width = image.getWidth() * factor;
            float height = image.getHeight() * factor;
            float left = (canvas.getWidth() - width) / 2;
            float top = (canvas.getHeight() - height) / 2;
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(image, null, new RectF(left, top, left + width, top + height), paint);
        }
    }
}
