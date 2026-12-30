# CLAUDE.md — Cadence

给 agent 看的。人看的现状在 [README.md](README.md)，界面的设计来源是设计库 coloros-ui-kit（项目覆盖在 [docs/设计规范.md](docs/设计规范.md)），
产品需求原文在 [设计需求.md](设计需求.md)（那份是甲方原话，**不要改它**）。

Cadence = 极简、无广告、local-first 的大学课表 App。教务系统只是数据源，不是入口。

---

## 一、不许破坏的不变量

违反这几条等于把项目改坏了，比功能没做完严重。

1. **周次判断只有一处**：`ActiveSessionResolver`（`core/domain`）。
   Timetable / Widget / ReminderEngine / 流体云 全部从它取数。
   任何模块自己写 `week % 2 == 0` 都是错的。
   日期 ↔ 周次的**算术**同样只写在 `TeachingWeeks`（同一个文件），
   resolver 自己也走它；别在 UI 里再算一遍"本周周一"。

2. **学校逻辑不出 provider**：`provider/lzu` 之外的任何文件不许出现
   `lzu` / `jwk` / `academic` / GBK / 兰大页面结构。
   Provider 只吐 `NormalizedSchedule`。搜一下确认：
   `grep -ri "lzu\|jwk\.\|academic/" --include=*.kt app core | grep -v provider` 应当无输出。

3. **remote-owned vs user-owned**：同步只能写 remote-owned
   （officialName / teacher / location / dayOfWeek / periods / weeks）。
   user-owned（displayName / color / note / hidden / override）**任何同步路径都不许覆盖**。
   这条**只有一处实现**：`core/domain` 的 `RemoteMerge`，也只有那一处测试。
   任何"把远端值写进本地"的代码都必须过它，不要在 DAO 里另写 UPDATE 语句绕过去。
   落库修改已有的 course / session 一律用 DAO 的 `update` 原地更新。新增用 `insert`，编号冲突时终止事务。
   保留外键关系及用户覆盖，使用 `RemoteScheduleWriterTest` 在真实数据库中检查。
   教务改了用户覆盖过的那一项时覆盖不动，冲突**不另存**，从覆盖里记下的教务值（`OverrideSeen`：用户就那一项拿主意时
   教务是什么）推出来，只有 `core/domain` 的 `OverrideConflicts` 一处。所以写覆盖走 `ScheduleRepository.setOverride`
   （改了的项顺手记下教务现在的值），别直接 `overrides().upsert` 一个没带 `seen` 的覆盖：覆盖了星期、节次、周次却没记，
   推冲突时当场报错。界面在课表页提示条、“待确认的改动”面板（`OverrideConflictSheet`）、来源页和课程详情。
   单端节次覆盖与调课出现起止倒置时，`SessionOverride.resolvePeriods` 使用本人上次确认的整段节次。同步不改覆盖，选择“保留我的”时才保存整段。

4. **同步不许 delete-all + insert-all**。走 `DiffEngine`，产出
   Added / Removed / Changed / Unchanged。解析失败先保留本地，绝不先清库。
   读本地、比对、落库在同一个事务里（`RemoteScheduleWriter.commit`），别把比对挪到事务外：
   两次同步赶在一起时，后一次会拿着过期的结果落库。

5. **手动课程（`sourceId = "manual"`）永不被远端同步删除。**

6. **淡化/隐藏只是显示**。非本周课程无论显示与否，都不能进入
   下一节计算 / Widget / 提醒 / 流体云。

7. **课表不按真实时长比例绘制**，等高节次格子。作息表来自
   `PeriodDefinition`，不许把 45 分钟、"两小节一堂课" 写进核心模型。

8. **weeks 是任意周次集合**（`WeekSet`，内部位集），不是 startWeek+endWeek。

9. **学校账号密码仅经设备 Keystore AES-GCM 加密保存在本机**，用于移动端接口自动登录；
   Cookie、token 同样加密保存。用户开启云端备份时，这些凭据随备份用加密密码整体加密；未完成的充值请求不进备份。系统备份与设备迁移排除整个认证文件，退出登录删除账号密码与会话。
   日志里**永不**出现 Cookie / token / 完整认证 header。`ProviderLog` 已做脱敏，走它。

    普通文件备份通过 `ScheduleBackup.exportTo` 在单次事务中按主键分页导出，先写私有临时文件，再写文档提供方。
    导入通过 `prepareImport` 逐条暂存各表，`restore` 在单次事务内按外键顺序写入，随后刷新小组件和提醒。
    调用方负责关闭 `PreparedImport`。普通备份不含凭据。每个对象最多 256 个字段，字段名最多 256 个字符。每条记录的读取预算为 16,777,216 个字符，整份文件不设固定上限。
10b. **开学日期是猜的，直到用户确认**。首次启动只能拿"安装当周的周一"当开学日期，
    而它几乎必然不对——错了整张课表偏一周，课程、教室、节次全对，只有周次错，
    极难自己发现。`CadenceSettings.semesterConfirmed(firstMonday)` 返回 false 时，课表页顶上必须显示提示。
    用户修改开学日期或选择“本周是第几周”后记录开学周的周一。普通备份导入前通过 `bindLegacyConfirmation` 将旧版确认状态关联到原学期。
    **别为了"干净"把那条提示去掉**，也别去猜一个更聪明的默认值——教务页面上没有开学日期。

