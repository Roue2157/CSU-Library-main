# 自习助手 · Android 0.8.0

[仓库首页](../README.md) · [查看发布版本](https://github.com/Roue2157/CSU-Library-main/releases) · [从源码构建](#从源码构建)

中南大学潇湘校区馆的非官方 Android 预约助手。定时任务在手机上运行，支持 Android 8.0 及以上版本。电脑可以关机，无需配置 GitHub Actions 或在仓库中填写学号、密码。

<img src="docs/home.png" alt="自习助手首页，提供立即预约、刷新预约状态、每日自动预约和登录检测" width="290">

## 安装与首次使用

1. 查看 [Releases](https://github.com/Roue2157/CSU-Library-main/releases)。如有 `v0.8.0`，从 **Assets** 下载 `SeatNote-0.8.0.apk`。若暂无 APK，请按下方说明从源码构建。不同签名的安装包无法直接覆盖安装。
2. 打开「官网查座」，在学校统一认证页面登录，确认当前可以访问[图书馆预约页面](https://libzw.csu.edu.cn/h5/)。登录信息仅在手机端使用。遇到验证码或登录失效时需要本人处理。
3. 在「常用座位」点「添加」，按官网列表填写完整座号，用上下箭头调整优先级。先使用「1 分钟后演练」检查锁屏查座，演练不会提交预约。
4. 允许通知及精确闹钟，按需开启「每日自动预约」。默认每天北京时间 **06:30** 尝试预约次日官网勾选的时段。可修改执行时间。若今天的执行时间已过，下次任务会在明天执行，目标为后天。
5. 按需开启「定时检测和到期提醒」。在限制后台运行的系统上，检查后台自启动和电池设置。网络、官网改版、登录过期或系统休眠都可能影响执行。

## 预约与取消后重约

- **立即预约** 需要确认日期和座位顺序。确认后会发起真实预约。按优先级尝试，成功即停止。若提交结果不明确，先核对官网，避免重复预约。
- **刷新预约状态** 只查询明天的有效预约。在官网自行取消后回到应用刷新，确认「明天暂无预约」，再调整顺序并点「立即预约」。刷新本身不会取消或重新提交。
- **通知和执行记录** 用于查看任务结果。最终预约状态以[官网当前预约](https://libzw.csu.edu.cn/h5/#/mo/current)为准。请遵守[图书馆预约规则](https://lib.csu.edu.cn/tsg2026/xxzc/kjyss/zwyy.htm)，按时到馆签到。

## 从源码构建

保留整个 `mobile/` 目录。用 Android Studio 打开其中的 `android/` 工程，安装 Android SDK 36，使用 Gradle 8.14.3 同步并运行。工程会复制上一级目录的 `seat_view.js`、`seat_booking.js`、`login_check.js` 和 `reservation_check.js`。仅下载 `android/` 会缺少这些脚本。

在 `mobile/` 下可用以下命令运行本地测试和构建。页面测试需要 Node.js。

```powershell
python -X utf8 -m unittest discover -v
python -X utf8 android/build_apk.py
```

第二条命令用于已有本地依赖的环境，使用 Android Studio JBR 21、Kotlin 2.1.21、SDK 36、Build Tools 36.1.0 和 Gradle 缓存中的 AndroidX WebKit 1.14.0、Core 1.17.0。可通过 `STUDIO_HOME`、`ANDROID_HOME`、`JAVA_HOME`、`KOTLIN_HOME` 指定路径。

脚本生成 `dist/SeatNote-0.8.0.apk`。请私下备份 `.android-local/` 中的签名密钥和密码，后续覆盖升级要使用相同的签名。切勿上传密钥、密码、Cookie、令牌或个人预约记录。

## 来源与致谢

本目录为 [zzbcode/CSU-Library-main](https://github.com/zzbcode/CSU-Library-main) 的 Android 移植项目。原项目保留在仓库根目录。请尊重原作者的使用说明，仅供本校学生个人使用，请勿用于商业用途或买卖。

- 按钮与开关交互参考 [UI Moments](https://github.com/guanmo-ai/ui-moments)，附 [MIT 授权声明](android/app/src/main/res/raw/ui_moments_license.txt)。
- 页面风格参考 [StyleKit 几何大胆风](https://www.stylekit.top/api/design/geometric-bold/design.md?locale=zh)。
- Inter 字体附 [SIL Open Font License](android/app/src/main/res/raw/inter_ofl.txt)。
