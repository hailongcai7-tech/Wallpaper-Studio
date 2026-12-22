package com.hailong.wallpaperstudio;

import android.app.Activity;
import android.app.WallpaperManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Movie;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.widget.*;
import java.io.*;
import java.util.*;

public class MainActivity extends Activity {
    private static final int PICK_IMAGES = 41;
    private static final int PICK_MOTION = 42;
    private LinearLayout list;
    private TextView status;
    private File folder;
    private File selected;
    private EditText searchBox;
    private boolean favoritesOnly = false;
    private Set<String> favorites = new HashSet<>();
    private final List<Bitmap> thumbnails = new ArrayList<>();
    private final java.util.concurrent.ExecutorService mediaExecutor = java.util.concurrent.Executors.newSingleThreadExecutor();
    // Thumbnail decoding must not block imports or wallpaper application.
    private final java.util.concurrent.ExecutorService thumbnailExecutor = java.util.concurrent.Executors.newFixedThreadPool(2);
    private volatile int refreshGeneration = 0;
    private final android.os.Handler searchHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable pendingSearch = this::refresh;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        folder = new File(getFilesDir(), "wallpapers");
        if (!folder.exists()) folder.mkdirs();
        favorites = new HashSet<>(getSharedPreferences("wallpaper_library", MODE_PRIVATE).getStringSet("favorites", new HashSet<>()));
        buildUi();
        refresh();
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
        TextView title = text("壁纸工坊", 27, 0xfff4f6fa); title.setTypeface(null, 1);
        root.addView(title);
        TextView sub = text("静态与动态壁纸 · 私人本地壁纸库", 13, 0xff9ba6b6);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2); sp.bottomMargin=dp(20); root.addView(sub,sp);

        Button addImages = button("＋ 添加静态图片（JPG / PNG / WebP / GIF）");
        addImages.setTextColor(0xff151a20);
        addImages.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xffc9f477));
        root.addView(addImages); addImages.setOnClickListener(v -> chooseImages());

        Button addMotion = button("＋ 添加动态壁纸（视频）");
        root.addView(addMotion); addMotion.setOnClickListener(v -> chooseMotion());

        status = text("图片和视频分开导入。添加多张壁纸时，已有内容不会被覆盖。", 12, 0xffaab3c1);
        LinearLayout.LayoutParams st = new LinearLayout.LayoutParams(-1,-2); st.topMargin=dp(15); st.bottomMargin=dp(8); root.addView(status,st);

        searchBox = new EditText(this);
        searchBox.setSingleLine(true);
        searchBox.setTextColor(0xfff2f4f8);
        searchBox.setHintTextColor(0xff8792a2);
        searchBox.setHint("搜索壁纸名称…");
        searchBox.setPadding(dp(12), dp(8), dp(12), dp(8));
        searchBox.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff78869a));
        root.addView(searchBox, new LinearLayout.LayoutParams(-1, -2));
        Button favoritesFilter = button("☆ 只看收藏");
        root.addView(favoritesFilter);
        favoritesFilter.setOnClickListener(v -> {
            favoritesOnly = !favoritesOnly;
            favoritesFilter.setText(favoritesOnly ? "★ 正在查看收藏" : "☆ 只看收藏");
            refresh();
        });
        searchBox.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {
                searchHandler.removeCallbacks(pendingSearch);
                searchHandler.postDelayed(pendingSearch, 250);
            }
            public void afterTextChanged(android.text.Editable e) {}
        });

        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); root.addView(list);

        TextView note = text("静态图片可设置为桌面或锁屏；GIF 和视频可设置为动态壁纸。", 12, 0xff8792a2);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1,-2); np.topMargin=dp(20); root.addView(note,np);
        setContentView(scroll);
    }

    private void chooseImages() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, PICK_IMAGES);
    }

    private void chooseMotion() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("video/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/mp4", "video/webm"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, PICK_MOTION);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if ((requestCode != PICK_IMAGES && requestCode != PICK_MOTION) || resultCode != RESULT_OK || data == null) return;

        final boolean imagePicker = requestCode == PICK_IMAGES;
        List<Uri> selectedUris = new ArrayList<>();
        ClipDataCompat items = new ClipDataCompat(data);
        for (int n = 0; n < items.count(); n++) {
            Uri uri = items.get(n);
            if (uri != null) selectedUris.add(uri);
        }
        if (selectedUris.isEmpty()) {
            status.setText("没有读取到所选文件，请重新选择。");
            return;
        }

        status.setText("正在导入 " + selectedUris.size() + " 个文件，请稍候…");
        refreshGeneration++; // Skip thumbnails queued for the previous list while importing.
        mediaExecutor.execute(() -> {
            int success = 0, failed = 0;
            for (Uri uri : selectedUris) {
                try {
                    if (copyUri(uri, imagePicker)) success++;
                    else failed++;
                } catch (Exception e) {
                    failed++;
                }
            }
            final int imported = success;
            final int rejected = failed;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refresh();
                if (rejected == 0) status.setText("成功导入 " + imported + " 个文件。");
                else status.setText("成功导入 " + imported + " 个，失败 " + rejected + " 个；其余文件已保留。请检查失败文件格式或重新选择。");
            });
        });
    }

    // Normalizes both single-select and multi-select results from Android document providers.
    private static class ClipDataCompat {
        private final Intent data;
        ClipDataCompat(Intent data) { this.data = data; }
        int count() { return data.getClipData() != null ? data.getClipData().getItemCount() : (data.getData() != null ? 1 : 0); }
        Uri get(int index) {
            if (data.getClipData() != null) return data.getClipData().getItemAt(index).getUri();
            return index == 0 ? data.getData() : null;
        }
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch(Exception ignored) {}
        return null;
    }

    private String extensionFor(Uri uri, boolean imagePicker) {
        String name = displayName(uri);
        String namedExtension = null;
        if (name != null && name.lastIndexOf('.') >= 0) {
            String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            if (ext.matches("[a-z0-9]{2,6}")) namedExtension = ext;
        }

        // Some document providers expose a generic or misleading display-name
        // suffix while returning a precise MIME type. Prefer the MIME mapping
        // whenever the suffix is absent or unsupported for the selected picker.
        String mime = getContentResolver().getType(uri);
        String mimeExtension = null;
        if (mime != null) {
            if (mime.equalsIgnoreCase("image/jpeg")) mimeExtension = "jpg";
            else if (mime.equalsIgnoreCase("image/png")) mimeExtension = "png";
            else if (mime.equalsIgnoreCase("image/webp")) mimeExtension = "webp";
            else if (mime.equalsIgnoreCase("image/gif")) mimeExtension = "gif";
            else if (mime.equalsIgnoreCase("video/webm")) mimeExtension = "webm";
            else if (mime.equalsIgnoreCase("video/mp4")) mimeExtension = "mp4";
        }

        boolean namedSupported = imagePicker
                ? ("jpg".equals(namedExtension) || "jpeg".equals(namedExtension)
                    || "png".equals(namedExtension) || "webp".equals(namedExtension)
                    || "gif".equals(namedExtension))
                : ("mp4".equals(namedExtension) || "webm".equals(namedExtension));
        boolean mimeSupported = imagePicker
                ? ("jpg".equals(mimeExtension) || "png".equals(mimeExtension)
                    || "webp".equals(mimeExtension) || "gif".equals(mimeExtension))
                : ("mp4".equals(mimeExtension) || "webm".equals(mimeExtension));

        if (namedSupported) return namedExtension;
        if (mimeSupported) return mimeExtension;
        return namedExtension != null ? namedExtension : (imagePicker ? "jpg" : "mp4");
    }

    private boolean copyUri(Uri uri, boolean imagePicker) throws Exception {
        String ext = extensionFor(uri, imagePicker);
        if (imagePicker && !(ext.equals("jpg") || ext.equals("jpeg") || ext.equals("png") || ext.equals("webp") || ext.equals("gif"))) {
            throw new IOException("不支持的图片格式");
        }
        if (!imagePicker && !(ext.equals("mp4") || ext.equals("webm"))) {
            throw new IOException("请选择 MP4 或 WebM 视频");
        }
        String originalName = displayName(uri);
        String baseName = originalName == null ? "wallpaper" : originalName;
        int dot = baseName.lastIndexOf('.');
        if (dot > 0) baseName = baseName.substring(0, dot);
        baseName = baseName.replaceAll("[^\\p{L}\\p{N}._ -]", "_").trim();
        baseName = baseName.replaceAll("[. ]+$", "");
        if (baseName.isEmpty()) baseName = "wallpaper";
        if (baseName.length() > 64) baseName = baseName.substring(0, 64);
        File out = new File(folder, baseName + "_" + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0,8) + "." + ext);
        File temp = new File(folder, out.getName() + ".part");
        try (InputStream in=getContentResolver().openInputStream(uri); OutputStream os=new FileOutputStream(temp)) {
            if (in == null) throw new IOException("无法读取所选文件");
            byte[] buf=new byte[16384]; int n;
            while((n=in.read(buf))!=-1) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("导入已取消");
                os.write(buf,0,n);
            }
            os.flush();
        } catch(Exception e) { temp.delete(); throw e; }
        if (temp.length() <= 0) { temp.delete(); throw new IOException("所选文件为空，无法导入"); }
        try {
            validateImportedMedia(temp, imagePicker);
        } catch (Exception invalidMedia) {
            temp.delete();
            if (invalidMedia instanceof IOException) throw (IOException) invalidMedia;
            throw new IOException("文件内容无法识别，请确认它是有效的图片或视频");
        }
        if (!temp.renameTo(out)) { temp.delete(); throw new IOException("保存文件失败"); }
        return true;
    }

    // Check the actual media contents, not just the filename extension, before
    // adding a file to the library. This prevents corrupt or mismatched files
    // from appearing as successfully imported wallpapers.
    private void validateImportedMedia(File file, boolean imagePicker) throws IOException {
        if (imagePicker) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                throw new IOException("图片文件损坏或格式不受支持");

            // Bounds-only decoding verifies the header but can still accept a
            // truncated/corrupt image. Decode a small sampled frame as well so
            // obviously unreadable files are rejected before entering the library.
            int sample = 1;
            while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            Bitmap check = null;
            try {
                check = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                if (check == null)
                    throw new IOException("图片文件不完整或无法解码");
            } catch (OutOfMemoryError memoryError) {
                throw new IOException("图片过大或手机内存不足，无法验证");
            } finally {
                if (check != null && !check.isRecycled()) check.recycle();
            }
            return;
        }

        android.media.MediaMetadataRetriever retriever = new android.media.MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String duration = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (duration == null || Long.parseLong(duration) <= 0)
                throw new IOException("视频文件损坏或无法读取");
        } catch (NumberFormatException e) {
            throw new IOException("无法读取视频时长");
        } catch (RuntimeException e) {
            throw new IOException("视频文件损坏或格式不受支持");
        } finally {
            try { retriever.release(); } catch (RuntimeException ignored) {}
        }
    }

    @Override protected void onResume() {
        super.onResume();
        String liveError = getSharedPreferences("wallpaper", MODE_PRIVATE).getString("last_error", null);
        if (liveError != null && !liveError.isEmpty()) {
            status.setText("动态壁纸播放失败：" + liveError);
            getSharedPreferences("wallpaper", MODE_PRIVATE).edit().remove("last_error").apply();
        }
    }

    @Override protected void onDestroy() {
        searchHandler.removeCallbacks(pendingSearch);
        refreshGeneration++;
        mediaExecutor.shutdownNow();
        thumbnailExecutor.shutdownNow();
        releaseThumbnails();
        super.onDestroy();
    }

    private void releaseThumbnails() {
        for (Bitmap old : thumbnails) if (old != null && !old.isRecycled()) old.recycle();
        thumbnails.clear();
    }

    private Bitmap makeThumbnail(File file) {
        String n=file.getName().toLowerCase(Locale.ROOT);
        try {
            if(n.endsWith(".mp4") || n.endsWith(".webm")) {
                android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
                try {
                    r.setDataSource(file.getAbsolutePath());
                    if (android.os.Build.VERSION.SDK_INT >= 27)
                        return r.getScaledFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240);
                    return scaleThumbnail(r.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC));
                } finally { r.release(); }
            }
            if(n.endsWith(".gif")) return decodeGifBitmap(file, 240);
            BitmapFactory.Options bounds=new BitmapFactory.Options(); bounds.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(file.getAbsolutePath(),bounds);
            if(bounds.outWidth<=0 || bounds.outHeight<=0) return null;
            int sample=1; while(bounds.outWidth/sample>240 || bounds.outHeight/sample>240) sample*=2;
            BitmapFactory.Options opts=new BitmapFactory.Options(); opts.inSampleSize=sample;
            return BitmapFactory.decodeFile(file.getAbsolutePath(),opts);
        } catch(OutOfMemoryError memoryError) {
            return null;
        } catch(Exception ignored) { return null; }
    }

    private Bitmap scaleThumbnail(Bitmap source) {
        if(source==null) return null;
        int max=Math.max(source.getWidth(),source.getHeight()); if(max<=240) return source;
        float s=240f/max;
        Bitmap scaled=Bitmap.createScaledBitmap(source,Math.max(1,Math.round(source.getWidth()*s)),Math.max(1,Math.round(source.getHeight()*s)),true);
        if(scaled!=source) source.recycle(); return scaled;
    }

    private boolean isVideo(File f) {
        String n=f.getName().toLowerCase(Locale.ROOT); return n.endsWith(".mp4") || n.endsWith(".webm");
    }
    private boolean isGif(File f) { return f.getName().toLowerCase(Locale.ROOT).endsWith(".gif"); }
    private String mediaType(File f) { return isVideo(f) ? "视频动态壁纸" : (isGif(f) ? "GIF 动图" : "静态图片"); }
    private String formatSize(long bytes) {
        if(bytes < 1024) return bytes+" B";
        if(bytes < 1024*1024) return String.format(Locale.ROOT,"%.0f KB",bytes/1024.0);
        return String.format(Locale.ROOT,"%.1f MB",bytes/(1024.0*1024.0));
    }

    private void refresh() {
        final int generation = ++refreshGeneration;
        list.removeAllViews();
        releaseThumbnails();
        File[] files=folder.listFiles((dir,name)->!name.endsWith(".part"));
        if(files==null || files.length==0) {
            TextView empty=text("壁纸库还是空的\n点击上方按钮添加图片或视频。",15,0xffdce2eb);
            empty.setGravity(Gravity.CENTER); empty.setPadding(0,dp(38),0,dp(38)); list.addView(empty); selected=null; return;
        }
        Arrays.sort(files,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        String query = searchBox == null ? "" : searchBox.getText().toString().trim().toLowerCase(Locale.ROOT);
        int total = files.length;
        List<File> visibleFiles = new ArrayList<>();
        for (File f : files) {
            boolean favorite = favorites.contains(f.getAbsolutePath());
            String searchable = (f.getName() + " " + mediaType(f)).toLowerCase(Locale.ROOT);
            if (favoritesOnly && !favorite) continue;
            if (!query.isEmpty() && !searchable.contains(query)) continue;
            visibleFiles.add(f);
        }
        if (selected == null || !visibleFiles.contains(selected)) {
            selected = visibleFiles.isEmpty() ? null : visibleFiles.get(0);
        }
        int shown = visibleFiles.size();
        for(File f:visibleFiles) {
            boolean favorite = favorites.contains(f.getAbsolutePath());
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10),dp(8),dp(8),dp(8)); row.setBackgroundColor(f.equals(selected)?0xff293342:0xff1b202b);
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2); rp.bottomMargin=dp(7); list.addView(row,rp);
            ImageView thumb=new ImageView(this); thumb.setScaleType(ImageView.ScaleType.CENTER_CROP); thumb.setBackgroundColor(0xff303846);
            // Keep a clear media-type marker visible even when a video frame cannot be decoded.
            TextView typeBadge=text(isVideo(f) ? "▶ 视频" : (isGif(f) ? "GIF 动图" : "图片"),10,0xffffffff);
            typeBadge.setGravity(Gravity.CENTER); typeBadge.setBackgroundColor(0xaa17202b);
            // Decode thumbnails away from the UI thread so large photos, GIFs,
            // and video frames do not freeze scrolling or block the first screen.
            thumbnailExecutor.execute(() -> {
                if (generation != refreshGeneration) return;
                Bitmap preview = makeThumbnail(f);
                if (preview == null) return;
                runOnUiThread(() -> {
                    if (generation != refreshGeneration || isFinishing() || isDestroyed()) {
                        if (!preview.isRecycled()) preview.recycle();
                        return;
                    }
                    thumb.setImageBitmap(preview);
                    thumbnails.add(preview);
                });
            });
            FrameLayout thumbFrame=new FrameLayout(this);
            thumbFrame.addView(thumb,new FrameLayout.LayoutParams(-1,-1));
            FrameLayout.LayoutParams badgeParams=new FrameLayout.LayoutParams(-1,dp(20),Gravity.BOTTOM);
            thumbFrame.addView(typeBadge,badgeParams);
            LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(dp(58),dp(58)); tp.rightMargin=dp(11); row.addView(thumbFrame,tp);
            LinearLayout details=new LinearLayout(this); details.setOrientation(LinearLayout.VERTICAL); details.setGravity(Gravity.CENTER_VERTICAL);
            TextView name=text(f.getName(),13,0xfff2f4f8); name.setMaxLines(2); details.addView(name);
            TextView meta=text(mediaType(f)+" · "+formatSize(f.length()),11,0xff9ba6b6);
            LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(-1,-2); mp.topMargin=dp(4); details.addView(meta,mp);
            row.addView(details,new LinearLayout.LayoutParams(0,-2,1));
            Button favoriteButton=button(favorite ? "★" : "☆"); row.addView(favoriteButton);
            favoriteButton.setOnClickListener(v -> {
                if (favorites.contains(f.getAbsolutePath())) favorites.remove(f.getAbsolutePath());
                else favorites.add(f.getAbsolutePath());
                getSharedPreferences("wallpaper_library", MODE_PRIVATE).edit().putStringSet("favorites", new HashSet<>(favorites)).apply();
                refresh();
            });
            Button pick=button(f.equals(selected)?"已选择":"选择"); row.addView(pick);
            pick.setOnClickListener(v->{selected=f;refresh();});
            Button del=button("删除"); row.addView(del);
            del.setOnClickListener(v->new AlertDialog.Builder(this).setMessage("删除这张壁纸？").setNegativeButton("取消",null).setPositiveButton("删除",(d,w)->{
                String configuredLivePath = getSharedPreferences("wallpaper", MODE_PRIVATE).getString("path", null);
                if (f.getAbsolutePath().equals(configuredLivePath) && isStudioLiveWallpaperActive()) {
                    status.setText("这张壁纸当前正在作为动态壁纸使用，暂时不能删除。请先更换壁纸，再删除它。");
                    return;
                }
                if(f.delete()){
                    favorites.remove(f.getAbsolutePath());
                    getSharedPreferences("wallpaper_library", MODE_PRIVATE).edit().putStringSet("favorites", new HashSet<>(favorites)).apply();
                    if(f.equals(selected))selected=null;
                    refresh();
                } else status.setText("删除失败，请稍后重试。");
            }).show());
        }
        if (shown == 0) {
            TextView empty = text(favoritesOnly ? "还没有收藏的壁纸。" : "没有找到匹配的壁纸。", 14, 0xffc5ceda);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(24), 0, dp(24));
            list.addView(empty);
        }
        TextView count = text("显示 " + shown + " / " + total + " 张壁纸", 11, 0xff8792a2);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = dp(6); cp.bottomMargin = dp(8); list.addView(count, cp);
        if (selected != null) addActions();
    }

    // The stored path can remain after the user cancels the system preview or
    // switches to a static wallpaper. Only block deletion while our service is active.
    private boolean isStudioLiveWallpaperActive() {
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            try {
                android.app.WallpaperInfo info = WallpaperManager.getInstance(this).getWallpaperInfo();
                return info != null && new ComponentName(this, StudioWallpaperService.class).equals(info.getComponent());
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        // On older Android versions, retain the conservative protection.
        return true;
    }

    private void addActions() {
        LinearLayout actions=new LinearLayout(this); actions.setOrientation(LinearLayout.VERTICAL);
        Button stat=button("设置为静态壁纸（桌面 / 锁屏）");
        Button live=button("设置为动态壁纸");
        actions.addView(stat); actions.addView(live); list.addView(actions);
        stat.setOnClickListener(v->setStatic()); live.setOnClickListener(v->setLive());
    }

    private void setStatic() {
        if(selected==null){status.setText("请先导入并选择壁纸。");return;}
        if(isVideo(selected)){status.setText("当前选择的是视频，请选择 JPG、PNG、WebP 或 GIF 图片设置静态壁纸。");return;}
        final File target = selected;
        new AlertDialog.Builder(this).setTitle("设置静态壁纸").setMessage("选择应用位置")
            .setNegativeButton("取消", null)
            .setPositiveButton("桌面",(d,w)->applyStaticWallpaper(target,WallpaperManager.FLAG_SYSTEM))
            .setNeutralButton("锁屏",(d,w)->applyStaticWallpaper(target,WallpaperManager.FLAG_LOCK))
            .show();
    }

    // Decode and apply large images away from the UI thread.
    private void applyStaticWallpaper(File file, int flag) {
        status.setText("正在处理图片并设置壁纸，请稍候…");
        mediaExecutor.execute(() -> {
            Bitmap bitmap = null;
            String result;
            try {
                bitmap = isGif(file) ? decodeGifFirstFrame(file) : decodeStaticImage(file);
                if (bitmap == null) throw new IOException("图片解码失败，请尝试其他图片格式");
                if (Thread.currentThread().isInterrupted()) throw new IOException("设置已取消");
                WallpaperManager.getInstance(this).setBitmap(bitmap, null, true, flag);
                result = "静态壁纸设置成功。";
            } catch (OutOfMemoryError memoryError) {
                // WallpaperManager may allocate additional buffers while applying
                // an otherwise successfully decoded bitmap. Report this gracefully
                // instead of allowing a low-memory device to crash the activity.
                result = "设置失败：手机内存不足，请换一张分辨率较低的图片后重试。";
            } catch (Exception e) {
                result = "设置失败：" + e.getMessage();
            } finally {
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            }
            final String message = result;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) status.setText(message);
            });
        });
    }

    // Decode large still images with progressively stronger sampling if memory is tight.
    private Bitmap decodeStaticImage(File file) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
            throw new IOException("无法识别图片，请尝试 JPG 或 PNG 格式");

        // Decode close to the phone's actual display size. Very large source
        // photos do not need to be fully expanded before WallpaperManager scales
        // them for the screen; limiting the bitmap also reduces apply-time memory
        // pressure and can shorten the visible transition on slower devices.
        android.util.DisplayMetrics display = getResources().getDisplayMetrics();
        int targetW = Math.min(4096, Math.max(1, display.widthPixels * 2));
        int targetH = Math.min(4096, Math.max(1, display.heightPixels * 2));
        int sample = 1;
        while (bounds.outWidth / sample > targetW || bounds.outHeight / sample > targetH) sample *= 2;
        while (sample > 0) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            try {
                Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                if (decoded != null) return decoded;
            } catch (OutOfMemoryError memoryError) {
                // Retry below with a smaller decoded image instead of crashing the activity.
            }
            if (sample >= 1 << 20) break;
            sample *= 2;
        }
        throw new IOException("图片过大或手机内存不足，无法解码");
    }

    // Decode only the first GIF frame. ImageDecoder can sample before allocation
    // on Android 9+, avoiding a full-resolution intermediate bitmap.
    private Bitmap decodeGifBitmap(File file, int maxDimension) throws IOException {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.graphics.ImageDecoder.Source source = android.graphics.ImageDecoder.createSource(file);
                return android.graphics.ImageDecoder.decodeBitmap(source, (decoder, info, sourceInfo) -> {
                    android.util.Size size = info.getSize();
                    int sample = 1;
                    while (size.getWidth() / sample > maxDimension
                            || size.getHeight() / sample > maxDimension) sample *= 2;
                    decoder.setTargetSampleSize(sample);
                    decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                });
            }

            // Android 8.x fallback. Movie has no sampled decode API, so only the
            // final bitmap is scaled here; newer Android versions use ImageDecoder.
            try (InputStream in = new FileInputStream(file)) {
                Movie movie = Movie.decodeStream(in);
                if (movie == null || movie.width() <= 0 || movie.height() <= 0)
                    throw new IOException("无法读取 GIF");
                float scale = Math.min(1f, (float) maxDimension / Math.max(movie.width(), movie.height()));
                int width = Math.max(1, Math.round(movie.width() * scale));
                int height = Math.max(1, Math.round(movie.height() * scale));
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
                canvas.scale(scale, scale);
                movie.setTime(0);
                movie.draw(canvas, 0, 0);
                return bitmap;
            }
        } catch (OutOfMemoryError memoryError) {
            throw new IOException("GIF 图片过大或手机内存不足，无法解码");
        }
    }

    private Bitmap decodeGifFirstFrame(File file) throws IOException {
        return decodeGifBitmap(file, 4096);
    }

    private void setLive() {
        if(selected==null){status.setText("请先选择一张壁纸。");return;}
        final File target = selected;
        if (!target.exists() || !target.isFile()) { status.setText("所选文件不存在，请重新导入。"); return; }
        String kind = isVideo(target) ? "视频动态壁纸" : (isGif(target) ? "GIF 动态壁纸" : "图片动态壁纸");
        new AlertDialog.Builder(this)
            .setTitle("确认设置动态壁纸")
            .setMessage("即将设置：\n" + target.getName() + "\n类型：" + kind + "\n大小：" + formatSize(target.length()) + "\n\n下一步会打开 Android 系统预览页面，请在系统页面点击“设置壁纸”。")
            .setNegativeButton("取消", null)
            .setPositiveButton("打开预览", (dialog, which) -> {
                getSharedPreferences("wallpaper",MODE_PRIVATE).edit()
                    .putString("path",target.getAbsolutePath()).remove("last_error").apply();
                Intent i=new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
                i.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,new ComponentName(this,StudioWallpaperService.class));
                try { startActivity(i); } catch(Exception e) { status.setText("无法打开系统动态壁纸预览："+e.getMessage()); }
            }).show();
    }
}