10a. **总周数只扩不缩**：同步后若课表排到的最大周次超过 `totalWeeks`，把它顶上去
    （`SemesterFit.lastWeekOf` + `RemoteScheduleWriter.growTotalWeeks`）。不做的话那几周的课
    存在但翻不到——真实课表排到第 19 周，而默认是 16 周。开学日期**不要**自动改，
    程序没有判断依据。

    手动课程和周次覆盖也在写入事务内调用 `ScheduleRepository.growTotalWeeks`。备份恢复时逐条统计排课和本地覆盖的末周，旧备份缺少学期时与首次初始化共用 `ensureSemester`。
    学期编辑用 `saveSemester` 按字段保存，校准本周用 `setSemesterStart`，保留打开面板后同步扩展的周数。
    同步补发的课程或排课编号通过 `RemoteMerge` 原地更新，仅编号变化时不提示调课。
10c. **同步只在前台做**（`ForegroundSync`，打开 App 且距上次同步 ≥6 小时）。
    课表同步前通过 `SchoolAccounts` 更新认证；校园卡复用有效会话，学校明确拒绝会话时仅重新认证一次。
    认证写入与退出共用来源锁；同步网络读取使用独立同步锁，写库前核对账号代次，退出后的旧请求不得恢复数据。
    校园卡令牌、账户信息和近期余额仅在内存中复用，退出和重新登录时清除，返回结果前核对账号代次。
    充值请求与支付地址按来源和校园卡账户标识隔离，经本机 Keystore 加密保存；创建请求关闭连接自动重试并只发送一次，未知状态不自动重发。支付返回只触发查询，Minto 依据学校真实充值记录记账。
    `RechargeHistory` 从订单创建日开始分段核对完整流水。学校时间精确到秒，同账户在创建当秒及之后的同额充值均阻止再次付款。类别未知的同额入账会暂停核对，不计入充值回执。流水编号和 Minto 已确认的回执随原请求加密保留。自动清除要求完整查询学校流水且所有匹配记录都已由 Minto 确认。用户也可手动确认。清除前检查账户代次和订单快照。
    自动登录失败后标记认证失效，等待用户重新输入；不循环重试，不增加后台定时任务。

10. **同步落库后必须走同一条后处理链**（`SchedulePostCommit`）：
    刷新状态 → 更新 Widget → 取消旧提醒 → 重算 → 排新提醒。少一步就会出现
    "调课了但还按老时间提醒"。`SyncCoordinator` 里拉到课表之后的写库和后处理包在
    `withContext(NonCancellable)` 里：设置页的协程离开页面就取消，拆开的话课表写进去了、后处理却没走。

11. **放假与调休只在 `ActiveSessionResolver` 里判**（`classesOn`、`isWorkday`、`partnerGrid`）。
    教务课表按「第几周星期几」排，不跟着调休改；校历由 provider 的 `calendarAdjustments()` 给出
    （兰大在 `LzuCalendar`），resolver 据此让放假那天没课、调休那天上被换过来那天的课
    （**周次按那天算**）。网格、小组件、提醒、ICS、对外接口全经它取数，别在别处再判一遍节假日。
    **叠加上来的 TA 的课也走同一张校历**：对方那份文件里只有「第几周星期几」，
    节假日它自己也推不出来，所以 `partnerGrid` 同样按校历落格。

12. **界面只有一个设计来源：设计库 coloros-ui-kit**（全局 DESIGN.md 第 1 章，v0.2.0 起）。
    页面用库的组件（顶栏、卡片分组、悬浮底栏、面板、对话框、弹出菜单、按钮、分段按钮、步进器、开关、输入框、滚轮、空状态），
    颜色 / 字号 / 间距 / 圆角 / 动效取库的 token。**库里缺的通用件先补进库**（写 spec、参数进 token）再在这里用，
    不在项目里另起一套。`core:designsystem` 只剩两件事：把库的 token 映射成语义名
    （`CadenceColors` / `CadenceType` / `CadenceGap` / `CadencePadding`），和课表域的内容
    （课程色板、色板选择器、课程块的按压反馈 `cadenceClickable`）。Material3 和 haze 已删，别加回来。
    **主题色是 COUI 蓝**（`CadenceThemeColor`，和启动图标同一路蓝），**每屏只点一处**：课表页是「今天」那一列，
    其余只有控件选中态和可点文字。课程块、标题、图标主体不许用它。
    **课表网格是项目覆盖**：平铺白底、等高格子、12 / 10 两档字、非本周空心块，都写在 `docs/设计规范.md`。

13. **计划不算课**（`PlanItem`，v0.3.0 起）。计划按真实日期存在自己的表里，`Schedule` 和 `ActiveSessionResolver` 的取课逻辑不知道它：
    不进 `classes` 接口、提醒、小组件、情侣课表和 ICS，拾笺判断「在不在上课」、宿舍 HA 定闹钟都不受影响，校历也不挪它。
    别为了省事把计划存成手动课程（`events` 那条路）：那样它就成了课，还只能落在节次上。
    **本人的决定别的应用盖不掉**，只有 `PlanRepository.applyFromApp` 一处：本人改过内容或勾了完成的，写入它的应用再写、再删都不动，结果报 `kept`。
    一批写入在一个事务里，所以 NanoMuse 排一周要么全进要么全不进。落不到节次格子上的计划也必须看得到（星期表头下面那一行），别让它消失。

