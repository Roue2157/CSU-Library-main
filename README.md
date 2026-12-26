![自习助手 SeatNote · 潇湘校区馆 · Android 8.0 及以上 · v0.8.0](mobile/docs/cover.svg)
> **本项目仅允许校内学生使用，禁止商用以及收费，约了图书馆就去不要浪费资源！！！**

<p align="center">
  <a href="https://github.com/Roue2157/CSU-Library-main/releases"><b>APK 发布页</b></a>　·　
  <a href="mobile/README.md">使用与构建</a>　·　
  <a href="mobile/docs/home.png">首页截图</a>　·　
  <a href="https://github.com/zzbcode/CSU-Library-main#readme">原版 Python 项目</a>
</p>

**自习助手** 是为中南大学潇湘校区馆开发的非官方 Android 客户端。你可以在手机上排好常用座位的优先级，设定每天的执行时间。任务由手机执行，电脑可以关机。
****
> **获取应用**　在 [Releases](https://github.com/Roue2157/CSU-Library-main/releases) 的 Assets 中找 `.apk` 安装包。若暂未提供，请按[构建说明](mobile/README.md#从源码构建)自行编译。GitHub 的 Source code 压缩包不能直接安装到手机。


## 第一次使用

<table>
  <tr>
    <td width="26%" align="center">
      <a href="mobile/docs/home.png"><img src="mobile/docs/home.png" width="185" alt="自习助手首页，默认每日 06:30 执行，自动预约初始关闭"></a>
    </td>
    <td valign="middle">
      <p><b>01　登录官网</b><br>点「官网查座」，在学校统一认证页面登录，打开明天的潇湘校区馆座位列表。</p>
      <p><b>02　排好座位</b><br>回到首页，在「常用座位」里添加完整座号，用上下箭头把首选座位移到最前面。</p>
      <p><b>03　锁屏演练</b><br>允许通知和精确闹钟，点「1 分钟后演练」并锁屏。演练只检查登录和座位，不会提交预约。</p>
      <p><b>04　选择执行方式</b><br>可以只开提醒，也可以核对时间后授权「每日自动预约」。默认每天北京时间 <b>06:30</b> 尝试预约次日座位。</p>
    </td>
  </tr>
</table>

## 哪些操作会提交预约？

| 操作 | 结果 |
| --- | --- |
| 只开启提醒、1 分钟后演练 | 提醒或查座，不提交。 |
| 刷新预约状态 | 查询明天的有效预约，不取消、不重约。 |
| 立即预约 | 二次确认后提交一次，目标是明天，保留每日设置。 |
| 每日自动预约 | 授权后按设定时间执行，依次尝试候选座位，成功即停止。 |

**默认的 06:30 是手机开始执行的时间。** 预约时段以官网次日页面的勾选结果为准。例如周一中午开启默认定时，下一次执行在周二早上，目标是周三。如果要约周二的座位，请在周一选择「立即预约」。

## 常见问题

<details>
<summary><b>已在官网取消，怎样重新预约？</b></summary>

先在[官网当前预约](https://libzw.csu.edu.cn/h5/#/mo/current)确认取消成功。回到应用点「刷新预约状态」，等到显示「明天暂无预约」，再调整座位顺序并点「立即预约」。刷新不会重新启动当天已执行的定时任务。

</details>

<details>
<summary><b>小米 HyperOS 锁屏后收不到提醒怎么办？</b></summary>

1. 在自习助手右上角的「设置与帮助」中检查通知、锁屏通知和精确提醒权限。
2. 在系统设置中搜索「自启动」，允许自习助手在后台启动。若系统限制后台运行，在应用省电策略里选择「无限制」。菜单名称可能随系统版本变化。
3. 保持网络可用，重启后先解锁一次，再做一次锁屏演练。遇到失败时点「查看执行记录」。

小米说明见[自启动权限](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1624)和[应用省电策略](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1628)。

</details>

<details>
<summary><b>登录能保持多久？如何清除本机数据？</b></summary>

登录期限由学校决定。开启「定时检测和到期提醒」后，应用会安排每天 22:00 检查，并在记录的登录时间满 6 天时提醒。检测不会延长登录期限。遇到验证码或登录失效，请本人处理。

在「设置与帮助」中点「清除本机网页登录数据」会关闭自动预约、演练和登录提醒，保留常用座位与执行时间。

</details>

<details>
<summary><b>收到“结果待核实”通知，能直接重试吗？</b></summary>

先核对[官网当前预约](https://libzw.csu.edu.cn/h5/#/mo/current)，再回到首页刷新。若上次操作可能已经提交，应用会暂停继续尝试，避免重复预约。官网记录是判断是否成功的依据。

</details>

## 隐私与使用范围

安卓版只需在应用内的学校页面登录。常用座位、执行时间和登录会话保留在手机上。无需在 GitHub、配置文件或 Actions 中填写校园账号。反馈问题前，请遮住个人信息、登录凭据和预约详情。

本项目仅供本校学生个人使用，禁止商用或买卖。请先阅读[中南大学图书馆座位预约规则](https://lib.csu.edu.cn/tsg2026/xxzc/kjyss/zwyy.htm)，按规定使用、到馆签到和签离。网络、系统后台限制、官网更新和座位余量都会影响结果。

## 版本记录

| Android 版本 | 主要变化 |
| --- | --- |
| 0.8.0 | 更新按钮、加载反馈和开关动效，保留预约前的二次确认。 |
| 0.7.0 | 可手动刷新预约状态，方便在官网取消后重新预约。 |
| 0.5.0 | 区分立即预约的目标日期与下次定时任务的目标日期。 |
| 0.4.1 | 改进首选座位超时处理，并记录各座位的执行进度。 |

## 项目来源

感谢 [zzbcode/CSU-Library-main](https://github.com/zzbcode/CSU-Library-main) 及早期贡献者。这个 Fork 在 [`mobile/`](mobile/) 中增加 Android 客户端，仓库根目录保留原版 Python 文件。原版的配置与定时方式见[原始说明](https://github.com/Roue2157/CSU-Library-main/blob/184ab319a53f479d47a3f0f096a1a9a7477ae862/README.md)。

页面风格参考 [StyleKit](https://www.stylekit.top/api/design/geometric-bold/design.md?locale=zh)，交互参考 [UI Moments](https://github.com/guanmo-ai/ui-moments)。随项目附带 [UI Moments 授权声明](mobile/android/app/src/main/res/raw/ui_moments_license.txt)与 [Inter 字体许可](mobile/android/app/src/main/res/raw/inter_ofl.txt)。
