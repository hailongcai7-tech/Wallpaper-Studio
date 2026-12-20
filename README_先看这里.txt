壁纸工坊 Android 原生工程（开发预览版）
======================================

工程包：WallpaperStudioAndroid
应用包名：com.hailong.wallpaperstudio
最低 Android：8.0（API 26）
compileSdk / targetSdk：35

当前包含：
- 原生 Android 启动器应用和独立图标入口
- 使用系统文件选择器导入图片、GIF、MP4、WEBM
- 应用私有目录保存导入文件
- 本地壁纸列表、选择和删除
- 静态图片设置到桌面或锁屏
- 原生 WallpaperService 动态壁纸服务
- GIF 循环、视频循环播放（静音）、静态图片缓慢缩放效果
- 通过 Android 系统动态壁纸预览页确认设置

重要说明：
这是 Android Studio 工程源码，不是已经编译签名、经过真机验收的 APK。
当前交付环境没有 Android SDK / Gradle，因此不能在这里完成 APK 构建和真机测试。
请用 Android Studio 打开本目录，等待 Gradle Sync，安装 Android SDK 35 后运行或 Build > Build APK(s)。
生成 APK 后应先在你的手机上测试导入、静态设置、动态预览、视频兼容性和耗电表现。

技术限制与后续工作：
- 不同厂商对锁屏动态壁纸支持不同；Android 系统可能只允许动态壁纸设置为桌面。
- 视频编码兼容性取决于设备解码器；建议先使用 H.264 MP4。
- 当前为第一版原生工程，尚未包含云端壁纸市场、AI 生成、定时轮换、分类标签、备份导出和完整的媒体缩略图管理。
- 真机验收前不要将其视为成熟正式版。