---

## 二、模块与依赖方向

```
:app ──────────────► 全部（UI / Widget / 提醒展示 / DI 装配）
  :core:designsystem   设计库之上的一层：语义色 / 字号 / 间距（映射到库的 token）+ 课程色板与课表域组件
    └ api 依赖 click.erikaalk.coloroskit:kit   设计库，includeBuild（和本仓库并排放在 code/ 下）
  :core:data           Room · DataStore · Repository · Sync 编排 · Keystore
  :core:domain         纯 Kotlin：Resolver · DiffEngine · ReminderPlanner · 调色分配
  :core:model          纯 Kotlin：实体与值类型，无依赖
  :provider:api        SchoolProvider 接口 · NormalizedSchedule · Registry
  :provider:lzu        兰大实现（OkHttp + Jsoup + CAS/WebView 认证）
```

依赖只许自上而下：

- `core:model` 谁都不依赖。
- `core:domain` 只依赖 `core:model`（**纯 JVM 模块，不许引 android**，这样单测跑得快）。
- `core:data` 依赖 model / domain / provider:api，**不依赖 provider:lzu**。
- `provider:lzu` 只被 `:app` 引用，在 `CadenceGraph` 里注册进 Registry。
- `core:designsystem` 只依赖 model（要认识课程色枚举）和设计库，不碰 data。

DI 用手写容器 `CadenceGraph`（`app/di`），不上 Hilt——Glance Widget、Worker、
BroadcastReceiver 都能直接 `applicationContext.graph` 拿到，够用且没有注解处理开销。

## 三、环境坑（踩过的，别再踩）

- **Java 不在 PATH**。用 Android Studio 自带的 JBR 21：
  `export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"`。
  没写进 `gradle.properties`（那样仓库就绑死这台机器了）；Android Studio 自己用内置 JDK，不受影响。
- **`local.properties` 里的 `sdk.dir` 用正斜杠**：`C:/Users/.../Android/Sdk`。
  写反斜杠要双写转义，一漏就变成 `C:UsersXxx`，报的却是"SDK location not found"。
- **在 Claude Code 的进程树里跑 Gradle 会失败**，报
  `java.io.IOException: Unable to establish loopback connection`。
  根因不是 Gradle：JDK 21 的 `Selector.open()` 在 Windows 上走 AF_UNIX 域套接字，
  而这个进程树里 AF_UNIX 的 `connect` 被拦（bind 能过、connect 报 EINVAL），
  于是任何 NIO Selector 都开不了，守护进程自然连不上。
  `dangerouslyDisableSandbox` 和 `--no-daemon` 都解决不了，限制在整个进程树上。

  **先试这个**（2026-09-22 实测可用，`test` + `:app:assembleDebug` 四十秒）：把 AF_UNIX
  的临时目录指到 `C:\Windows\Temp`，Selector 就开得起来，不用出进程树。

  ```bash
  export JAVA_TOOL_OPTIONS='-Djdk.net.unixdomain.tmpdir=C:\Windows\Temp'
  ./gradlew test :app:assembleDebug --console=plain
  ```

  不灵再退到下面的 WSL。

  **在 WSL 里构建**（2026-09-01 起唯一可靠的办法；v0.2.0 工具链换代之后，WSL 那边的 SDK 和 Gradle 缓存没跟着装，
  设计库也得放在 WSL 看得到的并排位置，**这条路没重新验证过**）。WSL2 是另一台虚拟机，
  不在这个进程树里。Arch 那个 distro 有 JDK 17（正是项目 `jvmTarget`）、
  `~/Android/Sdk`（含 android-36 + build-tools 36）和 Gradle 8.14 的 wrapper 缓存：

  ```bash
  wsl -d archlinux -- bash -lc 'cd /mnt/c/Users/Thinkbook-16p/Workspace/code/Cadence
  cp local.properties /tmp/local.properties.win
  trap "cp /tmp/local.properties.win local.properties" EXIT
  printf "sdk.dir=/home/erika/Android/Sdk
" > local.properties
  ./gradlew :app:assembleDebug test --console=plain'
  ```

  `local.properties` 里的 `sdk.dir` 是 Windows 路径，**在 WSL 下必须换成 Linux SDK**，
  而且 `sdk.dir` 压过 `ANDROID_HOME`，设环境变量没用。用 `trap` 保证换回来，
  否则 Windows 侧和 Android Studio 就构建不了了。跨 `/mnt/c` 大约 3 分钟。

  ~~用 WMI（`Win32_Process.Create`）把构建脱出进程树~~ —— 2026-08-31 之前能用，
  现在 `Create` 返回 `rc=0` 和一个 PID，**但那个进程什么都不产出**；`schtasks` 也是
  exit 255。别再往这两条路上花时间了。
- **没有全局 gradle**，只有 wrapper。Gradle 9.7.1 的发行包已在
  `~/.gradle/wrapper/dists` 缓存，别单独升级 wrapper 版本，会重新下 200MB+。
- **版本配对锁死，别单独升**：Gradle 9.7.1 / AGP 9.4.1 / Kotlin 2.4.20 / KSP 2.3.12 /
  Compose BOM 2026.09.00，**和设计库同一代**——它是 includeBuild 进来的，两边 AGP 不一致插件会被加载两次。
  升级跟着设计库一起升（它的 CLAUDE.md 写着当前版本）。v0.2.0（2026-09-25）从 AGP 8.12 / Kotlin 2.2 整组升上来。
  AGP 9 内置 Kotlin：Android 模块**不要再 apply `org.jetbrains.kotlin.android`**，
  根工程 `apply false` 只是为了把 KGP 顶到上面那个版本；KSP 2.3 起版本号和 Kotlin 脱钩。
