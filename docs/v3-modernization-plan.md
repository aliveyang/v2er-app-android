# V2er Android v3 现代化项目评审与实施方案

> **分支**：`v3`（基于 `main@dea19cae` / v2.3.26 切出）  
> **定位**：面向 Android 14+ 的全新纯净 Kotlin + Jetpack Compose + Hilt + Material 3 多模块架构重写  
> **原则**：彻底舍弃老系统兼容与双栈混编包袱；以独立应用包名与 v2 并存，首版实现 v2.3.26 全量功能 1:1 齐平

---

## 1. 评审结论与核心决策

| 决策维度 | v2.3.26 现状 | v3 最终决策 |
|---|---|---|
| **系统基线** | `minSdk = 27` / `targetSdk = 36` | **`minSdk = 34`（Android 14）**，`compileSdk = targetSdk = 36` |
| **演进模式** | 317 Java / 59 XML / MVP / 单模块 | **独立 `v3` 分支并行重写**，`main` 仅维持 v2 Bug 修复 |
| **应用标识** | `me.ghui.v2er`（固定签名 `app/keystore.jks`） | **新 `applicationId = me.ghui.v2er.v3`**，与 v2 长期并存、零旧数据迁移胶水；沿用现有 CI 签名机制 |
| **语言与并发** | Java 8 + RxJava 2 + RxLifecycle 3 | **100% Kotlin + Coroutines / Flow**（JDK 17） |
| **构建体系** | Groovy Gradle + `buildscript` + 旧 flag | **Gradle Kotlin DSL + Version Catalog + `build-logic` + KSP**，`nonTransitiveRClass=true`、`nonFinalResIds=true` |
| **依赖注入** | Dagger 2 手写 Component/Module | **Hilt（KSP）** |
| **UI 与导航** | XML ViewBinding + 17 Activity + `ViewPager` v1 | **Single-Activity + Type-Safe Navigation Compose + Jetpack Compose + Material 3** |
| **视觉策略** | `Theme.AppCompat.DayNight` | **Material 3 + 默认 Android 14 动态取色**（设置中提供经典极简黑白灰主题切换），保持克制阅读密度 |
| **数据解析** | `me.ghui:Fruit`（停更反射库）+ Gson | **纯 Kotlin + Jsoup 强类型解析器为主 + 预留 V2EX API v2（Token）通道** + `kotlinx.serialization` |
| **图片加载** | Glide 5 + `glide-transformations` + `CircleImageView` | **Coil 3**（Compose 原生、OkHttp 5 驱动、协程原生） |
| **本地存储** | `Prefs`（JitPack）+ `SharedPreferences` | **Preferences DataStore + 持久化 CookieStore + OkHttp 磁盘缓存**（不引入 Room） |
| **功能范围** | v2.3.26 全量功能 | **v3.0 全量 1:1 齐平**（含 Imgur、动态快捷方式、Deep Link、代理/DoH/镜像、全部设置项） |

---

## 2. 老系统兼容与遗留技术栈清零清单

### 2.1 因 `minSdk = 34` 彻底删除的系统兼容代码
| 现版遗留项 | 现版位置 | v3 处理方式 |
|---|---|---|
| `WRITE_EXTERNAL_STORAGE (maxSdk=28)` 与运行时权限流 | `AndroidManifest.xml`, `GalleryActivity.java` | **直接删除**，仅保留 Scoped `MediaStore` (`IS_PENDING`) |
| `MediaStoreSaver` `< API 29` 回退与 `FileUtils.saveImg` | `MediaStoreSaver.java`, `FileUtils.java` | **直接删除** |
| `SlidableActivity` (`Slidr`) + `SlideBackManager` | `BaseActivity.java`, `SlideBackManager.java` | **整块删除**，全面使用 Android 14 原生预测性返回 |
| `res/values-v29/themes.xml` 与空 `mipmap-*` 目录 | `app/src/main/res/` | **直接删除**，统一 `EdgeToEdge.enable()` + 自适应矢量图标 |
| `vectorDrawables.useSupportLibrary = true` | `app/build.gradle` | **直接删除** |
| `overridePendingTransition` | `GalleryActivity.java` | Compose Navigation 过渡动画 + API 34 `overrideActivityTransition` |
| `getDefaultDisplay().getRealMetrics()` | `ScaleUtils.java` | Compose `LocalWindowInfo` / API 30+ `WindowMetrics` |
| `startActivityForResult` / `onActivityResult` | `ImageUploadHelper.java` 等 4 处 | `ActivityResultContracts.PickVisualMedia`（系统 Photo Picker） |
| 未类型化 `getParcelableExtra` / `getSerializableExtra` | 18 个文件 / 25 处 | Type-Safe Navigation Compose + API 33+ 类型安全重载 |
| `Html.fromHtml(String)` / `setStatusBarColor` | `Vtml.java`, `themes.xml` 等 | `Html.fromHtml(str, FROM_HTML_MODE_LEGACY)` + `EdgeToEdge` |

