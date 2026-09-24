# Cadence

极简、无广告、local-first 的大学课表 App。Android 原生（Kotlin + Compose）。

打开就是课表；不用 App 时靠小组件；快上课时靠流体云。除此之外不制造任何噪音。

- 无广告、无账号、无自建服务器、数据全部本地
- 不做社区 / 资讯 / 签到 / 打卡 / 天气 / 成绩 / 考试查询
- 教务系统在这里**只是课表数据源**，不顺手扩展别的教务功能

需求原文在 [设计需求.md](设计需求.md)，架构与不变量在 [CLAUDE.md](CLAUDE.md)，视觉取值在 [docs/设计规范.md](docs/设计规范.md)。

---

## 当前状态（v0.1.25，2026-09-23）

真机验证过的（一加 Ace 3 Pro / ColorOS 16 / Android 16）：

| 能力 | 状态 |
|---|---|
| 周课表、教学周切换、回到本周 | ✅ 真机；左右翻周 release 包滑动中主线程不超帧预算，debug 包每次翻页偶尔掉一两帧 |
| 语义 Token 主题（Neutral / Accent / Semantic，Light / Dark 两套） | ✅ 真机，浅色与深色都看过 |
| 悬浮底栏 + 真高斯模糊背景 | ✅ 真机，悬浮胶囊与半透明底已确认；模糊强度未逐档比对 |
| 顶部页面导航（大标题收成紧凑标题、材质渐入、下缘柔化） | ✅ 真机，深色下看过；条后面经过的正文糊到认不出。字号 2.0 与减少动态未验 |
| 设置页行首图标（Lucide 一套线条） | ✅ 真机 |
| 短决定弹窗的两层材质（后方整页虚化 + 面板材质） | ⚠️ 模拟器浅色深色都看过，未上真机 |
| 课程块稳定配色、非本周淡化 / 隐藏 | ✅ 真机 |
| 手动添加课程（多次上课、单双周、自定义周次） | ✅ 真机 |
| 课程详情：显示名 / 颜色 / 备注 / 隐藏 / 本地覆盖 | ✅ 真机 |
| 上课提醒（30 分钟 / 上课中改前一节下课前 5 分钟） | ✅ 真机 |
| **OPPO 流体云**（Android 16 Live Updates） | ✅ 真机，胶囊显示「图标 + 剩余分钟」 |
| 普通通知 fallback | ✅ 真机 |
| 两个小组件（下一节课 / 今日课程） | ⚠️ 已注册并带预览；ColorOS 桌面的一键添加无效，见下 |
| 小组件在今天的课上完后显示明天（明天没课写「无课程」） | ⚠️ 模拟器验过四种时刻，未上真机 |
| 按兰大校历放假调休（网格空心 + 表头标注、调休日上被换过来的课） | ⚠️ 模拟器验过第 3–6 周，未上真机 |
| 别的应用往课表里加活动（拾笺：没课才去的讲座） | ⚠️ 代码完成，落格有单测，未上真机 |
| 本地导出 / 导入 | ⚠️ 代码完成，未真机走一遍 |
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
2. 选「我是 1 号」还是「我是 2 号」。**两个人必须选不同的**：选重了不会报错，
   而是互相覆盖课表，最后两个人看到的课一模一样。
3. 轻屿课表那边填同一个坚果云账号、选另一个号即可，路径和文件名都用它的默认值。

之后打开 App 会自动上传我的、拉一次 TA 的。**TA 的课整格宽、盖在我的课上面**；
被盖住的那节课没有丢，点这一块打开的就是我自己那节课的详情。
谁的课**只由颜色说**，课名前不挂「TA · 」——四个字换不来一行课名。
网格里的课名走简称、括号里的内容整段去掉（习概 / 高数B / C语言 / 1H-208，
表在 `core/domain` 的 `CourseAbbrev`），详情页和提醒仍是全名。
课表页右上角的心一下就能把 TA 的课收起来。

**开着情侣课表时，我的课统一一个颜色、TA 的一个、两个人同一格都有课的再一个**
（设置 → 情侣课表 → 叠加颜色，从课程色板里挑）。这时我的课不再各是各的颜色：
一屏上先要分出谁的课，我这边十一色轮着来、TA 那边只有一色，反而读不出对照关系。

**周次按双方开学日期自动对齐**，程序自己一周都不猜：TA 没填开学日期时整份不显示。
对方那份文件里的开学日期填错了，用「周次偏移」手动挪。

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
课表、小组件、提醒、ICS、对外接口全经 `ActiveSessionResolver.classesOn` 取数，自动跟着走。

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
   App 内 **设置 → 提醒 → 系统流体云设置** 直接跳到那一页，
   旁边的「流体云」开关副标题也会实时显示当前系统允不允许。
2. `Notification.Builder.setRequestPromotedOngoing()` 这个方法**只有 API 36.1 才有**，
   但请求提升用的常量是公开的（`EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"`），
   所以我们 compileSdk 36 + 直接塞 extra，效果等价，不用赌 36.1 工具链。

非 OPPO 设备、Android 16 以下、或用户自己关掉时，自动退回普通常驻通知，
业务逻辑一行都不重复（`ReminderPresenter` 两个实现）。

## Build / Run

需要 Android Studio 自带的 JBR 21（`java` 不在 PATH 上）：

```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
./gradlew test                    # 全部单测
./gradlew :app:assembleDebug
```

装到手机（ColorOS 会弹一次安装确认，第一次要手动点「继续安装」）：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

版本组合是配对锁死的，别单独升级其中一个：
Gradle 8.14 / AGP 8.12.1 / Kotlin 2.2.20 / KSP 2.2.20-2.0.4 / Compose BOM 2025.10.01 /
haze 1.6.10 / compileSdk 36。理由见 [CLAUDE.md](CLAUDE.md)「环境坑」。