- **设计库要和本仓库并排放在 `code/` 下**（`../coloros-ui-kit`）。`settings.gradle.kts` 从根目录往上找，
  所以 `.claude/worktrees/<名字>/` 里的 worktree 也能构建；找不到会直接报错说放哪。
- **compileSdk 37 / targetSdk 36 / minSdk 26**。compileSdk 跟设计库；targetSdk 没动，行为变更另议。
- 连着的测试机是 **PJZ110（一加 Ace 3 Pro）**，2026-08 时是 ColorOS 16 / Android 16，现在是 ColorOS 17 / Android 17；
  ColorOS 材质只有它上面看得到（模拟器上全是回退实色）。材质由设计库按机型选，小米 / 红米是澎湃玻璃。
  `adb` 在 `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`，不在 PATH。
- **Git Bash 会把 `adb` 的设备侧路径当本地路径转换掉**：
  `adb shell pm install /data/local/tmp/x.apk` 会变成 `C:/Program Files/...`，
  报 `Can't open file`。前面加 `MSYS_NO_PATHCONV=1`。但加了之后 `adb push` 的**本地**路径
  又得写成 Windows 形式（`C:/Users/...`），写 `/c/Users/...` 会 `cannot stat`。
  两边路径风格不一样，别只改一处。
- **量性能别只看 debug 包**。debug 包（可调试、走 JIT）的 Compose 在 PJZ110 上慢好几倍：
  同样翻八次周，滑动中超出帧预算的帧 debug 64 个、release 6 个（2026-09-23，v0.1.25 改动之前）。
  对照时用 debug 密钥临时签 release（`-Pandroid.injected.signing.store.file=<~/.android/debug.keystore>`、
  口令和别名都是 `android` / `androiddebugkey`），签名相同能直接覆盖装、数据不丢；
  装完 `adb shell cmd package compile -m speed-profile -f click.erikaalk.cadence` 模拟商店装完的状态。
  `assembleRelease` 的 lintVital 正常运行；系统设备迁移包含业务设置并排除设备密钥绑定的 `cadence_auth.xml`。
  帧数据用 Perfetto 录（`atrace_apps: "click.erikaalk.cadence"`），`dumpsys gfxinfo` 分不清卡在哪一步。

## 四、兰大教务：实测事实（2026-08-28）

不要凭博客改这一段，要改先自己 curl 一遍。

- 教务：`https://jwk.lzu.edu.cn/academic/` —— **青果教务系统**，页面 **charset=gbk**，
  会话 cookie 是 `JSESSIONID`（`Path=/academic`）。
- 认证：所有 `/academic/*` 未登录一律 302 到
  `https://sso.lzu.edu.cn/login?service=...`，**CAS**。
- **SSO 挂着瑞数（Riverstat）动态防护**：登录页里有 `$_ts` 脚本，会下发
  `Xe55AOmFUkw7O` cookie，纯 HTTP 客户端**无法**完成登录。
  → CAS 网页认证需要 WebView；移动端 API 使用独立的账号密码认证协议。
- **教务域本身没有瑞数**（`grep -c '$_ts'` = 0）。因此拿到 `JSESSIONID` 之后
  完全可以交给 OkHttp 拉数据，不需要后台隐形 WebView。
- **登录后的首页是 `/academic/index_frame.jsp`，是个 frameset**，菜单在子 frame 里。
  别拿猜来的路径去试（`index.jsdo` 这类）：不存在的路径会 302 进
  `login/lzu/loginIds6Valid.jsp`，而那个入口会重新走一遍 SSO（`j_sso_security_check`），
  **把手上有效的会话冲掉**，最后兜回 sso —— 表现是"明明已登录，同步却说登录已失效"。
- **跳转链上要接 `Set-Cookie`**：青果登录链中途会换会话，全程只发最初那个 cookie 的话，
  后面几跳服务端当你没登录。cookie 罐（`SessionJar`）**要贯穿整次抓取**——一次同步要翻
  好几页才摸到课表，每页都从原始会话重开的话，第二页就又拿回旧的了；
  换发的会话还要经 `onSessionRefreshed` 存回 Keystore，不然下次同步照样拿作废的那个
  （表现是"刚同步过，一会儿又说登录失效"）。
- 个人课表页：`/academic/manager/coursearrange/showTimetable.do?id=…&yearid=…&termid=…`
  `&timetableType=STUDENT&sectionType=BASE`。三个 id 都是动态的，**拼不出来**；
  入口按钮的地址还是 JS 拼的，`<a href>` 抓不到，靠 `timetableUrlsIn` 从源码正则捞。
- **课表是「大节课表」，解析有四个坑**（都已处理，别改回去）：节次格是
  「第1节 08:30 ⋮ 09:15」，不抠掉时间就会读成「1-15 节」；每格末尾有一行「讲课学时」，
  不滤掉会变成一门课、还会挤错同格第二门课的字段；课名裹着 `<<…>>;学分`；
  **连排两小节是重复两行、不是 rowspan**，要合并。