### 2.2 彻底淘汰的第三方库与配置
- **异步/事件**：`rxjava2`、`rxandroid`、`rxlifecycle3`、`adapter-rxjava2`、`eventbus` → 全部由 **Kotlin Coroutines + `StateFlow`/`SharedFlow`** 替代。
- **解析/序列化**：`me.ghui:Fruit`、`fruit-converter-retrofit`、`global-retrofit-converter`、`gson` → 全部由 **纯 Kotlin + Jsoup 解析器 + `kotlinx.serialization`** 替代。
- **UI 历史库**：`FlycoTabLayout`、`ViewPager` v1、`CircleImageView`、`RecyclerView-FlexibleDivider`（JitPack）、`SlidableActivity`、`glide` + `glide-transformations` → 全部由 **Compose Material 3 + `HorizontalPager` + `Coil 3`** 替代。
- **工具/配置**：`GrenderG:Prefs`（JitPack）、`orhanobut:logger`、`nonTransitiveRClass=false`、`nonFinalResIds=false` → 全部由 **DataStore + 轻量 `Log` 封装 + 现代 Android 构建默认值** 替代。

---

## 3. 目标技术栈（Version Catalog 规划）

- **Gradle / AGP / Kotlin**：Gradle `8.13`（Kotlin DSL）、AGP `8.13.2`、Kotlin `2.1.x`（Compose Compiler Gradle Plugin）、KSP `2.1.x`、JDK `17`。
- **AndroidX & Compose**：Compose BOM（Material 3 + Material Icons Extended + Adaptive）、`activity-compose`、`navigation-compose`（Type-Safe `@Serializable` Routes）、`lifecycle-runtime-compose`、`lifecycle-viewmodel-compose`、`core-splashscreen`、`browser`（Custom Tabs）、`webkit`、`datastore-preferences`。
- **DI**：Hilt（`hilt-android` + `hilt-navigation-compose` + KSP）。
- **网络与解析**：OkHttp `5.3.2` + `okhttp-dnsoverhttps` + `logging-interceptor`、`jsoup:1.24.1`、`kotlinx-serialization-json`。
- **图片**：Coil 3（`coil-compose` + `coil-network-okhttp` + `coil-gif`）。
- **测试**：JUnit 4/5、`kotlinx-coroutines-test`、Turbine（Flow 测试）、MockWebServer（OkHttp）、Jsoup HTML 快照回归测试。

---

## 4. 整体架构与多模块目录树

### 4.1 模块依赖有向无环图（DAG）

```text
                    :app
       ┌──────┬──────┴──────┬──────┐
       ▼      ▼             ▼      ▼
  :feature:* (feed / topic / node / member / auth / search / notification / editor / gallery / settings)
       │
       ├──────────────┬──────────────┐
       ▼              ▼              ▼
   :core:ui      :core:data     :core:model
                      │              ▲
                      ▼              │
                :core:network ───────┘
```

> **硬约束**：
> 1. `:feature:*` 之间**严禁互相依赖**；跨页跳转统一通过 `:app` 导航图与共享路由回调完成。
> 2. `:core:model` 为纯 Kotlin（JVM）模块，不依赖 Android Framework，供所有层复用与极速单测。
> 3. 所有 HTML 解析与 API v2 细节封装在 `:core:network`，向上通过 `:core:data` 的 Repository 暴露统一领域模型与 `Flow`/`suspend` 接口。

### 4.2 目标仓库目录树

