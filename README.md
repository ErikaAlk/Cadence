# Cadence

极简、无广告、local-first 的大学课表 App。Android 原生（Kotlin + Compose）。

打开就是课表；不用 App 时靠小组件；快上课时靠流体云。除此之外不制造任何噪音。

- 无广告、无账号、无自建服务器、数据全部本地
- 不做社区 / 资讯 / 签到 / 打卡 / 天气 / 成绩 / 考试查询
- 教务系统在这里**只是课表数据源**，不顺手扩展别的教务功能

需求原文在 [设计需求.md](设计需求.md)，架构与不变量在 [CLAUDE.md](CLAUDE.md)。
界面的设计来源是设计库 [coloros-ui-kit](https://github.com/ErikaAlk/coloros-ui-kit)（ColorOS 17 规范），
项目自己的覆盖在 [docs/设计规范.md](docs/设计规范.md)。

---

## 当前状态（v0.2.5，2026-10-14）

真机验证过的（一加 Ace 3 Pro；v0.1.x 时是 ColorOS 16 / Android 16，v0.2.0 起是 ColorOS 17 / Android 17）：

| 能力 | 状态 |
|---|---|
| 周课表、教学周切换、回到本周 | ✅ 真机；左右翻周 release 包滑动中主线程不超帧预算（v0.1.25 测的，v0.2.0 换设计库后未重测） |
| 界面走 ColorOS 17 设计库：灰底白卡、折叠大标题、悬浮底栏、面板、对话框、弹出菜单（v0.2.0） | ✅ 真机深色看过：顶栏渐变模糊、悬浮底栏系统材质、对话框窗口模糊都生效，面板和课程详情正常。模拟器上另走过浅色、深色、1.3 倍字号。真机浅色、字号放大未看 |
| 课程块稳定配色、非本周淡化 / 隐藏 | ✅ 真机 |
| 手动添加课程（多次上课、单双周、自定义周次） | ✅ 真机；v0.2.0 改成整页编辑器（步进器、放弃修改确认）后只在模拟器上走过 |
| 课程详情：显示名 / 颜色 / 备注 / 隐藏 / 本地覆盖 | ✅ 真机 |
| 教务改了某节课之后，给这节课设的本地覆盖留着（v0.2.4） | ⚠️ 真的 SQLite 上有单测；真机上还没碰到教务调课 |
| 隐藏的课程在“设置 → 隐藏课程”里恢复（v0.2.3） | ✅ 真机 |
| 上课提醒（30 分钟 / 上课中改前一节下课前 5 分钟） | ✅ 真机 |
| **OPPO 流体云**（Android 16 Live Updates） | ✅ 真机，胶囊显示「图标 + 剩余分钟」 |
| 普通通知 fallback | ✅ 真机 |
| 两个小组件（下一节课 / 今日课程） | ⚠️ 已注册并带预览；ColorOS 桌面的一键添加无效，见下 |
| 小组件在今天的课上完后显示明天（明天没课写「无课程」） | ⚠️ 模拟器验过四种时刻，未上真机 |
| 按兰大校历放假调休（网格空心 + 表头标注、调休日上被换过来的课；TA 的课同样跟着走，v0.2.2） | ⚠️ 模拟器验过第 3–6 周，未上真机 |
| 别的应用往课表里加活动（拾笺：没课才去的讲座、晚自习；同一个应用同名的并成一门课，v0.2.3） | ⚠️ 落格和存储有单测；真机上旧数据合并过（25 门晚自习并成 1 门），新写入的路径未在真机上走 |
| 别的应用读校历上哪天上班（拾笺快照 → 宿舍 HA 定断电时间，v0.2.1） | ⚠️ 模拟器上和拾笺联调过，未上真机 |
| 本地导出 / 导入（导入失败时本地课表不动，旧版文件里别的应用加的活动导入时并好，v0.2.5） | ⚠️ 导入在真的 SQLite 上有单测；未真机走一遍 |
| 导出到日历（.ics） | ⚠️ 真机导过一次轻屿课表，v0.1.17 修了「未识别」；未导进系统日历看过 |
| 情侣课表（和轻屿课表互通） | ⚠️ 代码完成，格式有单测，未和真机上的轻屿课表对过 |
| 兰大教务：WebView 登录 → 会话保存 | ✅ 真机（真实账号） |
| 兰大教务：定位课表页 → 解析 → Diff → 落库 | ✅ 真机，7 门课与教务页面逐条核对一致 |
| 打开 App 时静默同步（会话还热着的时候） | ✅ 真机 |

**兰大教务链路已经端到端跑通**（2026 秋，真实账号）：登录 → 保存会话 → 找到个人课表页 →
解析 → 落库，7 门课 13 个时段与教务页面逐条核对一致。

页面改版时不用靠猜：debug 构建每次「解析诊断」都会把课表页存一份到
`filesDir/last-schedule.html`，`adb exec-out run-as … cat` 取出来对着改就行。
页面上有学号姓名，所以只落私有目录、只有 debug 构建会记。
第一次登录后请在 **设置 → 兰州大学 → 解析诊断** 看一眼，那里会直接列出解析结果和
每门课的星期/节次/周次；对不上就把那段贴出来，只需要改 `LzuScheduleParser`。
诊断末尾还有**请求轨迹**（每一跳的 host + path 和状态码），同步没成功时先看它卡在哪一步。

---

## 情侣课表

对象用**轻屿课表**（[Mutx163/mikcb](https://github.com/Mutx163/mikcb)）也没关系，两边能对上。

没有服务器，也不共用账号：两个人共用一个坚果云 WebDAV 目录，各写各的槽位文件、
各读对方那个。Cadence 这边在 **设置 → 情侣课表 → 连接坚果云**：

1. 填坚果云账号（邮箱）和**应用密码**——在坚果云「账户信息 → 安全选项 → 添加应用密码」
   生成，不要填账号密码。
2. 「我的槽位」选 1 号还是 2 号。**两个人必须选不同的**：选重了不会报错，
   而是互相覆盖课表，最后两个人看到的课一模一样。
3. 轻屿课表那边填同一个坚果云账号、选另一个号即可，路径和文件名都用它的默认值。

之后打开 App 会自动上传我的、拉一次 TA 的。**TA 的课整格宽、盖在我的课上面**；
被盖住的那节课没有丢，点这一块打开的就是我自己那节课的详情。
谁的课**只由颜色说**，课名前不挂「TA · 」——四个字换不来一行课名。
网格里的课名走简称、括号里的内容整段去掉（习概 / 高数B / C语言 / 1H-208，
表在 `core/domain` 的 `CourseAbbrev`），详情页和提醒仍是全名。
课表页右上角的心一下就能把 TA 的课收起来。

**开着情侣课表时，我的课统一一个颜色、TA 的一个、两个人同一格都有课的再一个**
（设置 → 情侣课表 → 显示，从课程色板里挑）。这时我的课不再各是各的颜色：
一屏上先要分出谁的课，我这边十一色轮着来、TA 那边只有一色，反而读不出对照关系。

**周次按双方开学日期自动对齐**，程序自己一周都不猜：TA 没填开学日期时整份不显示。
对方那份文件里的开学日期填错了，用「周次偏移」手动挪。

**校历对 TA 的课一样生效**：放假那天 TA 的课不画，调休那天画的是被换过来那天的课，
落在我这一周对应的那一列。对方那份文件里只有「第几周星期几」，节假日它自己也推不出来，
所以两边走同一张校历。

上传的只有课表本身，不含任何账号信息。格式约束见 [CLAUDE.md](CLAUDE.md) 第六节。

**没有坚果云也能用**：情侣课表页里有「导出我的课表 / 导入 TA 的课表」，
存成文件发微信就行，对方在轻屿课表的「情侣课表 → 导入对方课表」里选它。
缺点是调过课要重发一次。

### 为什么不上小米超级岛

小米那边要在开发者平台提交场景、上传 APK 做线上验证、通过后才拿到正式权限，
还有 7~15 天灰度（dev.mi.com《小米超级岛 · 接入流程》，2026-08-31 查）。
一个自用 App 走不通这条路，所以流体云只做 OPPO / Android 16 原生 Live Updates 这条；
小米那边就用轻屿课表，两边靠情侣课表对接。

---

## 架构一句话

```
SchoolProvider → NormalizedSchedule → DiffEngine → Room
                                                    ↓
                                            EffectiveSchedule
                                                    ↓
                                          ActiveSessionResolver
                              ┌─────────────────────┼─────────────────────┐
                          Timetable               Widget            ReminderEngine
                                                                          ↓
                                                                  ReminderPresenter
                                                            ┌─────────────┴─────────────┐
                                                     流体云 (Live Update)        普通通知
```

模块与依赖方向见 [CLAUDE.md](CLAUDE.md)。三条最重要的：

1. **周次判断只有一处** —— `ActiveSessionResolver`。课表 / 小组件 / 提醒 / 流体云全部从它取数。
2. **学校逻辑不出 `provider/lzu`** —— 别处不许出现兰大的域名、页面结构、GBK。
3. **同步只写 remote-owned 字段** —— 显示名 / 颜色 / 备注 / 隐藏 / 本地覆盖永不被覆盖，
   由 `RemoteMerge` 一处实现、一处测试。

## 怎么加一所新学校

只要实现 `provider/api` 里的 `SchoolProvider`：

```kotlin
class MyUniversityProvider : SchoolProvider {
    override val metadata = ProviderMetadata(
        providerId = "myuni",
        displayName = "某某大学",
        loginUrl = "https://jw.myuni.edu.cn/...",   // WebView 打开这个
        cookieDomains = listOf("jw.myuni.edu.cn"),  // 从这些域收集 cookie
    )
    override val auth = MyAuthAdapter()             // 判断登录完成 + 挑出必需 cookie
    override fun defaultPeriodSchedule() = MyPeriods.schedule   // 学校作息，可为 null
    override fun calendarAdjustments() = MyCalendar.adjustments  // 校历放假调休，可省略
    override suspend fun fetchSemesters(session) = ...
    override suspend fun fetchSchedule(session, remoteTermId) = ...  // 吐 NormalizedSchedule
}
```

然后在 `CadenceGraph.registry` 那一行的列表里加上它。**不需要**改 UI、数据库、小组件或提醒——
它们只认识 `NormalizedSchedule` 和 `periodNumber`。

兰大的实现在 `provider/lzu/`，五个文件分别对应认证、取数、解析、作息、校历，可以照抄结构。

## 校历：放假与调休

教务课表按「第几周星期几」排，调休不会跟着改，所以校历要单独维护：
兰大的在 `provider/lzu/LzuCalendar.kt`，照教务处每年 7 月发的校历「节假日安排」抄。
放假那天的课不上；调休那天上被换过来那天的课，周次也按那天算。
课表、小组件、提醒、ICS、对外接口全经 `ActiveSessionResolver.classesOn` 取数，自动跟着走；
情侣课表叠加上来的 TA 的课走同一张校历（`partnerGrid`）。

**每年要补一次**：2026-2027 学年校历只写了第一学期的中秋和国庆；
元旦 1/1 按法定假日先放上，第二学期要等国务院 2027 年放假安排（往年 11 月前后）出来再补。

## 兰大适配：实测到的事实

（2026-08-29 用 curl 实探，别照旧博客改）

- 教务 `https://jwk.lzu.edu.cn/academic/` 是**青果教务系统**，页面 **GBK 编码**，会话 cookie 是 `JSESSIONID`。
- 未登录一律 302 到 `https://sso.lzu.edu.cn/login?service=...`，**CAS**。
- **SSO 登录页挂着瑞数动态防护**（`$_ts` 脚本 + 随机名 cookie）。纯 HTTP 客户端做不了登录，
  所以认证必须走 WebView —— 这不是偷懒，是唯一可行路径。
- **教务域本身没有这层防护**，所以拿到 `JSESSIONID` 之后交给 OkHttp 拉数据就行，
  不需要在后台偷偷开隐形 WebView。
- 登录后的首页是 `https://jwk.lzu.edu.cn/academic/index_frame.jsp`，**frameset**，菜单在子 frame 里。
  别用猜来的路径试探：不存在的路径会 302 进登录入口，而那个入口会重新走一遍 SSO，
  把手上有效的会话冲掉。
- 课表入口**一层层跟过去**（首页 → 菜单 frame →「本学期课表」→「个人课表」），
  不硬编码 URL。个人课表页是
  `manager/coursearrange/showTimetable.do?id=…&yearid=…&termid=…&timetableType=STUDENT&sectionType=BASE`，
  三个 id 都是动态的；那个按钮的地址还是 JS 拼的，只能从源码里正则捞。
- **教务给 CAS 的 `service` 参数写死是 http**，哪怕登录页是用 https 打开的：
  `Location: https://sso.lzu.edu.cn/login?service=http%3A%2F%2Fjwk.lzu.edu.cn%2F…`。
  于是认证通过后 CAS 往明文地址回跳，Android 9+ 默认禁明文，登录链断在最后一跳
  （`net::ERR_CLEARTEXT_NOT_PERMITTED`）。登录 WebView 因此把主框架的 http 导航升级成 https
  ——站点自己也是 301 到 https，比开明文流量干净。
- **教务的会话 cookie 带 Path 限定**：`JSESSIONID=…; Path=/academic`（HttpOnly）。
  收集 cookie 时只查域名根路径是取不到的，必须用带路径的地址查。
  统一身份认证域 `sso.lzu.edu.cn` 也有一个同名的 `JSESSIONID`，别混进来。

## 流体云：外部依赖说清楚

结论：**不需要 OPPO 私有 SDK、不需要白名单、不需要开发者审核。**
ColorOS 16 的流体云直接对接 Android 16 的 Live Updates，按平台规范发一条
promoted ongoing 通知即可，已在真机上看到胶囊。

但有两件事必须知道：

1. **ColorOS 里有一个逐应用的开关，新装应用默认关闭**：
   设置 → 通知与状态栏 → 应用 → Cadence → **「流体云显示实时活动」**。
   关着的时候通知照常显示，只是不进胶囊。
   App 内 **设置 → 上课提醒 → 系统流体云设置** 直接跳到那一页，
   旁边的「流体云」开关副标题也会实时显示当前系统允不允许。
2. `Notification.Builder.setRequestPromotedOngoing()` 这个方法**只有 API 36.1 才有**，
   但请求提升用的常量是公开的（`EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"`），
   所以我们 compileSdk 36 + 直接塞 extra，效果等价，不用赌 36.1 工具链。

非 OPPO 设备、Android 16 以下、或用户自己关掉时，自动退回普通常驻通知，
业务逻辑一行都不重复（`ReminderPresenter` 两个实现）。

## Build / Run

需要 Android Studio 自带的 JBR 21（`java` 不在 PATH 上），设计库 coloros-ui-kit 要和本仓库并排放在
`code/` 下（`settings.gradle.kts` 里 includeBuild，worktree 里也会往上找到它）：

```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
export JAVA_TOOL_OPTIONS='-Djdk.net.unixdomain.tmpdir=C:\Windows\Temp'   # 只在 Claude Code 沙箱里需要
./gradlew test                    # 全部单测
./gradlew :app:assembleDebug
```

装到手机（ColorOS 会弹一次安装确认，第一次要手动点「继续安装」）：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

版本组合是配对锁死的，别单独升级其中一个：
Gradle 9.7.1 / AGP 9.4.1 / Kotlin 2.4.20 / KSP 2.3.12 / Compose BOM 2026.09.00 / compileSdk 37，
和设计库同一代。理由见 [CLAUDE.md](CLAUDE.md)「环境坑」。

## 测试

229 个单元测试，全部在 JVM 上跑。数据层那组用 Robolectric 起真的 SQLite（Room 内存库），
第一次运行要从 Maven Central 下载 Android 运行库：

```bash
./gradlew test
```

覆盖的都是"错了会很难发现"的地方：

- **周次**：第 1 周 / 中间周 / 最后一周 / 开学前 / 学期结束后
- **weeks 集合**：每周 / 单周 / 双周 / 1-8 / 9-16 / 不连续 / 脏数据
- **ActiveSessionResolver**：无课 / 正在上课 / 课间 / 今日结束 / 本周不上 / 本地覆盖
- **校历**：放假那天没课 / 调休那天上被换过来的课、单双周按那天算 / 网格画在哪一列 /
  小组件什么时候换成明天；兰大校历的每个日期对着原文写的星期几核一遍
- **情侣课表**：TA 的课按时间落到我的节次上 / 周次按双方开学日期对齐、猜不出就不显示 /
  撞车那块盖住我的课、被盖住的还点得开 / 放假那天 TA 的课不画、调休那天落在我这一周的哪一列
- **提醒规则**：需求 §26-§30 逐条钉死，包括「上午有课但下午的课仍按提前 30 分钟」这条反例
- **Diff**：新增 / 移除 / 修改 / 未变 / 手动课程不被删 / 换教室要认成同一节课
- **RemoteMerge**：显示名、颜色、备注、隐藏状态在同步后原样存活
- **同步落库**：教务改了一节课的教室、节次或课名之后，这节课的本地覆盖还在，远端的值原地更新；
  什么都没改时不动课表
- **别的应用加的活动**：同一个应用同名的并成一门课、每次活动的 ID 不变 / 改名挪课沿用原来的设置 /
  只换课时本地覆盖留着、时段或地点变了作废 / 删到最后一次连课一起删 / 旧版一次一门课的数据合并，
  别的应用赶在启动合并之前写入或删除，结果也一样
- **隐藏课程页**：只列隐藏着的、刚恢复的留在原地 / 时间和周次的写法 / 同名同时段按周分开
- **解析器**：青果表格结构、rowspan、单双周同格两门课、登录页与"本学期没课"要分得开
- **兰大作息**：十节课的起止时间逐条对着官方页面钉死，防止有人"顺手"改成等差数列
- **教学周反算**：从"本周是第几周"倒推开学日期，含 2026 秋那次真实的偏一周
- **会话罐**：服务端换发 `JSESSIONID` 时要能交回去存，没换时不白写一次 Keystore
- **课程色板**：每个课程色上的字、非本周空心块上的字都要 4.5:1，按**合成后**的颜色算，
  Light / Dark 各一遍；界面的中性色和主题色全部来自设计库，没有第二份
- **界面上的时间写法**：刚刚 / N 分钟前 / N 小时前 / 昨天 / 9月21日，跨年才写年份

这些测试做过**变异验证**——把提醒规则、教学周算法、user-owned 保护分别改坏一次，
确认对应测试真的变红、且红在正确的那几条上。绿灯不等于有效。

## 已知问题

- **ColorOS 会给第三方的精确闹钟加窗口**。实测 `setExactAndAllowWhileIdle` 拿到的窗口
  约等于剩余时间的 75%（34 分钟后的闹钟窗口 26 分钟），而系统日志里明明写着
  `exactAllowReason=policy_permission`——它认了这是精确闹钟然后照样批处理。
  所以提醒的每一次唤醒（出现、每 5 分钟刷新、上课时消失）都走 `setAlarmClock`
  （闹钟级 API，OEM 必须准点，实测 `window=0`）。
  部分系统会因为 `setAlarmClock` 在状态栏显示闹钟图标，**ColorOS 16 实测不显示**。
  设置里可以关掉（设置 → 上课提醒 → 准点提醒），代价是提醒可能晚十几分钟、显示期间 10 分钟才刷一次。
- **App 被清后台之后收不到提醒**（ColorOS）。没放开自启动的 App，进程一死闹钟就叫不醒它。
  设置 → 上课提醒 → 后台运行权限 跳到应用信息页，在耗电管理里把「自启动」和「后台运行」都允许。
- 小组件目前只做了两个，尺寸自适应没有细调。
- **ColorOS 桌面不接受一键添加小组件**：`requestPinAppWidget` 会把系统的确认页
  （`AddItemActivity`）开起来又立刻关掉，请求方拿到的返回值仍是 true，组件却没加上。
  已经给两个 provider 配了 `previewLayout`，仍然如此，判断是它家桌面的行为。
  设置里那两个入口在 AOSP 系桌面正常；在 ColorOS 上请长按桌面 → 桌面组件 → Cadence。
- 悬浮底栏、顶栏圆钮、对话框、弹出菜单的系统材质（模糊、边缘光）只有 **ColorOS 17** 上才有，
  别的设备（包括模拟器）退回设计库的实色。
- **教务会话活不过一晚，只能靠打开 App 时同步**。`JSESSIONID` 空闲几十分钟就失效，
  而兰大 SSO 有图形验证码 + 短信验证，后台静默重登走不通。所以「自动同步」是
  **打开时同步**：进 App 且距上次同步 6 小时以上才跑一次。会话失效时不弹通知，
  设置页那行状态会写「登录已失效」，设置 → 兰州大学 → 重新登录即可。
  真要立刻拉一次：设置 → 兰州大学 → 立即同步。
- **开学日期首次是猜的（安装当周周一），几乎必然不对**。猜错的表现是整张课表偏一周，
  内容全对只有周次错。没确认过时课表页顶上会挂一条提示，或者去
  设置 → 本周是第几周 选一次。
- 登录成功的判据仍是「落回教务自己的页面 + 拿得到 `JSESSIONID`」，没有再回请求一次确认登录态。
  真机跑通同步之前，这条判据算未完全验证。