- **课表页是 `<table class="content_tab">` 套着 `<table id="timetable">`**。
  Jsoup 的 `select("tr")` / `select("th, td")` 是**递归**的，直接用会让外层表格也
  "看得见"星期表头、还排在前面被选中，外层单元格再把列索引顶偏 3 列——课全排错天、
  表头行被读成课名。解析器只用直接子行 / 直接子单元格（`directRows` / `directCells`），
  别改回 `select`。
- **作息是 12 节**，第 11 节（20:50）真的会排课。另外页面上「中午1节」12:20 和
  「中午2节」13:25 不在 1-12 编号里。跳过空白和午间说明，检测到中午课程时停止导入并保留原课表。
- 调试版「解析诊断」先清除旧副本，仅通过本次请求的 `onDiagnosticPage` 保存当前账号的网页到
  `filesDir/last-schedule.html`。正式版和常规同步不保存网页。取法：
  `adb exec-out run-as click.erikaalk.cadence cat files/last-schedule.html > x.html`
  （`run-as` 降权后写不了 `/sdcard`，别用重定向 + pull）。
- **教务按"排课记录"逐条列**：同一格里可能出现同一门课的两段，只有周次不同
  （形势与政策(1) 周四 3-4 节：一段第9周、一段第11周）。解析器把同天同节次、
  同地点同教师的合成一条、周次取并集；**地点或教师不同就不合**，那是真的两次安排。
- 周次写法：`4-19周全周` / `5-19周单周` / `1-18周双周` / `第9周`。
  别用"逐个删修饰词再 parse"那套——删完剩 `4-19全`，`WeekSet.parse` 整串匹配不上，
  会**静默**退化成默认 1-16 周。
- 未登录状态下**无法枚举接口**：任意不存在的路径也会 302 到登录页，
  404/302 区分不出端点是否存在。所以 `LzuScheduleFetcher` 采取
  **先抓菜单、按链接文字找课表入口**，找不到再退回已知候选路径，
  而不是硬编码一个猜来的 URL。
- 登录态失效的判别：请求 `/academic/*` 拿到 302 且 Location 指向 `sso.lzu.edu.cn`。
- **教务生成的 CAS `service` 参数是 http，不是 https**（它在反代后面，按自己看到的 scheme 拼）：
  用 https 打开 `loginIds6Valid.jsp` 也会跳到
  `sso.lzu.edu.cn/login?service=http%3A%2F%2Fjwk.lzu.edu.cn%2F…`。
  认证通过后 CAS 就往 `http://…/loginhandler?ticket=…` 回跳，**Android 9+ 默认禁明文**，
  这一跳报 `ERR_CLEARTEXT_NOT_PERMITTED`，ticket 没人消费 = 登录等于没做。
  `LoginActivity` 因此在 `shouldOverrideUrlLoading` 里把主框架的 http 导航升级成 https
  （只升默认端口）。**别改成开 `usesCleartextTraffic` 或 network-security-config 白名单**：
  `http://jwk.lzu.edu.cn` 服务端本来就 301 到 https，升级后教务后端看到的 scheme 不变，
  ticket 校验照过。
- **教务的 `JSESSIONID` 是 `Path=/academic`（HttpOnly）**，不是 `Path=/`。
  从 WebView 收 cookie 必须用带路径的地址查（`CookieManager.getCookie("https://jwk.lzu.edu.cn")`
  按 path 匹配拿不到它），否则登录成功也存不下会话。
  `sso.lzu.edu.cn` 上另有一个同名 `JSESSIONID`，收集时只收 `cookieDomains` 内的域，
  别让它盖掉教务那个。查询集合见 `LoginActivity` 的 `cookieQueryUrls`（有单测）。
- **会话失效的判据只有「Location 指向 `sso.lzu.edu.cn`」这一条**，别再加
  「路径含 `/login`」：登录入口 `/academic/login/lzu/loginIds6Valid.jsp` 就在教务域里，
  已登录的会话经过它是正常跳转，算成失效会让同步在第一跳就死掉（v0.1.6 修的就是这个）。
  判定在 `LzuHttp` 的 `isAuthRedirect`，有回归测试钉着。
- **校历（放假调休）要每年手动补**：教务处每年 7 月发下一学年校历
  （`jwc.lzu.edu.cn/jiaowufuwu/xiaolianpai/`，页面挂瑞数，curl 和内置浏览器都拿到空页，
  Playwright 能开），「节假日安排」一段写着哪天放假、哪天上哪天的课。抄进 `LzuCalendar`，
  `LzuCalendarTest` 对着原文里写的星期几核一遍。校历只写到国务院当年已公布的安排，
  2026-2027 学年第二学期和元旦调休要等国务院 2027 年放假安排（往年 11 月前后）出来再补。

## 五、OPPO 流体云：实测事实（2026-08-28）

- **ColorOS 16 的流体云已直接对接 Google 原生 Live Updates**（Android 16）。
  遵循 `Notification` 的 promoted-ongoing 规范即可上流体云，
  **不需要 OPPO 私有 SDK、不需要白名单、不需要 identifier/event code 审核**。
- API 事实（从本地 `android.jar` javap 出来的，不是文档抄的）：
  - `android-36`：有 `setShortCriticalText`、`Notification.ProgressStyle`、
    `FLAG_PROMOTED_ONGOING`、`hasPromotableCharacteristics()`、
    `NotificationManager.canPostPromotedNotifications()`。
  - `setRequestPromotedOngoing(boolean)` **只在 android-36.1 才有**。
  - 但常量是公开的：`EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"`，
    `ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS = "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"`。
  - → 所以我们 compileSdk 36 + 直接塞这个 extra，效果等价，且不用赌 36.1 工具链。
