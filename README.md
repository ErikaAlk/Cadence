<p align="center">
  <strong><a href="https://github.com/ErikaAlk/Cadence/releases/latest/download/Cadence.apk">下载最新版 APK</a></strong> ·
  <a href="https://github.com/ErikaAlk/Cadence/releases/latest">发布说明</a> ·
  <a href="#从测试版换装">测试版换装指南</a>
</p>

<div align="center">
  <img src="docs/icon-preview.svg" width="112" height="112" alt="Cadence 应用图标">
  <h1>Cadence</h1>
  <p><b>早八去哪间教室？看一眼手机桌面就知道。</b></p>
  <p>Android 8.0+ 大学课表 · 无广告 · 离线可查 · 无需注册 Cadence 账号</p>
  <p>
    <a href="#从源码编译安装">编译安装</a> ·
    <a href="CHANGELOG.md">更新记录</a> ·
    <a href="#接入新学校">接入新学校</a> ·
    <a href="https://github.com/ErikaAlk/Cadence/issues">问题反馈</a>
  </p>
</div>

## 把课表放到手机桌面

**兰州大学**的同学可以在「设置」里选择学校，登录学校账号，点击「立即同步」导入本学期课表。其他学校的同学可以手动添加课程，指定上课周次，单周、双周都能排。课表保存在手机里，教学楼里断网也能查看。

桌面上有两个小组件可选。出门前看「下一节课」，确认时间和教室。想知道下午几点能回宿舍，看「今日课程」就够了。

开启「上课提醒」后，临近上课时，通知里会显示倒计时。Android 16 支持实时通知（Live Updates）。在 ColorOS 16 上，进入 Cadence 的「设置 → 上课提醒 → 系统流体云设置」，为 Cadence 开启「流体云显示实时活动」，就能在流体云里查看提醒。

## 老师换了教室，自己的备注还在

手动同步后，展开变化清单，就能核对调课前后的时间、教室和教师。再次同步时，匹配到的课程会保留你设置的显示名、颜色、备注和隐藏状态。

比如，你把「大学物理实验」改成了「物理实验」，备注里写着「带实验报告」。学校把实验课从 302 调到 405，同步后小组件会显示新教室，点开课程还能看到那条备注。

## 课表之外的校园日常

- **个人计划**　把复习安排和作业截止日期记在课表上，翻到那一周就能看到。
- **情侣课表**　把两个人的课表叠在一起，看看哪天下午都没课，约着去图书馆自习。
- **兰大校园卡**　在食堂结账时出示付款码，也可以查看余额和交易记录。
- **应用授权**　在“设置 → 应用授权”里查看已接入的应用。可以允许鸟瘾闹钟读取课表、允许 Minto 读取校园卡交易记录，也可以随时撤销。开发者请参阅[对外接口](docs/对外接口.md)。

## 换手机时带走课表

可以将课表、个人修改、提醒设置和已保存的连接凭据加密备份到自己的 WebDAV 服务器。支持手动备份、每日自动备份和从历史记录恢复。创建备份需要系统 SQLite 3.27 或更高版本。详见[云端备份说明](cloud-backup/README.md)。

> [!IMPORTANT]
> 请单独保存加密密码。忘记密码后，无法恢复已有备份。

## 从测试版换装

从 v0.4.0 起，公开安装包使用 Cadence 专用签名。此前使用调试签名的测试版无法直接覆盖安装。

1. 先核对所有校园卡充值。**卸载会删除本机数据，待核对的充值记录无法从备份恢复。**
2. 在旧版「设置」中选择「导出到文件」，将课表 JSON 保存到下载目录或电脑，确认文件已保存。课表文件不含登录信息。
3. 卸载测试版，安装正式版，在「设置」中选择「从文件导入」，按需重新登录学校账号。

## 从源码编译安装

安装 JDK 21 和 Android SDK Platform 37，将 `JAVA_HOME` 指向 JDK 目录，`ANDROID_HOME` 指向 Android SDK 根目录。然后在同一目录下下载 [coloros-ui-kit](https://github.com/ErikaAlk/coloros-ui-kit) 和 Cadence。

```sh
git clone https://github.com/ErikaAlk/coloros-ui-kit.git
git clone https://github.com/ErikaAlk/Cadence.git
cd Cadence
```

在 Windows PowerShell 中运行 `.\gradlew.bat :app:assembleDebug`，在 macOS 或 Linux 中运行 `sh gradlew :app:assembleDebug`。

将生成的 `app/build/outputs/apk/debug/app-debug.apk` 传到手机上安装，首次打开时确认开学日期和当前周次。

## 接入新学校

<details>
<summary>查看模块分工、学校接口和测试方法</summary>

Cadence 使用 Kotlin 和 Jetpack Compose。学校适配模块把教务数据转换为 `NormalizedSchedule`，`core/data` 通过 Room 保存课表和个人修改。`core/domain` 中的 `ActiveSessionResolver` 统一判断当天有哪些课，课表、小组件和提醒共用这套规则。

1. 参考[兰州大学适配](provider/lzu/)，在 `provider/` 下创建学校模块，在 `settings.gradle.kts` 中加入该模块，并在 `app/build.gradle.kts` 中声明依赖。
2. 实现 [SchoolProvider 和 AuthAdapter](provider/api/src/main/kotlin/click/erikaalk/cadence/provider/SchoolProvider.kt)，填写学校信息和认证方式，通过 `fetchSemesters` 和 `fetchSchedule` 读取学期与课表。学校特有的登录和页面解析逻辑留在该模块内。
3. 用 `defaultPeriodSchedule()` 提供作息表，有调休安排时实现 `calendarAdjustments()`。在 [CadenceGraph.registry](app/src/main/kotlin/click/erikaalk/cadence/CadenceApp.kt) 注册适配器。

验证周次判断可运行 `sh gradlew :core:domain:test --tests '*ActiveSessionResolverTest'`。Windows PowerShell 下将 `sh gradlew` 换成 `.\gradlew.bat`。学校适配模块的测试应覆盖本校的课表格式、单双周和调课情况。

其他应用如需读取课表或写入活动，请参阅[对外接口](docs/对外接口.md)。

</details>

© 2026 [ErikaAlk](https://github.com/ErikaAlk) · [MIT 许可](LICENSE) · [第三方许可](docs/第三方许可.md)
