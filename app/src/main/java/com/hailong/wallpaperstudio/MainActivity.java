package com.hailong.wallpaperstudio;

import android.app.Activity;
import android.app.WallpaperManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ComponentName;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Movie;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int PICK_MEDIA = 41;
    private LinearLayout list;
    private TextView status;
    private File folder;
    private File selected;
    private final ExecutorService thumbnailExecutor = Executors.newFixedThreadPool(2);
    private final ExecutorService mediaExecutor = Executors.newSingleThreadExecutor();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        folder = new File(getFilesDir(), "wallpapers");
        if (!folder.exists()) folder.mkdirs();
        buildUi();
        refresh();
    }

    @Override protected void onDestroy() {
        thumbnailExecutor.shutdownNow();
        mediaExecutor.shutdownNow();
        super.onDestroy();
    }

    private int dp(float v) { return (int)(v * getResources().getDisplayMetrics().density + .5f); }
    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); return t;
    }
    private Button button(String s) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); return b;
    }
    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(22), dp(18), dp(24)); root.setBackgroundColor(0xff10131a);
        scroll.addView(root);
        TextView title = text("壁纸工坊", 27, 0xfff4f6fa); title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);
        TextView sub = text("静态与动态壁纸 · 私人本地壁纸库", 13, 0xff9ba6b6);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2); sp.bottomMargin=dp(20); root.addView(sub,sp);

        Button add = button("＋ 导入图片 / GIF / 视频");
        add.setTextColor(0xff151a20); add.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xffc9f477));
        root.addView(add); add.setOnClickListener(v -> chooseMedia());

        status = text("选择一张壁纸，然后设置为桌面或动态壁纸。", 12, 0xffaab3c1);
        LinearLayout.LayoutParams st = new LinearLayout.LayoutParams(-1,-2); st.topMargin=dp(15); st.bottomMargin=dp(8); root.addView(status,st);

        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); root.addView(list);

        TextView note = text("提示：静态壁纸可设置到桌面/锁屏；GIF 和视频可作为动态壁纸播放。动态壁纸由 Android 系统预览并确认。", 12, 0xff8792a2);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1,-2); np.topMargin=dp(20); root.addView(note,np);
        setContentView(scroll);
    }

    private void chooseMedia() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*","video/mp4","video/webm"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, PICK_MEDIA);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_MEDIA || resultCode != RESULT_OK || data == null) return;

        ArrayList<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int n = 0; n < data.getClipData().getItemCount(); n++) {
                uris.add(data.getClipData().getItemAt(n).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;

        status.setText("正在导入，请稍候…");
        mediaExecutor.execute(() -> {
            int imported = 0;
            StringBuilder errors = new StringBuilder();
            for (Uri uri : uris) {
                try {
                    copyUri(uri);
                    imported++;
                } catch (Exception e) {
                    if (errors.length() > 0) errors.append("；");
                    errors.append(e.getMessage() == null ? "文件读取失败" : e.getMessage());
                }
            }
            final int importedCount = imported;
            final String errorText = errors.toString();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refresh();
                if (errorText.isEmpty()) {
                    status.setText("成功导入 " + importedCount + " 个文件，已保存在本机。");
                } else {
                    status.setText("成功导入 " + importedCount + " 个文件；部分文件失败：" + errorText);
                }
            });
        });
    }

    private void copyUri(Uri uri) throws Exception {
        String mime = getContentResolver().getType(uri);
        String sourceName = null;
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                sourceName = cursor.getString(0);
            }
        }

        String ext = "";
        if (sourceName != null) {
            int dot = sourceName.lastIndexOf('.');
            if (dot >= 0 && dot < sourceName.length() - 1) {
                ext = sourceName.substring(dot + 1).toLowerCase(Locale.ROOT);
            }
        }

        String normalizedMime = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        if ("image/gif".equals(normalizedMime)) {
            ext = "gif";
        } else if ("video/mp4".equals(normalizedMime)) {
            ext = "mp4";
        } else if ("video/webm".equals(normalizedMime)) {
            ext = "webm";
        } else if (normalizedMime.startsWith("video/")) {
            throw new IOException("暂不支持此视频格式，请选择 MP4 或 WebM");
        } else if (normalizedMime.startsWith("image/")) {
            if (!normalizedMime.equals("image/jpeg") && !normalizedMime.equals("image/png")
                    && !normalizedMime.equals("image/webp") && !normalizedMime.equals("image/bmp")
                    && !normalizedMime.equals("image/heic") && !normalizedMime.equals("image/heif")) {
                throw new IOException("暂不支持此图片格式，请选择 JPG、PNG、WebP 或 GIF");
            }
            if (normalizedMime.equals("image/jpeg")) ext = "jpg";
            else if (normalizedMime.equals("image/png")) ext = "png";
            else if (normalizedMime.equals("image/webp")) ext = "webp";
            else if (normalizedMime.equals("image/bmp")) ext = "bmp";
            else if (normalizedMime.equals("image/heic")) ext = "heic";
            else if (normalizedMime.equals("image/heif")) ext = "heif";
        } else if (!ext.matches("(?i)jpe?g|png|webp|bmp|heic|heif|gif|mp4|webm")) {
            throw new IOException("无法识别的媒体格式，请选择图片、GIF、MP4 或 WebM");
        }

        if (ext.isEmpty() || !ext.matches("(?i)jpe?g|png|webp|bmp|heic|heif|gif|mp4|webm")) {
            throw new IOException("不支持的文件扩展名");
        }

        String fileName = "wallpaper_" + System.currentTimeMillis() + "_"
                + UUID.randomUUID().toString().substring(0, 5) + "." + ext;
        File out = new File(folder, fileName);
        File temp = new File(folder, fileName + ".part");
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(temp)) {
            if (in == null) throw new IOException("无法读取所选文件");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (count > 0) os.write(buffer, 0, count);
            }
            os.flush();
        } catch (Exception e) {
            temp.delete();
            throw e;
        }
        if (!temp.isFile() || temp.length() == 0) {
            temp.delete();
            throw new IOException("所选文件为空，未能导入");
        }
        if (!temp.renameTo(out)) {
            temp.delete();
            throw new IOException("无法保存导入文件");
        }
    }

        private Bitmap makeThumbnail(File file) {
        String n=file.getName().toLowerCase(Locale.ROOT);
        try {
            if(n.endsWith(".mp4") || n.endsWith(".webm")) {
                android.media.MediaMetadataRetriever retriever = new android.media.MediaMetadataRetriever();
                try {
                    retriever.setDataSource(file.getAbsolutePath());
                    Bitmap frame;
                    if (android.os.Build.VERSION.SDK_INT >= 27) {
                        frame = retriever.getScaledFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240);
                    } else {
                        frame = retriever.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                        frame = scaleThumbnail(frame);
                    }
                    return frame;
                } finally { retriever.release(); }
            }
            if(n.endsWith(".gif")) {
                try(InputStream in=new FileInputStream(file)) {
                    Movie movie=Movie.decodeStream(in);
                    if(movie==null) return null;
                    int w=Math.max(1,Math.min(240,movie.width()));
                    float scale=w/(float)Math.max(1,movie.width());
                    int h=Math.max(1,Math.round(movie.height()*scale));
                    Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                    movie.setTime(0);
                    android.graphics.Canvas canvas=new android.graphics.Canvas(b);
                    canvas.scale(scale,scale);
                    movie.draw(canvas,0,0);
                    return b;
                }
            }
            BitmapFactory.Options bounds=new BitmapFactory.Options();
            bounds.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(file.getAbsolutePath(),bounds);
            int sample=1;
            while(bounds.outWidth/sample>240 || bounds.outHeight/sample>240) sample*=2;
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inSampleSize=sample;
            return BitmapFactory.decodeFile(file.getAbsolutePath(),options);
        } catch(Exception ignored) { return null; }
    }

    private Bitmap scaleThumbnail(Bitmap source) {
        if(source==null) return null;
        int max=Math.max(source.getWidth(),source.getHeight());
        if(max<=240) return source;
        float scale=240f/max;
        Bitmap scaled=Bitmap.createScaledBitmap(source,Math.max(1,Math.round(source.getWidth()*scale)),Math.max(1,Math.round(source.getHeight()*scale)),true);
        if(scaled!=source) source.recycle();
        return scaled;
    }

    private String mediaType(File file) {
        String n=file.getName().toLowerCase(Locale.ROOT);
        if(n.endsWith(".gif")) return "GIF 动图";
        if(n.endsWith(".mp4") || n.endsWith(".webm")) return "视频动态壁纸";
        return "静态图片";
    }

    private String formatSize(long bytes) {
        if(bytes < 1024) return bytes+" B";
        if(bytes < 1024*1024) return String.format(Locale.ROOT,"%.0f KB",bytes/1024.0);
        return String.format(Locale.ROOT,"%.1f MB",bytes/(1024.0*1024.0));
    }

    private void refresh() {
        list.removeAllViews();
        File[] files=folder.listFiles();
        if(files==null || files.length==0) {
            TextView empty=text("壁纸库还是空的\n点击上方按钮添加自己的图片或视频。",15,0xffdce2eb);
            empty.setGravity(Gravity.CENTER); empty.setPadding(0,dp(38),0,dp(38)); list.addView(empty); selected=null; return;
        }
        Arrays.sort(files,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        if (selected != null && !selected.exists()) selected = null;
        if (selected == null) selected = files[0];
        for(File f:files) {
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10),dp(8),dp(8),dp(8)); row.setBackgroundColor(f.equals(selected)?0xff293342:0xff1b202b);
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2); rp.bottomMargin=dp(7); list.addView(row,rp);
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackgroundColor(0xff303846);
            thumb.setTag(f.getAbsolutePath());
            thumbnailExecutor.execute(() -> {
                Bitmap preview = makeThumbnail(f);
                runOnUiThread(() -> {
                    if (preview == null) return;
                    if (!isFinishing() && !isDestroyed() && thumb.isAttachedToWindow()
                            && f.exists() && f.getAbsolutePath().equals(thumb.getTag())) {
                        thumb.setImageBitmap(preview);
                    } else {
                        preview.recycle();
                    }
                });
            });
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(58), dp(58));
            tp.rightMargin = dp(11);
            row.addView(thumb, tp);

            LinearLayout details = new LinearLayout(this);
            details.setOrientation(LinearLayout.VERTICAL);
            details.setGravity(Gravity.CENTER_VERTICAL);
            TextView name=text(f.getName(),13,0xfff2f4f8); name.setMaxLines(2);
            details.addView(name);
            TextView meta=text(mediaType(f)+" · "+formatSize(f.length()),11,0xff9ba6b6);
            LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(-1,-2); mp.topMargin=dp(4);
            details.addView(meta,mp);
            row.addView(details,new LinearLayout.LayoutParams(0,-2,1));
            Button pick=button(f.equals(selected)?"已选择":"选择");
            row.addView(pick); pick.setOnClickListener(v->{selected=f;refresh();});
            Button del=button("删除"); row.addView(del);
            del.setOnClickListener(v->new AlertDialog.Builder(this).setMessage("删除这张壁纸？").setNegativeButton("取消",null).setPositiveButton("删除",(d,w)->{if(f.delete()){if(f.equals(selected))selected=null;refresh();}else status.setText("删除失败，请稍后重试。");}).show());
        }
        addActions();
    }

    private void addActions() {
        LinearLayout actions=new LinearLayout(this); actions.setOrientation(LinearLayout.VERTICAL);
        Button stat=button("设置为静态壁纸（桌面 / 锁屏）");
        Button live=button("设置为动态壁纸");
        actions.addView(stat); actions.addView(live); list.addView(actions);
        stat.setOnClickListener(v->setStatic());
        live.setOnClickListener(v->setLive());
    }

    private int staticDecodeTarget() {
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        return Math.max(1024, Math.max(metrics.widthPixels, metrics.heightPixels) * 2);
    }

    private Bitmap decodeStaticImage(File file) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int target = staticDecodeTarget();
        int sample = 1;
        while (Math.max(bounds.outWidth / sample, bounds.outHeight / sample) > target
                && sample < (1 << 29)) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    private Bitmap decodeGifFirstFrame(File file) throws IOException {
        Movie movie;
        try (InputStream in = new FileInputStream(file)) {
            movie = Movie.decodeStream(in);
        }
        if (movie == null || movie.width() <= 0 || movie.height() <= 0) return null;

        int target = staticDecodeTarget();
        float scale = Math.min(1f, target / (float) Math.max(movie.width(), movie.height()));
        int width = Math.max(1, Math.round(movie.width() * scale));
        int height = Math.max(1, Math.round(movie.height() * scale));
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
        canvas.scale(scale, scale);
        movie.setTime(0);
        movie.draw(canvas, 0, 0);
        return bitmap;
    }

    private void setStatic() {
        if (selected == null) {
            status.setText("请先导入并选择壁纸。");
            return;
        }
        final File targetFile = selected;
        status.setText("正在准备静态壁纸…");
        Thread worker = new Thread(() -> {
            Bitmap bitmap = null;
            String error = null;
            try {
                String name = targetFile.getName().toLowerCase(Locale.ROOT);
                bitmap = name.endsWith(".gif")
                        ? decodeGifFirstFrame(targetFile)
                        : decodeStaticImage(targetFile);
                if (bitmap == null) throw new IOException("此文件无法解码为静态图片");
            } catch (Exception e) {
                error = e.getMessage() == null ? "图片读取失败" : e.getMessage();
            }
            final Bitmap decoded = bitmap;
            final String failure = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (decoded != null && !decoded.isRecycled()) decoded.recycle();
                    return;
                }
                if (failure != null) {
                    status.setText("设置失败：" + failure);
                    return;
                }
                AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("设置静态壁纸")
                    .setMessage("选择应用位置")
                    .setNegativeButton("取消", (d, w) -> {
                        if (!decoded.isRecycled()) decoded.recycle();
                    })
                    .setPositiveButton("桌面", (d, w) -> applyBitmap(decoded, WallpaperManager.FLAG_SYSTEM))
                    .setNeutralButton("锁屏", (d, w) -> applyBitmap(decoded, WallpaperManager.FLAG_LOCK))
                    .create();
                dialog.setOnCancelListener(d -> {
                    if (!decoded.isRecycled()) decoded.recycle();
                });
                dialog.show();
            });
        }, "wallpaper-decode");
        worker.start();
    }

    private void applyBitmap(Bitmap bitmap, int flag) {
        status.setText("正在应用壁纸…");
        Thread worker = new Thread(() -> {
            String error = null;
            try {
                WallpaperManager.getInstance(this).setBitmap(bitmap, null, true, flag);
            } catch (Exception e) {
                error = e.getMessage() == null ? "系统未能应用壁纸" : e.getMessage();
            } finally {
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            }
            final String failure = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                status.setText(failure == null ? "已提交系统壁纸设置。" : "设置失败：" + failure);
            });
        }, "wallpaper-apply");
        worker.start();
    }

    private void setLive() {
        if(selected==null){status.setText("请先选择一张壁纸。");return;}
        getSharedPreferences("wallpaper",MODE_PRIVATE).edit().putString("path",selected.getAbsolutePath()).apply();
        Intent i=new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
        i.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,new ComponentName(this,StudioWallpaperService.class));
        try { startActivity(i); } catch(Exception e) { status.setText("无法打开系统动态壁纸预览："+e.getMessage()); }
    }
}