- 清单里要声明 `android.permission.POST_PROMOTED_NOTIFICATIONS`（普通权限，不用运行时申请）。
- 通知必须 ongoing、channel 不能是 IMPORTANCE_MIN、不能用 custom view / colorized。
- 展示层抽象在 `ReminderPresenter`，两个实现：`LiveUpdatePresenter`（API≥36）与
  `StandardNotificationPresenter`。**ReminderEngine 不许直接碰通知 API。**

### 真机验证过的四条（2026-08-29，PJZ110 / ColorOS 16）

1. **ColorOS 有一个逐应用开关，新装应用默认关闭**：设置 → 通知与状态栏 → Cadence →
   「流体云显示实时活动」。关着时通知照常显示、只是不进胶囊，
   `NotificationManager.canPostPromotedNotifications()` 返回 false。
   打开后系统立刻给通知加上 `FLAG_PROMOTED_ONGOING`，胶囊出现。
   设置页那行「系统流体云设置」就是跳这里用的，别删。
2. **不要拿 `canPostPromotedNotifications()` 当发通知的硬门槛**。平台的设计是
   "应用请求提升、系统决定给不给"，没提升时那条通知照样以普通常驻通知显示。
   拿它当门槛只会让开关没打开的用户连普通提醒都收不到。它只该用来显示状态。
3. **通知必须 `VISIBILITY_PUBLIC`**（要在锁屏上显示），`ProgressStyle` 可以带，不影响提升。
4. **ColorOS 会给第三方的 `setExactAndAllowWhileIdle` 加窗口**：约等于剩余时间的 75%，
   打盹时每应用约 9 分钟只放行一次。2026-09-02 真机上的表现：胶囊 15 分钟不刷、
   进度条不动、上课了还挂着「0 min」。所以提醒的**每一次唤醒**（出现、刷新、消失）
   都走 `setAlarmClock`，每到整分钟刷一次（胶囊里的 `setShortCriticalText` 是固定文字，系统不替它走时）；
   只有用户关了「准点提醒」才退回 `setExactAndAllowWhileIdle`，那条路 `REFRESH_IDLE_MINUTES = 10`，**别调小**，
   胶囊也改写上课时间（`chipText`）。通知必须带 `setOnlyAlertOnce`，否则每分钟响一次。
   另外通知带 `setTimeoutAfter` 到上课那一刻，由系统撤——App 醒不过来也不会挂着。
   精确闹钟靠 `USE_EXACT_ALARM`（13+ 自动授予），不是 `SCHEDULE_EXACT_ALARM`。
5. **没放开自启动的 App，进程被清掉之后闹钟叫不醒它**。表现是「只有 App 在后台
   或小组件正好刷新时才有提醒」。这是 ColorOS 策略，代码绕不过去：设置里那行
   「后台运行权限」跳应用信息页，让用户在耗电管理里把自启动和后台运行放开。
6. **流体云的展开卡片只画标题、倒计时和进度条**，`contentText` 那行被倒计时顶掉
   （HyperOS 也一样）。所以地点拼在标题里，不要只写在正文。

### 在这台设备上装包

ColorOS 会拦 adb 安装、弹 `com.oplus.appdetail/.InstallGuideActivity` 等人点「继续安装」，
`adb install` 会挂住、`pm install` 报 `Failure [-99]`。首次安装需要点一下那个按钮
（`uiautomator dump` 找到坐标再 `input tap`）。**同签名的后续覆盖安装不再弹**，
`adb shell pm install -r -t /data/local/tmp/xxx.apk` 直接过。

## 六、情侣课表：轻屿课表的交换格式（2026-08-31 读源码）