```text
v2er-app-android/ (branch: v3)
├── settings.gradle.kts                  # pluginManagement + dependencyResolutionManagement + 全模块注册
├── build.gradle.kts                     # 顶层 plugins 声明（apply false）
├── gradle.properties                    # nonTransitiveRClass=true, nonFinalResIds=true, configuration-cache=true
├── gradle/
│   ├── libs.versions.toml               # 统一 Version Catalog
│   └── wrapper/
├── build-logic/
│   ├── settings.gradle.kts
│   └── convention/
│       ├── build.gradle.kts
│       └── src/main/kotlin/             # AndroidApplication / AndroidLibrary / AndroidCompose / AndroidHilt / AndroidFeature 插件
├── docs/
│   └── v3-modernization-plan.md         # 本文档
├── app/                                 # :app（applicationId = me.ghui.v2er.v3）
│   ├── build.gradle.kts
│   ├── keystore.jks                     # 沿用既有发布签名
│   └── src/main/
│       ├── AndroidManifest.xml          # Single-Activity + Deep Links (v2ex.com) + FileProvider + NetworkSecurityConfig
│       ├── res/                         # 自适应启动图标、Splash 主题、xml/network_security_config、file_paths
│       └── kotlin/me/ghui/v2er/v3/
│           ├── V2erApp.kt               # @HiltAndroidApp + 动态快捷方式注册 + Coil ImageLoader 配置
│           ├── MainActivity.kt          # Single-Activity + EdgeToEdge + SplashScreen + DeepLink 入口
│           └── navigation/
│               ├── V2erRoutes.kt        # @Serializable Type-Safe 路由表
│               ├── V2erNavHost.kt       # 全局 NavHost + 跨 Feature 导航编排
│               └── DeepLinkParser.kt    # v2ex.com & v2er://me.ghui.v2er.v3/... 路由解析
├── core/
│   ├── model/                           # :core:model（纯 Kotlin 模型）
│   │   └── src/main/kotlin/me/ghui/v2er/v3/core/model/
│   │       ├── FeedModels.kt            # TopicSummary, HomeTab, XnaItem, NodeNavGroup, DailyHotItem
│   │       ├── TopicModels.kt           # TopicDetail, TopicReply, TopicAppendix, ReplySortOrder, TopicActionUrls
│   │       ├── UserModels.kt            # UserSession, UserProfile, NotificationItem, AuthState
│   │       ├── NodeModels.kt            # NodeDetail, NodeOption
│   │       ├── ImgurModels.kt           # ImgurUploadItem
│   │       └── SettingsModels.kt        # AppSettings, DarkModeConfig, NetworkExitConfig, FontScale
│   ├── network/                         # :core:network（OkHttp 5 + Jsoup + API v2 + Imgur + SoV2EX）
│   │   └── src/main/kotlin/me/ghui/v2er/v3/core/network/
│   │       ├── client/                  # HttpClientFactory (api/image/upload), DynamicProxy/DoH, SiteRequestInterceptor, CookieStore
│   │       ├── v2ex/
│   │       │   ├── V2exHtmlService.kt   # 全部 V2EX HTML 读写请求（含 once / Referer / Desktop & WAP UA）
│   │       │   ├── V2exJsonService.kt   # V2EX 公开 JSON + 可选 API v2 (Bearer Token) 客户端
│   │       │   └── parser/              # FeedParser, TopicParser, NodeParser, UserParser, AuthParser, NotificationParser, DailyParser, EditorParser
│   │       ├── thirdparty/              # SoV2exService.kt, ImgurService.kt, VshareService.kt
│   │       └── di/NetworkModule.kt
│   ├── data/                            # :core:data（Repository + DataStore + 内存/磁盘缓存 + CacheEpoch）
│   │   └── src/main/kotlin/me/ghui/v2er/v3/core/data/
│   │       ├── preferences/             # SettingsDataStore, SessionDataStore, DraftDataStore, HistoryDataStore, NetworkConfigDataStore
│   │       ├── cache/                   # CacheEpochManager, FeedMemoryCache, TopicMemoryCache
│   │       ├── repository/              # FeedRepository, TopicRepository, NodeRepository, MemberRepository, AuthRepository, SearchRepository, NotificationRepository, EditorRepository, ImgurRepository, SettingsRepository
│   │       └── di/DataModule.kt
│   └── ui/                              # :core:ui（Material 3 主题 + 通用组件 + HTML/富文本渲染）
│       └── src/main/kotlin/me/ghui/v2er/v3/core/ui/
│           ├── theme/                   # V2erTheme (Dynamic Color + Classic Monochrome), Typography (4 档字号缩放), Color
│           ├── component/               # V2erTopBar, TopicListItem, UserAvatar (Coil 3), Empty/Error/LoadingState, PullToRefreshBox
│           ├── html/                    # TopicHtmlWebView (沙箱 WebView + AssetLoader + iframe 白名单), ReplyRichText (AnnotatedString + 内联图/@点击)
│           └── browser/                 # ExternalLinkOpener (Custom Tabs / 内置 WebView 路由)
└── feature/
    ├── feed/                            # 首页 4 Tab (最新/消息/发现/收藏) + Drawer + 每日热议 + 特别关注 + 收藏独立页
    ├── topic/                           # 帖子详情 + 附言 + 楼层排序/倒序 + 感谢/收藏/忽略/举报/置顶下沉 + 内联回复(@补全/草稿/传图) + 楼层对话 BottomSheet
    ├── node/                            # 节点详情（收藏/忽略/去发帖）+ 分页列表
    ├── member/                          # 用户主页（关注/屏蔽 + 主题与回复 Tab）
    ├── auth/                            # 账号密码+验证码登录 + 2FA（剪贴板/Authenticator 联动）+ Google OAuth WebView + 每日签到
    ├── search/                          # SoV2EX 搜索 + 搜索历史
    ├── notification/                    # 消息通知分页列表 + 未读数同步
    ├── editor/                          # 发帖（可搜节点选择 + 草稿 + Imgur 传图）+ 帖子附言
    ├── gallery/                         # 全屏多图浏览（缩放/下滑关闭 + MediaStore 保存 + FileProvider 分享）+ 我的 Imgur 上传历史
    └── settings/                        # 全量设置 + 定时深色模式 + 网络出口（Proxy/DoH/Mirror）+ Vshare + FAQ + 内置浏览器 WapScreen
```

