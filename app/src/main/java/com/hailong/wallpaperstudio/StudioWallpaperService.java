package com.hailong.wallpaperstudio;

import android.service.wallpaper.WallpaperService;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.graphics.*;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.util.Locale;

public class StudioWallpaperService extends WallpaperService {
    private static final String TAG = "WallpaperStudioVideo";
    @Override public Engine onCreateEngine() { return new StudioEngine(); }

    private class StudioEngine extends Engine {
        private final Handler handler = new Handler(Looper.getMainLooper());
        private Bitmap bitmap;
        private Movie movie;
        private MediaPlayer player;
        private long movieStart;
        private boolean visible;
        private boolean surfaceReady;
        private boolean videoPrepared;
        private String loadedPath;
        private String playbackError;
        private final Runnable drawTask = new Runnable() {
            @Override public void run() {
                drawFrame();
                if (visible && player == null && (movie != null || bitmap != null || playbackError != null)) {
                    handler.postDelayed(this, 33);
                }
            }
        };

        @Override public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            surfaceReady = holder.getSurface() != null && holder.getSurface().isValid();
            Log.i(TAG, "surface changed: ready=" + surfaceReady + ", size=" + width + "x" + height);
            if (surfaceReady) {
                if (player != null) {
                    try { player.setSurface(holder.getSurface()); }
                    catch (Exception e) { failVideo("无法连接显示画面"); }
                } else {
                    loadContent();
                }
                drawFrame();
                if (visible) startDrawing();
            }
        }

        @Override public void onVisibilityChanged(boolean v) {
            visible = v;
            if (v) {
                loadContent();
                if (videoPrepared && player != null) {
                    try { if (!player.isPlaying()) player.start(); }
                    catch (Exception e) { failVideo("视频启动失败"); }
                }
                startDrawing();
            } else {
                handler.removeCallbacks(drawTask);
                if (player != null && videoPrepared) {
                    try { if (player.isPlaying()) player.pause(); } catch (Exception ignored) {}
                }
            }
        }

        @Override public void onSurfaceDestroyed(SurfaceHolder holder) {
            surfaceReady = false;
            handler.removeCallbacks(drawTask);
            releasePlayer();
            loadedPath = null;
            super.onSurfaceDestroyed(holder);
        }

        @Override public void onDestroy() {
            handler.removeCallbacks(drawTask);
            releaseContent();
            super.onDestroy();
        }

        private void startDrawing() {
            handler.removeCallbacks(drawTask);
            if (visible) handler.post(drawTask);
        }

        private void loadContent() {
            if (!surfaceReady) return;
            String path = getSharedPreferences("wallpaper", MODE_PRIVATE).getString("path", null);
            if (path == null) {
                playbackError = "请返回壁纸工坊重新选择内容";
                drawFrame();
                return;
            }
            if (path.equals(loadedPath) && (player != null || bitmap != null || movie != null || playbackError != null)) return;

            releaseContent();
            loadedPath = path;
            File file = new File(path);
            if (!file.isFile() || !file.canRead()) {
                playbackError = "找不到壁纸文件，请重新导入";
                drawFrame();
                return;
            }

            String name = file.getName().toLowerCase(Locale.ROOT);
            try {
                if (name.endsWith(".mp4") || name.endsWith(".webm")) {
                    prepareVideo(file);
                } else if (name.endsWith(".gif")) {
                    movie = Movie.decodeFile(path);
                    if (movie == null) throw new IllegalStateException("GIF 文件无法解码");
                    movieStart = SystemClock.uptimeMillis();
                } else {
                    bitmap = BitmapFactory.decodeFile(path);
                    if (bitmap == null) throw new IllegalStateException("图片文件无法解码");
                }
            } catch (Exception e) {
                releasePlayer();
                playbackError = "无法读取壁纸：" + safeMessage(e);
            }
            drawFrame();
        }