对象用**轻屿课表**（[Mutx163/mikcb](https://github.com/Mutx163/mikcb)，Flutter）。
两边通过一个共享的坚果云 WebDAV 目录交换课表，**没有服务器，也不共用账号**。
下面每一条都是从对方源码里读出来的硬要求，改坏了不报错，只会让对方"什么都没拉到"。
要改先自己去读 `lib/services/transfer_package.dart` 和 `data_transfer_service.dart`。

- 路径全部照抄对方默认值，**别为了好看改名**：
  `https://dav.jianguoyun.com/dav/` + `/Apps/qingyu-couple/` +
  `couple-slot-1.mikcb` / `couple-slot-2.mikcb`。我写自己的槽、读对方的槽。
- **两台设备必须选不同槽位**。选重了不会报错，而是各自覆盖对方的文件、
  再把自己的课表当成"TA 的课表"读回来——看着一切正常，只是两个人的课一模一样。
  所以槽位在设置里是显式选的，不给默认猜。
- `.mikcb` 就是 UTF-8 JSON。顶层 `app` 必须 `mikcb`、`schemaVersion` 必须 1。
- **`settings` 必须存在且是对象**。对方拉情侣课表走 `parseBackupJson`，
  它对列表宽容、对 settings 不宽容。
- **不能带 `backupType: "full"`**，会被判成整包备份直接拒收
  （`partner_import_requires_single_profile`）。
- **八个列表键全给上**（`courses` / `tasks` / `scheduleItems` / `exams` /
  `timeSchemes` / `scheduleDateRules` / `locationTimeGroups` / `profiles`，空数组也算）。
  情侣那条路不查，但对方"从文件导入"走的 `TransferPackage.decode` 少一个键就整包拒收。
- **`settings.semesterStartDate` 是毫秒时间戳**，不是 ISO 字符串。
- **周次以 `customWeeks` 为准**：对方的 `Course.isInWeek` 只要它非空就完全忽略
  startWeek/endWeek/单双周，最后再扣 `suspendedWeeks`。顺序反了会让"某周单独停课"
  的课照常显示。任意周次集合因此能无损过去，`WeekSet` 不用降级。
- `teacher` / `location` / `startTime` / `endTime` 在对方是**非空 String**，
  给 null 那条课整条解析失败，没有就给空串。
- **节次不带过去也不照抄回来**。对方多半是另一所学校，「第 3 节」两边不是同一段时间。
  导出时按我的作息填 `startTime`/`endTime`，导入时用
  `PeriodSchedule.periodsCovering` 按时间重新落格。
- **周次对齐走日期，不走偏移量**：从对方的 `semesterStartDate` 推出他的第 1 周周一，
  再和我的周一比。对方没填开学日期就整份不显示——猜一个偏移会让整张表悄悄错开一周，
  正是不变量 10b 说的那种错法。设置里那个「周次偏移」是**用户自己挪的**（默认 0），
  只为救「对方那份文件里的开学日期填错了」，程序仍然一周都不猜。
- **TA 的课也走我的校历**（`partnerGrid`，v0.2.2 起）：放假那天不画、调休那天画的是
  被换过来那天的课，而且画在调休那一列（`PartnerGridEntry.day`，不是 `session.dayOfWeek`）。
  对方那份文件里没有节假日（`scheduleDateRules` 是换作息用的），推不出来，两边只能共用一张校历。
- **TA 的课盖在我的课上面**（`partnerCover`，v0.1.22 起）。撞车时**不并排分车道**
  ——并排会把两边一起挤成半格宽，课名截成「计⋯天⋯」；也不再是"撞车那节不画、
  改点一个角标"，那样看不出 TA 这节上的是什么。盖住之后底下那节靠**点击**进详情，
  所以 `PartnerBlock` 的 `onClick` 必须一直接着 `covered.firstOrNull()`，别改回不可点。
- **开着情侣课表时，我的课统一一个颜色**（`CoupleColors`）：三个色都是课程色板下标，
  存在 `CoupleSettings`。别改回"我的课各自课程色 + TA 一律粉"——那样一屏上分不出谁的课。
- 编解码只有一处：`core/domain` 的 `MikcbFormat`，测试也只有那一处。
  网络与凭据在 `core/data` 的 `CoupleRepository`。
- WebDAV 应用密码经 Keystore 加密存在 `AuthStore.putSecret`。
  WebDAV 每次请求都要重发密码，
  协议没有换 token 这一步。存的只该是网盘的**应用密码**，不是网盘账号密码。

**导出的 .ics 也要能被它导入**（v0.1.16 踩过，表现是「未识别到可导入课程」）。
旧版 `lib/services/ics_import_service.dart` 和 Kotlin 版 `pages/import/IcsImportModel.kt` 都读取 WakeUp 的节次、地点和教师。

- `DESCRIPTION` **第一行必须是「第 N-M 节」**，它只拿第一行去匹配
  `第\s*(\d+)\s*-\s*(\d+)\s*节`，匹配不上整条丢掉。
- 第二行地点、第三行教师。两项都有时保留原文，和事件的 `LOCATION` 一起判断顺序。
  轻屿会先过滤空行，缺一项时在另一项前写 `地点：` 或 `教师：`。备注各行以 `备注：` 开头，避免占据地点和教师的位置。
- 周次靠 `RRULE` 的 `UNTIL` 和 `INTERVAL` 还原，不是靠事件条数。
  逐周展开会变成 N 门只上一周的同名课，所以 `IcsExport` 把上课日期压成等差段
  （公差 1 或 2），压不成一段的拆成几条事件。
- `DTSTART` 用 UTC（结尾 `Z`）没问题，它认。

**小米超级岛要审核**（2026-08-31 查 dev.mi.com《小米超级岛 · 接入流程》）：
要在开发者平台提交场景、上传 APK 做线上验证、通过后才拿到正式权限，还有 7~15 天灰度。
所以 Cadence 不打算上小米的岛——对象继续用轻屿课表，两边靠上面这套格式对接。
OPPO 那边是 Android 16 原生 Live Updates，不需要这一套，见第五节。

## 六点五、NanoMuse 排计划（v0.3.0 起）

NanoMuse 的 Runtime 在 rocky33 上，Cadence 只把数据存在手机上，所以走手机通道：Runtime 的 `cadence_week`、`cadence_plan` 工具
（NanoMuse 的 `nanomuse/personal/cadence.py`）→ 设备 WebSocket 的 `cadence` 操作 → 手机上 NanoMuse 的 `CadenceBridge.kt` → 本仓库的 `ScheduleShareProvider`。
接口约定在 [docs/对外接口.md](docs/对外接口.md)，**列只许在末尾加**。这条路锁屏、无障碍关闭都能走，只要手机连着 Runtime；
ColorOS 不让后台拉起 Cadence 时查询返回 null，NanoMuse 那边如实报错。手机上 NanoMuse 要在设备页授权（READ / WRITE_SCHEDULE）。

## 七、跑起来

设计库要和本仓库并排放在 `code/` 下（`../coloros-ui-kit`）。

```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
export JAVA_TOOL_OPTIONS='-Djdk.net.unixdomain.tmpdir=C:\Windows\Temp'   # Claude Code 沙箱里要，见第三节
./gradlew :core:domain:test          # 纯逻辑单测，最快，改核心逻辑必跑
./gradlew test                       # 全部单测
./gradlew :app:assembleDebug
"$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe" install -r app/build/outputs/apk/debug/app-debug.apk
```

## 八、改动纪律

- 更新记录统一写在根目录 `CHANGELOG.md`，开发期间置顶「未发布」，发布时补版本和日期。README 维护当前功能、用法、升级提示和下载入口。
- 从 v0.4.0 起公开 APK 使用 Cadence 专用正式证书。发布前核对签名和历史正式版一致，资产名固定为 `Cadence.apk`，供首页的最新版本下载链接使用。
- 加了测试就把对应修复改回去跑一遍，确认它真的红——绿灯不等于有效。
- 界面改动先看全局 `DESIGN.md` 和设计库的组件，再看 `docs/设计规范.md` 的项目覆盖，别自己发明第二套。
- 动了和轻屿课表互通的格式，先回去读第六节；那些约束在编译期一条都拦不住。
- **数据库升版本必须写迁移**（`CadenceDatabase.MIGRATION_*`，加进 `create`），**不许用 `fallbackToDestructiveMigration`**：
  那会清掉整张课表和用户的设置。迁移在 `DatabaseMigrationTest` 里测：按旧版的建表语句建库、用 `CadenceDatabase.create` 打开，
  Room 会拿新表结构核对一遍。`exportSchema = false`，旧版建表语句从当时生成的 `CadenceDatabase_Impl` 里抄。
  升了版本之后旧版 App 打不开新库，回不去，写进更新记录。
- **十六进制只在 `CadencePalette.kt`（`internal`），而且只剩课程色板**。中性色、主题色、错误色一律取设计库，
  `CourseColorContrastTest` 的「界面的中性色和主题色全部来自设计库」钉着。第二处是 `app/src/main/res/values*`
  下的三个颜色资源（窗口底色、小组件预览底、小组件强调色），那是设计库 token 的 XML 镜像，改一处要改两处。
  业务代码只消费语义角色，不许临时调 Alpha 造状态色。
- 改了课程色板跑 `:core:designsystem:test`：每个课程色上的字、非本周空心块上的字都要 4.5，
  **按合成后的颜色算**（库的文字色是黑 / 白叠透明度，空心块是 12% 的课程色）。
  空心块上的字因此用正文色：次要色压在浅色的褐上只有 4.46。
- **设置、详情是灰底白卡**（库的卡片分组），66% 的分组不写标题；**面板里放卡片要传 `grouped = true`**，
  否则白卡放在白面板上看不出分组。卡片之间靠间距分开，不画线、不加阴影。
  输入框自己带下划线，别放进卡片行（会和行间分割线叠成两道），放进 `CoCard`。
- **功能多就分层**：一个来源的登录与同步、隐藏课程、上课提醒、情侣课表、添加课程各是一个二级页（`SubPage`），
  设置首页只显示当前值，别把它们摊回首页。二级页盖在主界面上，底下那层要 `clearAndSetSemantics`，
  覆盖层吃掉没人要的手势（`SubPageLayer`）。
- **隐藏的课只能从“设置 → 隐藏课程”恢复**：它不画在网格上，详情面板点不到。隐藏 / 恢复一律走
  `CadenceGraph.setCourseHidden`（App 级作用域 + 后处理链），别在页面里直接调 `repository.setHidden`。
  课程详情面板只记 session id、每次从最新课表取内容，别改回存 `EffectiveSession` 对象——
  那样面板里改的东西不刷新，拨了隐藏开关仍显示关。
- **别的应用加的活动按应用和名字并成一门课**（`ScheduleRepository.putExternalEvent`，测试在 `ExternalEventsTest`）：
  一次活动的 session ID 固定是 `ext:<包名>:<外部 ID>`，对外接口的 `class_id` 由它拼成，别改；
  课程 ID 是 `ext:<包名>#<名字>`。把 session 挪到别的课用 `SessionDao.update` 保留本地覆盖。
- **库组件之外自己画的可点元素走 `Modifier.cadenceClickable`**，别裸用 `clickable`：
  它给按压 12% 和焦点描边，而且按压反馈是第一次被按到才创建的 `Modifier.Node`——一页上百个课程块，
  翻周时每块现做，不能每块先挂一个协程。
- 面板里的「取消 / 完成」走 `LocalCoBottomSheetClose.current`，先播退场再回调；
  对话框按钮点下去之后库会自己调 `onDismissRequest`，按钮里不用再把开关置 false。
- 删除、导入覆盖、退出登录、断开这类动作先弹确认（标题是问句，按钮写具体动作，危险的标红），
  后果写在对话框里，不写在列表项上。
- 主题对齐的规范版本记在 `CADENCE_DESIGN_SYSTEM_REVISION`（当前 `2026.09.24-coloros17`）。
  全局 `DESIGN.md` 顶上的版本号变了就整套重过一遍，别只挑眼前一处改。