---

## 5. 1:1 功能齐平矩阵与关键技术设计

### 5.1 功能对照矩阵（对标 v2.3.26）
| 业务域 | 核心功能与边界要求 | 归属模块 |
|---|---|---|
| **路由与快捷方式** | `v2ex.com` / `www.v2ex.com` 的 `/t/*`、`/go/*`、`/member/*` Deep Link；3 个动态桌面快捷方式（`dailyHot` / `myStar` / `newPost`）；`mailto:` 与外链 Custom Tabs / 内置浏览器分流 | `:app`, `:core:ui` |
| **首页与发现** | 4 Tab（最新/消息/发现/收藏）+ 抽屉（头像长按退出、每日签到、每日热议、特别关注、收藏主题/节点、发帖、设置、FAQ、Vshare、深色开关）；12 个 V2EX Tab 筛选与 `/recent?p=` 分页；VXNA + 节点导航切换；双击顶栏回顶 | `:feature:feed` |
| **帖子详情与交互** | 缓存秒开 + 网络并行刷新 + **陈旧缓存禁写守卫**（同步完成前阻止依赖 `once` 的写操作）；正文沙箱 `HtmlView`（iframe 白名单 + 点击查看大图）；回复富文本预解析；排序/正倒序切换；感谢（链式 `/thank` + `/ajax/money` + 长按感谢开关）；收藏/忽略/举报/置顶/下沉/分享；内联回复（`@` 补全 + 草稿 + Imgur）；点击 `@member` 弹出楼层对话 Sheet | `:feature:topic`, `:core:ui` |
| **节点与用户** | `/go/{node}?p=` 收藏/忽略/发帖；`/member/{user}` 关注/屏蔽、主题与回复双 Tab | `:feature:node`, `:feature:member` |
| **登录与签到** | 动态表单字段 + 验证码登录；`POST /signin` 三态解析（成功/错误/2FA）；2FA 支持一键拉起 Authenticator 与 6 位剪贴板自动填充；Google OAuth WebView 拦截 `/mission/daily`；OkHttp 与 WebView Cookie 双向同步；登录/登出推进 `CacheEpoch` 防串号缓存；启动自动签到 | `:feature:auth`, `:core:network` |
| **搜索与消息** | SoV2EX API 分页搜索 + 本地搜索历史；`/notifications?p=`（Desktop UA）+ 首页 Tab 未读红点 | `:feature:search`, `:feature:notification` |
| **创作与图床** | 发帖（`/api/nodes/s2.json` 节点选择 + 禁言检测 + 草稿）+ 附言；PickVisualMedia 选图 → ≤10MB 校验 → Imgur 匿名上传（支持自定义 `Client-ID`）→ 本地上传历史（上限 100 条） | `:feature:editor`, `:feature:gallery` |
| **网络与设置** | HTTP/SOCKS5 代理（含 IPv6）、HTTPS 镜像源（Cookie 自动镜像与旧 Cookie 清理）、DoH；变更后推进 `CacheEpoch`、清空缓存并回收连接池；V2EX API v2 Token 配置（可选通道）；4 档字号、Material 3 动态取色/经典黑白灰、跟随系统/定时深色、缓存清理、其余全部开关项 | `:feature:settings`, `:core:network`, `:core:data` |

