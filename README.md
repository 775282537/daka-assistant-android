# 打卡小助手 · Android

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" height="96" alt="打卡小助手图标">

打卡小助手按中国法定工作日和自定义时间打开钉钉打卡页。页面打开 10 秒后，工具把一张原图保存到相册，可选通过微信分身发送给自己的会话。设备上的钉钉决定是否触发极速打卡，实际考勤结果以钉钉记录为准。

## 功能

- 上班与下班分开设置，支持固定时间和随机时间段。同一天同一时段使用稳定的随机时间，正式任务成功打开后会记录当天该时段。
- 按北京时间运行，考虑法定节假日、调休补班和跨年安排。通过公开班休数据同步，优先使用已校验的本地缓存。
- 通过系统闹钟和后台服务调度。手机重启后，应用恢复已启用的定时。
- 钉钉打卡页打开 10 秒后保存原图。微信截图开关关闭时，原图只保存到相册。
- 自动分享前核对微信分身、指定会话、图片预览及空配文状态。任一页面未能识别时停止自动发送，原图可从设置手动分享。
- 首页查看下次运行和两个开关。测试入口位于 **设置 → 测试工具 → 测试打开考勤页**。

## 实机环境与兼容性

已有实机验证环境为荣耀 30 青春版（MXW-AN00）、Android 10（API 29）、竖屏 1080 × 2400、浅色界面。项目最低版本为 Android 10。其他手机、系统界面、分辨率和微信版本的兼容性需要实机确认。

微信自动发送依赖荣耀的「微信 2」分身和固定会话备注 **我自己的微信**。识别样本在 `app/src/main/assets/wechat/`，匹配规则在 `WeChatShareScreen.java`。当前版本按这套界面识别，其他布局可通过设置手动分享原图。

## 使用

1. 安装 APK，打开工具。首次运行请同步班休，设置上班、下班的时间。
2. 在系统无障碍设置中启用「打开钉钉考勤页」，允许闹钟通知。按手机系统要求允许后台运行。
3. 如需微信自动发送，开启首页「微信截图」开关，并完成安卓屏幕捕获授权。手机重启或授权会话结束后，需要重新授权微信自动发送。
4. 可以从设置里的「测试打开考勤页」验证流程。测试时会实际打开钉钉，可触发极速打卡，并根据开关状态发送原图。
5. 确认配置后开启首页定时。安全锁屏需要本人解锁，应用可处理已验证设备上的滑动锁屏。

## 从源码构建

使用 JDK 17 和 Android SDK。SDK Manager 中安装 **Android SDK Platform 29** 和 **Android SDK Build-Tools 34.0.0**。用 Android Studio 打开仓库根目录，或在命令行配置 `JAVA_HOME` 与 `ANDROID_HOME` 后执行下方命令。[Android Gradle 插件兼容性](https://developer.android.com/build/releases/agp-8-7-0-release-notes)

Windows PowerShell

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

Linux / macOS

```bash
bash ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。Android 会校验更新包的签名，调试签名与已安装版本不同时，只能用原签名构建升级包，或在另一个测试设备上安装调试包。

## 代码结构

- `app/src/main/java/local/codex/attendanceschedule/` 提供定时、班休、钉钉导航、截图与微信分享。
- `app/src/main/res/` 保存界面资源及应用图标。
- `app/src/main/assets/wechat/` 保存分享页面识别所需的局部样本。
- `app/src/test/` 包含班休解析和固定／随机调度的单元测试。班休样本仅用于测试。

## 数据与权限

班休同步读取公开法定节假日数据；定时配置、运行状态及班休缓存保存在设备上。安卓的屏幕捕获授权用于在内存中核对微信分享界面。钉钉的原始截图由系统保存到相册，开启自动发送时通过系统微信分享界面提交给指定会话。

假日数据来自 `holiday-cn`。第三方组件与数据的许可见 [第三方说明](third-party/README.md)。[holiday-cn 项目](https://github.com/NateScarlet/holiday-cn)