        private void prepareVideo(File file) throws Exception {
            Log.i(TAG, "preparing video: " + file.getName() + ", bytes=" + file.length());
            Surface surface = getSurfaceHolder().getSurface();
            if (surface == null || !surface.isValid()) throw new IllegalStateException("显示画面尚未准备好");

            MediaPlayer mp = new MediaPlayer();
            player = mp;
            videoPrepared = false;
            playbackError = null;
            mp.setDataSource(file.getAbsolutePath());
            mp.setSurface(surface);
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            mp.setOnPreparedListener(prepared -> {
                if (player != prepared) return;
                videoPrepared = true;
                playbackError = null;
                Log.i(TAG, "video prepared");
                try {
                    prepared.setLooping(true);
                    prepared.seekTo(0);
                    if (visible && surfaceReady && !prepared.isPlaying()) prepared.start();
                } catch (Exception e) {
                    failVideo("视频播放启动失败");
                }
                drawFrame();
            });
            mp.setOnErrorListener((failed, what, extra) -> {
                Log.e(TAG, "MediaPlayer error: what=" + what + ", extra=" + extra);
                if (player == failed) failVideo("视频解码失败（" + what + "/" + extra + "）");
                return true;
            });
            mp.setOnInfoListener((current, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    playbackError = null;
                    Log.i(TAG, "VIDEO_RENDERING_START");
                }
                return false;
            });
            mp.prepareAsync();
        }

        private void failVideo(String message) {
            Log.e(TAG, "video playback failed: " + message);
            playbackError = message;
            releasePlayer();
            drawFrame();
            if (visible) startDrawing();
        }

        private String safeMessage(Exception e) {
            String message = e.getMessage();
            return message == null || message.trim().isEmpty() ? "格式可能不受支持" : message;
        }

        private void releasePlayer() {
            videoPrepared = false;
            Log.i(TAG, "release player");
            if (player != null) {
                MediaPlayer old = player;
                player = null;
                try { old.setOnPreparedListener(null); old.setOnErrorListener(null); } catch (Exception ignored) {}
                try { old.setSurface(null); } catch (Exception ignored) {}
                try { old.stop(); } catch (Exception ignored) {}
                try { old.release(); } catch (Exception ignored) {}
            }
        }

        private void releaseContent() {
            releasePlayer();
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            bitmap = null;
            movie = null;
            playbackError = null;
            loadedPath = null;
        }

        private void drawFrame() {
            if (!visible || !surfaceReady || (player != null && videoPrepared)) return;
            SurfaceHolder holder = getSurfaceHolder();
            Canvas canvas = null;
            try {
                canvas = holder.lockCanvas();
                if (canvas == null) return;
                canvas.drawColor(Color.BLACK);
                if (movie != null) {
                    int duration = Math.max(1, movie.duration());
                    int time = (int) ((SystemClock.uptimeMillis() - movieStart) % duration);
                    movie.setTime(time);
                    drawCentered(canvas, movie.width(), movie.height(), (c, x, y) -> movie.draw(c, x, y));
                } else if (bitmap != null && !bitmap.isRecycled()) {
                    float pulse = (float) ((Math.sin(SystemClock.uptimeMillis() / 5000.0) + 1) / 2);
                    drawBitmap(canvas, bitmap, 1.02f + pulse * 0.09f);
                } else if (playbackError != null) {
                    drawMessage(canvas, playbackError);
                } else if (player != null) {
                    drawMessage(canvas, "视频正在加载…");
                } else {
                    drawMessage(canvas, "请返回壁纸工坊选择壁纸");
                }
            } catch (Exception ignored) {
            } finally {
                if (canvas != null) try { holder.unlockCanvasAndPost(canvas); } catch (Exception ignored) {}
            }
        }

        private void drawMessage(Canvas canvas, String message) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.WHITE);
            paint.setTextSize(36f);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(message, canvas.getWidth() / 2f, canvas.getHeight() / 2f, paint);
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
            float fit = Math.max(canvas.getWidth() / (float) image.getWidth(),
                    canvas.getHeight() / (float) image.getHeight()) * scale;
            float width = image.getWidth() * fit;
            float height = image.getHeight() * fit;
            float left = (canvas.getWidth() - width) / 2;
            float top = (canvas.getHeight() - height) / 2;
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(image, null, new RectF(left, top, left + width, top + height), paint);
        }
    }
}