### 5.2 混合数据层设计（HTML/Jsoup + V2EX API v2）
- `:core:network` 同时提供 `V2exHtmlService`（覆盖全部读写）与 `V2exApiV2Service`（当用户在设置中配置 Personal Access Token 时，对只读列表/详情/通知等支持端点提供可选 JSON 通道，失败自动回退 HTML）。
- 所有 Jsoup 解析器必须为纯函数，输入 HTML 字符串、输出 `:core:model` 不可变数据类，并在 `:core:network/src/test` 中配备脱敏 HTML 快照单测。
- 敏感日志脱敏（`/signin` 表单、`once`、Bearer Token、Cookie）内置在网络拦截层，Release 与 Debug 均禁止泄露明文凭证。

---

## 6. Swarm 并行实施编排方案

### 6.1 分波次执行计划（Waves）

```text
Wave 0 [骨架与基建] ──▶ Wave 1 [Core 层 3 路并行] ──▶ Wave 2 [Feature 层 4 路并行] ──▶ Wave 3 [App 集成与真机验收]
```

| 波次 | Worker / 角色 | 独占目录边界（严禁越界改写） | 交付物与完成门禁 |
|---|---|---|---|
| **Wave 0** | `architect`（主控/骨架） | 根 Gradle 文件、`gradle/libs.versions.toml`、`build-logic/`、清空旧 `app/src` 并建全套模块空壳与占位配置 | `./gradlew :app:assembleDebug` 绿灯；CI 配置兼容 `v3` |
| **Wave 1A** | `core-network` | `core/model/**`、`core/network/**` | 全部领域模型、OkHttp 5 三客户端（Proxy/DoH/Mirror/Cookie）、全量 Jsoup 解析器 + API v2 + SoV2EX + Imgur + HTML 快照单测通过 |
| **Wave 1B** | `core-data` | `core/data/**` | 全量 DataStore（Settings/Session/Draft/History/Network）、CacheEpoch & 内存缓存、全量 Repository 接口与实现 + 单测通过 |
| **Wave 1C** | `core-ui` | `core/ui/**` | Material 3（动态取色 + 经典黑白灰）、4 档字号、Coil 3、通用组件、沙箱 `TopicHtmlWebView`、回复富文本与 Custom Tabs 封装编译通过 |
| **Wave 2A** | `feat-feed-search` | `feature/feed/**`、`feature/search/**` | 首页 4 Tab、抽屉、每日热议、特别关注、收藏页、SoV2EX 搜索与历史 + ViewModel 单测 |
| **Wave 2B** | `feat-topic-editor` | `feature/topic/**`、`feature/editor/**` | 帖子详情全量交互（含陈旧缓存守卫、楼层对话、内联回复）+ 发帖/附言/节点选择/草稿 + ViewModel 单测 |
| **Wave 2C** | `feat-node-member-notif` | `feature/node/**`、`feature/member/**`、`feature/notification/**` | 节点页、用户主页、消息通知页 + ViewModel 单测 |
| **Wave 2D** | `feat-auth-gallery-settings` | `feature/auth/**`、`feature/gallery/**`、`feature/settings/**` | 登录/2FA/Google OAuth/签到 + 大图浏览/MediaStore/我的上传 + 全量设置/定时深色/网络出口/Wap/FAQ/Vshare |
| **Wave 3** | `app-integrator` + `reviewer` | `app/**`、`.github/workflows/**` | Single-Activity、Type-Safe NavHost、Deep Link、动态快捷方式、全量 `./gradlew testDebugUnitTest lint assembleDebug`、真机 `adb` 安装冒烟与跨模块只读 Review |

### 6.2 协作与验收铁律
1. **契约先行**：Wave 0 落定全模块依赖图后，Wave 1 先定 `:core:model` 与 Repository 接口，Wave 2 严格基于 `:core:*` 公共 API 并行开发，不互相修改其他 Worker 目录。
2. **每波必绿**：上一波次所有编译与单测通过并合入后，再启动下一波次 Worker。
3. **最终验证**：必须跑通 `./gradlew testDebugUnitTest lint assembleDebug`，并在连接真机（`adb devices`）时完成安装与核心链路冒烟测试。
