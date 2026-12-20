# NeoMusic for Android

基于 [Fab1e2000/NeoMusic](https://github.com/Fab1e2000/NeoMusic/tree/8e3dcd5fa52e6c3f318a99d4ecf8e4379337c7e8) 的独立 Android 移植版，版本 0.1.2。支持 Android 8.0（API 26）及更高版本。采用 Kotlin、Jetpack Compose 和 Media3，使用 Android 系统文件选择器、媒体会话和桌面小组件。无需 iOS 工程或自建服务器。

## 上手

1. 在 Android 手机上打开已签名的 APK，按系统提示安装。若系统要求授权，仅为打开该 APK 的应用允许本次安装。请先确认下载来源和校验值。
2. 打开「资料库 → 导入本地音乐」，选择音频文件或文件夹。建议将歌曲与同名的 `.lrc` 放在同一文件夹，如 `夏日.mp3` 和 `夏日.lrc`。选择文件夹会扫描子目录，同时读取内嵌封面或 `cover.jpg`、`folder.png` 等图片。单首歌曲也可以在「··· → 导入 LRC 歌词」单独绑定歌词。
3. 轻点歌曲播放。点底部迷你播放器打开全屏，点封面显示歌词，横屏切换双栏。点歌词可跳到对应时间。右下角可以查看队列、跳转或移除歌曲。支持随机、顺序、单曲和列表循环。
4. 在「搜索」输入歌名、艺人或专辑名，可以同时查看本地和在线歌曲。点击「··· → 添加到歌单」，将不同来源的歌曲放进同一张本机歌单。星标、播放历史和歌单保存在本机。
5. 轻点主页右上角头像，在网易云音乐官网完成登录，点「完成」刷新推荐和账号歌单。网站可能需要缩放或扫码。未登录也可以浏览公开内容。可播放范围取决于服务、账号、地区和曲目权限。
6. 如需桌面封面，在启动器的小组件列表中选择 NeoMusic。2×2 小组件显示当前封面，点按后打开应用。部分启动器会调整尺寸。

## 本机数据与权限

- 使用系统文件选择器授权的文件或文件夹。通常保留只读引用，不申请整机音乐库或存储权限。如文件来源不支持长期授权或达到保留上限，会将音频复制到应用私有目录，占用额外存储。
- 重新选择文件夹会导入新增文件并刷新已有歌曲。移动或删除源文件可能令原条目失效，此时可移除条目并重新导入。「从资料库移除」不会删除来源文件。
- 资料库位于应用私有 SQLite 数据库。最近播放保留 200 首，播放队列和进度在本机恢复。卸载会删除应用私有数据。应用不备份登录状态，退出登录时清除应用内网页会话。本机收藏、历史和歌单由此安装下的不同登录账号共用，退出后仍然保留。
- 联网用于直接访问网易云音乐、获取封面及读取服务端允许播放的完整音源。应用使用系统 WebView 在官方网站登录，无需向第三方服务器提供密码。系统媒体会话和前台播放服务用于后台、耳机和锁屏控制。
- 本版未实现云端歌单写入、云端红心同步、在线歌曲离线下载、AutoMix 节拍衔接、私人雷达和原 iOS 版的全部推荐模块。在线歌单与艺人热门歌曲可读，搜索显示前 30 条在线歌曲。实际音频格式支持取决于设备解码器和 Media3。

## 从源码构建

将本目录作为独立工程用 Android Studio 打开。使用 JDK 17、Android SDK Platform 35、Build Tools 34.0.0 及 Platform Tools。配置 `ANDROID_HOME` 或通过 Android Studio 生成 `local.properties`。首次构建需联网下载 Gradle 8.10.2、AGP 8.7.3、Kotlin 2.0.21 和 AndroidX 依赖。Windows 使用 `gradlew.bat`。

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

测试包含 Robolectric API 34、Compose 界面测试和模拟网络响应，不要求登录。首次运行 Robolectric 会从 Maven Central 获取测试用 Android 运行时。

```sh
./gradlew :app:assembleRelease
```

Release 会经过 R8 和资源压缩，输出 `app/build/outputs/apk/release/app-release-unsigned.apk`。用 Android Studio 的 Generate Signed App Bundle or APK 或 Android SDK 的 `apksigner` 使用自己的密钥签名。安装到同一包名 `com.elsterlee.neomusic` 的更新需要签名相同。源码包不含签名私钥。为了保留原有本机数据，请避免直接卸载后重装。

## 来源与许可

此应用为非官方第三方客户端，供个人学习与交流。与网易云音乐、Apple 和原作者的官方发布渠道无隶属关系。应用及源码不含歌曲文件。Android 移植代码沿用 GNU GPL v3。详见 [GPL 全文](app/src/main/assets/GPL-3.0.txt)、[上游与第三方声明](app/src/main/assets/Notices.txt) 和 [原项目云音乐来源声明](app/src/main/assets/NeteaseSourceNotices.txt)。应用中也可从「账户」查阅。
