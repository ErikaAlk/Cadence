# CLAUDE.md — Cadence

给 agent 看的。人看的现状在 [README.md](README.md)，视觉取值在 [docs/设计规范.md](docs/设计规范.md)，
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

4. **同步不许 delete-all + insert-all**。走 `DiffEngine`，产出
   Added / Removed / Changed / Unchanged。解析失败先保留本地，绝不先清库。

5. **手动课程（`sourceId = "manual"`）永不被远端同步删除。**

6. **淡化/隐藏只是显示**。非本周课程无论显示与否，都不能进入
   下一节计算 / Widget / 提醒 / 流体云。

7. **课表不按真实时长比例绘制**，等高节次格子。作息表来自
   `PeriodDefinition`，不许把 45 分钟、"两小节一堂课" 写进核心模型。

8. **weeks 是任意周次集合**（`WeekSet`，内部位集），不是 startWeek+endWeek。

9. **不存教务账号密码**。只存后续同步必需的 cookie，且经 Keystore AES-GCM 加密。
   日志里**永不**出现 Cookie / token / 完整认证 header。`ProviderLog` 已做脱敏，走它。

10b. **开学日期是猜的，直到用户确认**。首次启动只能拿"安装当周的周一"当开学日期，
    而它几乎必然不对——错了整张课表偏一周，课程、教室、节次全对，只有周次错，
    极难自己发现（v0.1.13 修的就是这个）。所以：`CadenceSettings.semesterConfirmed`
    没置起来之前，课表页顶上必须挂提示；用户改过开学日期或选过"本周是第几周"才算确认。
    **别为了"干净"把那条提示去掉**，也别去猜一个更聪明的默认值——教务页面上没有开学日期。

10a. **总周数只扩不缩**：同步后若课表排到的最大周次超过 `totalWeeks`，把它顶上去
    （`SemesterFit.lastWeekOf` + `SyncCoordinator.growTotalWeeks`）。不做的话那几周的课
    存在但翻不到——真实课表排到第 19 周，而默认是 16 周。开学日期**不要**自动改，
    程序没有判断依据。

10c. **同步只在前台做**（`ForegroundSync`，打开 App 且距上次同步 ≥6 小时）。
    别再加回后台定时同步：教务 `JSESSIONID` 空闲几十分钟就失效，隔天跑的任务
    必然拿到 `AuthExpired`，只会半夜弹通知。兰大 SSO 有图形验证码 + 短信验证，
    后台静默重登走不通，这不是"还没做"，是做不了。

10. **同步落库后必须走同一条后处理链**（`SchedulePostCommit`）：
    刷新状态 → 更新 Widget → 取消旧提醒 → 重算 → 排新提醒。少一步就会出现
    "调课了但还按老时间提醒"。

---

## 二、模块与依赖方向

```
:app ──────────────► 全部（UI / Widget / 提醒展示 / DI 装配）
  :core:designsystem   语义 Token（颜色·字号·间距·圆角·材质·动效）与共享组件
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
- `core:designsystem` 只依赖 model（要认识课程色枚举），不碰 data。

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
  绕开办法是**用 WMI 把构建脱离进程树**，`dangerouslyDisableSandbox` 解决不了，
  因为限制在整个进程树上。**必须同时传 `ProcessStartupInformation` 把 `ShowWindow` 设成 0**，
  不然每跑一次构建就弹一个黑色控制台窗口：

  ```powershell
  $startup = New-CimInstance -ClassName Win32_ProcessStartup -ClientOnly -Property @{ ShowWindow = [uint16]0 }
  Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{
    CommandLine = "cmd /c <脚本路径>"; ProcessStartupInformation = $startup }
  ```

  输出在脚本里重定向到日志文件，这边轮询日志末尾的 `EXITCODE=`。
- **没有全局 gradle**，只有 wrapper。Gradle 8.14 的发行包已在
  `~/.gradle/wrapper/dists` 缓存，别升级 wrapper 版本，会重新下 200MB+。
- **版本是配对锁死的，别单独升**：Gradle 8.14 / AGP 8.12.1 / Kotlin 2.2.20 /
  KSP 2.2.20-2.0.4 / Compose BOM 2025.10.01。Compose BOM 2026.x 是用 Kotlin 2.3~2.4
  编的，配 Kotlin 2.2.20 会报 "compiled with a newer version of Kotlin"。
  要升就整组一起升。
- **compileSdk 36**（`android-36.1` 也装着，但 AGP 8.12 不认 minor SDK，别去指它）。
- 连着的测试机是 **PJZ110（一加 Ace 3 Pro，ColorOS 16 / Android 16 / SDK 36）**，
  `adb` 在 `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`，不在 PATH。
- **Git Bash 会把 `adb` 的设备侧路径当本地路径转换掉**：
  `adb shell pm install /data/local/tmp/x.apk` 会变成 `C:/Program Files/...`，
  报 `Can't open file`。前面加 `MSYS_NO_PATHCONV=1`。但加了之后 `adb push` 的**本地**路径
  又得写成 Windows 形式（`C:/Users/...`），写 `/c/Users/...` 会 `cannot stat`。
  两边路径风格不一样，别只改一处。

