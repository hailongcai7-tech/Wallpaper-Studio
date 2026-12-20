# 壁纸工坊（Android）

一个原生 Android 动态壁纸应用工程，包名：`com.hailong.wallpaperstudio`。

## 当前功能
- 从系统文件选择器导入图片、GIF、MP4、WEBM。
- 将媒体保存在应用私有目录。
- 管理本地壁纸文件，支持选择和删除。
- 将图片设置为桌面或锁屏静态壁纸。
- 使用 Android WallpaperService 播放 GIF、视频，或缓慢缩放静态图片。

## 云端构建 APK
仓库已配置 GitHub Actions。向 `main` 或 `fix/**` 分支推送代码后，会自动尝试构建 Debug APK。
在 GitHub 仓库的 **Actions** 页面打开最近一次 **Android APK** 工作流，成功后从 Artifacts 下载 `wallpaper-studio-debug-apk`。

也可以在 Actions 页面手动运行 **Android APK** 工作流。

## 构建环境
- JDK 17
- Android SDK Platform 35
- Android Gradle Plugin 8.7.3
- Gradle 8.9
- 最低 Android 8.0（API 26）

## 注意
当前产物是未签名的 Debug 测试 APK，不是正式发布版。不同 Android 厂商对锁屏动态壁纸支持可能不同；视频播放兼容性取决于设备解码器。必须在实际手机上测试导入、预览、播放、耗电和锁屏表现。