## 测试

204 个单元测试，全部是纯 JVM，跑一次几秒：

```bash
./gradlew :core:model:test :core:domain:test :provider:lzu:test :core:designsystem:test
```

覆盖的都是"错了会很难发现"的地方：

- **周次**：第 1 周 / 中间周 / 最后一周 / 开学前 / 学期结束后
- **weeks 集合**：每周 / 单周 / 双周 / 1-8 / 9-16 / 不连续 / 脏数据
- **ActiveSessionResolver**：无课 / 正在上课 / 课间 / 今日结束 / 本周不上 / 本地覆盖
- **校历**：放假那天没课 / 调休那天上被换过来的课、单双周按那天算 / 网格画在哪一列 /
  小组件什么时候换成明天；兰大校历的每个日期对着原文写的星期几核一遍
- **提醒规则**：需求 §26-§30 逐条钉死，包括「上午有课但下午的课仍按提前 30 分钟」这条反例
- **Diff**：新增 / 移除 / 修改 / 未变 / 手动课程不被删 / 换教室要认成同一节课
- **RemoteMerge**：显示名、颜色、备注、隐藏状态在同步后原样存活
- **解析器**：青果表格结构、rowspan、单双周同格两门课、登录页与"本学期没课"要分得开
- **兰大作息**：十节课的起止时间逐条对着官方页面钉死，防止有人"顺手"改成等差数列
- **教学周反算**：从"本周是第几周"倒推开学日期，含 2026 秋那次真实的偏一周
- **会话罐**：服务端换发 `JSESSIONID` 时要能交回去存，没换时不白写一次 Keystore
- **色板对比度**：三档文字（含三级）4.5:1、控件边界与焦点指示 3:1、
  语义色 `onSolid` 4.5:1、每个课程色上的字 4.5:1。每档文字在**全部文字承载面**上逐一验，
  Light / Dark 各一遍。钉的是门槛不是当前值，换品牌色也得过
- **悬浮条材质**：材质层压在 11 支课程色上合成之后，选中和未选中标签都要 4.5:1。
  这条同时钉住"全局默认的 0.44 在本项目不成立"，免得材质被照着规范调薄
- **顶栏材质**：合成背景换成 canvas / Card / 淡色底块那一组（顶栏不压课程色）。
  这一组的对比度**不是**决定厚度的那个约束——浅色调到 0.30 它仍然是绿的，
  真正决定 0.72 / 0.66 的是"经过的字认不认得出"，那件事只能看。
  所以另有一条测试把 0.72 / 0.66 和 24dp 模糊半径直接钉成常量，
  并钉住"顶栏那一档盖不住课程色"，免得两条条被顺手统一成一个值

这些测试做过**变异验证**——把提醒规则、教学周算法、user-owned 保护分别改坏一次，
确认对应测试真的变红、且红在正确的那几条上。绿灯不等于有效。

## 已知问题

- **ColorOS 会给第三方的精确闹钟加窗口**。实测 `setExactAndAllowWhileIdle` 拿到的窗口
  约等于剩余时间的 75%（34 分钟后的闹钟窗口 26 分钟），而系统日志里明明写着
  `exactAllowReason=policy_permission`——它认了这是精确闹钟然后照样批处理。
  所以提醒的每一次唤醒（出现、每 5 分钟刷新、上课时消失）都走 `setAlarmClock`
  （闹钟级 API，OEM 必须准点，实测 `window=0`）。
  部分系统会因为 `setAlarmClock` 在状态栏显示闹钟图标，**ColorOS 16 实测不显示**。
  设置里可以关掉（设置 → 提醒 → 准点提醒），代价是提醒可能晚十几分钟、显示期间 10 分钟才刷一次。
- **App 被清后台之后收不到提醒**（ColorOS）。没放开自启动的 App，进程一死闹钟就叫不醒它。
  设置 → 提醒 → 后台运行权限 跳到应用信息页，在耗电管理里把「自启动」和「后台运行」都允许。
- 小组件目前只做了两个，尺寸自适应没有细调。
- **ColorOS 桌面不接受一键添加小组件**：`requestPinAppWidget` 会把系统的确认页
  （`AddItemActivity`）开起来又立刻关掉，请求方拿到的返回值仍是 true，组件却没加上。
  已经给两个 provider 配了 `previewLayout`，仍然如此，判断是它家桌面的行为。
  设置里那两个入口在 AOSP 系桌面正常；在 ColorOS 上请长按桌面 → 桌面组件 → Cadence。
- 悬浮底栏的高斯模糊需要 **API 31+**（RenderEffect），更老的系统自动退回接近不透明的纯色。
- **教务会话活不过一晚，只能靠打开 App 时同步**。`JSESSIONID` 空闲几十分钟就失效，
  而兰大 SSO 有图形验证码 + 短信验证，后台静默重登走不通。所以「自动同步」是
  **打开时同步**：进 App 且距上次同步 6 小时以上才跑一次。会话失效时不弹通知，
  设置页那行状态会写「登录已失效」，点学校名重新登录即可。
  真要立刻拉一次：设置 → 点学校名。
- **开学日期首次是猜的（安装当周周一），几乎必然不对**。猜错的表现是整张课表偏一周，
  内容全对只有周次错。没确认过时课表页顶上会挂一条提示，或者去
  设置 → 学期 → 本周是第几周 选一次。
- 登录成功的判据仍是「落回教务自己的页面 + 拿得到 `JSESSIONID`」，没有再回请求一次确认登录态。
  真机跑通同步之前，这条判据算未完全验证。
