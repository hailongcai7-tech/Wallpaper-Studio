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
        private long movieStart;
        private boolean visible;
        private final Runnable drawTask = new Runnable() {
            @Override public void run() { drawFrame(); if(visible && (movie!=null || bitmap!=null)) handler.postDelayed(this, 33); }
        };

        @Override public void onSurfaceChanged(SurfaceHolder holder,int format,int width,int height) {
            super.onSurfaceChanged(holder,format,width,height);
            // A recreated/resized surface may invalidate the surface previously
            // attached to MediaPlayer. Reattach it before continuing playback.
            if (player != null) {
                try {
                    player.setDisplay(holder);
                    if (playerPrepared && visible && !player.isPlaying()) player.start();
                } catch (IllegalStateException | IllegalArgumentException e) {
                    releasePlayer();
                }
            }
            loadContent();
            drawFrame();
        }
        @Override public void onVisibilityChanged(boolean v) {
            visible=v;
            if(v){
                loadContent();
                handler.removeCallbacks(drawTask);
                handler.post(drawTask);
                if(player!=null && playerPrepared && !player.isPlaying()) {
                    try { player.start(); } catch(IllegalStateException ignored) {}
                }
            }
            else {handler.removeCallbacks(drawTask);if(player!=null&&player.isPlaying())player.pause();}
        }
        @Override public void onSurfaceDestroyed(SurfaceHolder holder) {
            visible=false;
            handler.removeCallbacks(drawTask);
            releasePlayer();
            releaseVisuals();
            super.onSurfaceDestroyed(holder);
        }
        @Override public void onDestroy(){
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
            if(player!=null || bitmap!=null || movie!=null) return;
            String path=getSharedPreferences("wallpaper",MODE_PRIVATE).getString("path",null);
            if(path==null)return;
            File f=new File(path);if(!f.exists())return;
            String n=f.getName().toLowerCase();
            try {
                if(n.endsWith(".mp4")||n.endsWith(".webm")) {
                    player=new MediaPlayer();player.setDataSource(path);
                    player.setDisplay(getSurfaceHolder());
                    player.setLooping(true);player.setVolume(0f,0f);
                    player.setOnPreparedListener(mp->{
                        if (player == mp) {
                            playerPrepared = true;
                            if (visible) {
                                try { mp.start(); }
                                catch (IllegalStateException e) { reportPlaybackError("播放器启动失败，请尝试 MP4（H.264/AAC）格式。"); }
                            }
                        }
                    });
                    player.setOnErrorListener((mp,what,extra)->{
                        if (player == mp) {
                            reportPlaybackError("设备无法播放此视频（错误代码 " + what + "/" + extra + "）。建议转换为 MP4、H.264 视频编码。");
                            releasePlayer();
                        }
                        return true;
                    });
                    player.prepareAsync();
                } else if(n.endsWith(".gif")) {
                    movie=Movie.decodeFile(path);
                    if (movie == null || movie.width() <= 0 || movie.height() <= 0) movie = null;
                    else movieStart=android.os.SystemClock.uptimeMillis();
                } else bitmap=decodeWallpaperBitmap(path);
            } catch(OutOfMemoryError memoryError) {
                if (n.endsWith(".mp4") || n.endsWith(".webm")) reportPlaybackError("加载视频时手机内存不足，请尝试较小的视频文件。");
                releasePlayer();
                releaseVisuals();
            } catch(Exception e){
                if (n.endsWith(".mp4") || n.endsWith(".webm")) reportPlaybackError("视频加载失败：" + (e.getMessage() == null ? "文件格式或媒体数据不受支持" : e.getMessage()));
                releasePlayer();
                releaseVisuals();
            }
        }
        // Decode large still images near the display resolution instead of loading
        // the original full-resolution file into memory.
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
            // Keep up to 2x display resolution for the subtle zoom animation.
            targetW = Math.max(1, targetW * 2);
            targetH = Math.max(1, targetH * 2);

            int sample = 1;
            while (bounds.outWidth / sample > targetW * 2
                    || bounds.outHeight / sample > targetH * 2) {
                sample *= 2;
            }
            while (sample > 0) {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = sample;
                options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                try {
                    Bitmap decoded = BitmapFactory.decodeFile(path, options);
                    if (decoded != null) return decoded;
                } catch (OutOfMemoryError memoryError) {
                    // Retry at a lower resolution rather than crashing the wallpaper service.
                }
                if (sample > (1 << 20)) break;
                sample *= 2;
            }
            return null;
        }

        private void reportPlaybackError(String message) {
            getSharedPreferences("wallpaper", MODE_PRIVATE).edit().putString("last_error", message).apply();
        }
        private void releasePlayer(){
            playerPrepared = false;
            if(player!=null){try{player.setSurface(null);}catch(Exception ignored){}try{if(player.isPlaying())player.stop();}catch(Exception ignored){}try{player.release();}catch(Exception ignored){}player=null;}
        }
        private void drawFrame() {
            if(!visible || player!=null)return;
            SurfaceHolder h=getSurfaceHolder(); Canvas c=null;
            try {
                c=h.lockCanvas();if(c==null)return;
                c.drawColor(Color.BLACK);
                if(movie!=null) {
                    int dur=Math.max(1,movie.duration());int t=(int)((android.os.SystemClock.uptimeMillis()-movieStart)%dur);
                    movie.setTime(t);drawCentered(c,movie.width(),movie.height(),(canvas,x,y)->movie.draw(canvas,x,y));
                } else if(bitmap!=null && !bitmap.isRecycled()) {
                    float p=(float)((Math.sin(android.os.SystemClock.uptimeMillis()/5000.0)+1)/2);
                    float scale=1.02f+p*0.09f;
                    drawBitmap(c,bitmap,scale);
                }
            } catch(Exception ignored){} finally {if(c!=null)try{h.unlockCanvasAndPost(c);}catch(Exception ignored){}}
        }
        private interface DrawContent {void draw(Canvas c,float x,float y);}
        private void drawCentered(Canvas c,int w,int h,DrawContent d) {
            float s=Math.max(c.getWidth()/(float)Math.max(1,w),c.getHeight()/(float)Math.max(1,h));
            c.save();c.translate((c.getWidth()-w*s)/2,(c.getHeight()-h*s)/2);c.scale(s,s);d.draw(c,0,0);c.restore();
        }
        private void drawBitmap(Canvas c,Bitmap b,float scale) {
            float s=Math.max(c.getWidth()/(float)b.getWidth(),c.getHeight()/(float)b.getHeight())*scale;
            float w=b.getWidth()*s,h=b.getHeight()*s;
            float dx=(c.getWidth()-w)/2,dy=(c.getHeight()-h)/2;
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(b,null,new RectF(dx,dy,dx+w,dy+h),p);
        }
    }
}