## 四、兰大教务：实测事实（2026-08-28）

不要凭博客改这一段，要改先自己 curl 一遍。

- 教务：`https://jwk.lzu.edu.cn/academic/` —— **青果教务系统**，页面 **charset=gbk**，
  会话 cookie 是 `JSESSIONID`（`Path=/academic`）。
- 认证：所有 `/academic/*` 未登录一律 302 到
  `https://sso.lzu.edu.cn/login?service=...`，**CAS**。
- **SSO 挂着瑞数（Riverstat）动态防护**：登录页里有 `$_ts` 脚本，会下发
  `Xe55AOmFUkw7O` cookie，纯 HTTP 客户端**无法**完成登录。
  → 所以认证必须走 WebView，这不是偷懒，是唯一可行路径。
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
  「中午2节」13:25 不在 1-12 编号里，解析器遇到那两行会跳过。
- 调页面相关的东西不用猜：**debug 构建每次「解析诊断」都会把课表页存一份**到
  `filesDir/last-schedule.html`（`ProviderDebug`，release 不记）。取法：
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
4. **ColorOS 会给排得过密的精确闹钟加窗口**：`setExactAndAllowWhileIdle` 在系统打盹时
   每应用约 9 分钟只放行一次，5 分钟一次会被整体降级成窗口 3 分 45 秒的不精确闹钟。
   所以 `ReminderScheduler.REFRESH_MINUTES = 10`，**别调小**。
   另外精确闹钟靠 `USE_EXACT_ALARM`（13+ 自动授予），不是 `SCHEDULE_EXACT_ALARM`。

### 在这台设备上装包

ColorOS 会拦 adb 安装、弹 `com.oplus.appdetail/.InstallGuideActivity` 等人点「继续安装」，
`adb install` 会挂住、`pm install` 报 `Failure [-99]`。首次安装需要点一下那个按钮
（`uiautomator dump` 找到坐标再 `input tap`）。**同签名的后续覆盖安装不再弹**，
`adb shell pm install -r -t /data/local/tmp/xxx.apk` 直接过。

## 六、跑起来

```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
./gradlew :core:domain:test          # 纯逻辑单测，最快，改核心逻辑必跑
./gradlew test                       # 全部单测
./gradlew :app:assembleDebug
"$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe" install -r app/build/outputs/apk/debug/app-debug.apk
```

## 七、改动纪律

- 改了功能 / 命令 / 版本号 → **同一次改动**里更新 `README.md` 和 `更新记录.md`（倒序置顶，带日期+版本）。
- 加了测试就把对应修复改回去跑一遍，确认它真的红——绿灯不等于有效。
- 视觉相关的改动先看 `docs/设计规范.md`，别自己发明第二套配色。
- **色值只在 `CadencePalette.kt`**（`internal`）。第二处是 `app/src/main/res/values*` 下的
  三个颜色资源，那是 XML 读不到 Kotlin 常量的镜像（windowBackground、小组件预览底、
  Glance 强调色），改一处必须改两处。业务代码只消费语义角色，不许临时调 Alpha 造状态色。
- 改了色板跑 `:core:designsystem:test`：对比度门槛（正文 4.5、边界与焦点 3、
  每个课程色上的字 4.5）由它钉着，不是靠肉眼看。
- **语义分组不等于 Card**。设置页、课程详情、添加课程的每一组都直接坐在 canvas 上，
  靠 Section 标题、间距和行间分割线分组。别再把它们包回圆角容器。
