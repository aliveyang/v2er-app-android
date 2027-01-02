# V4 多站点极简论坛框架架构设计文档

> 状态：已落地（`v4` 分支，`4.0.1`）
> 目标：以极简阅读审美与统一交互习惯为核心，打造可扩展的多站点论坛阅读与轻量互动框架，首批支持 **V2EX** 与 **Linux.do（Discourse）**，并支持低成本接入后续任意论坛。

---

## 1. 设计目标与原则

1. **单一阅读心智，多站点隔离运行**：
   - 采用「单站视图 + 顶部/侧栏快捷切换器」形态。
   - 所有站点共享同一套极简 UI 壳、排版规范、深浅色主题、图片灯箱与阅读手势。
   - 每个站点（以 `SiteId` 标识）拥有完全独立的 Tab 状态、阅读进度、登录态、CookieJar、缓存与历史记录。
2. **编译期“引擎 + 站点配置”模块化**：
   - 抽象协议无关的 `:core:forum-api` 契约层，UI 与 `:feature:*` 模块**只依赖契约，不感知 V2EX 或 Discourse 细节**。
   - 相同底层软件的论坛抽为通用引擎（如 `:engine:discourse`），具体站点（如 `:site:linuxdo`）只需提供域名、分类映射、轻量扩展配置即可接入；异构论坛（如 `:site:v2ex`、未来 NodeSeek 等）各实现一个轻量 Adapter 模块。
3. **能力声明驱动（Capability-based Polymorphism）**：
   - 不写 `if (siteId == "v2ex")`，而是通过 `SiteCapabilities` 声明站点支持的能力（如附言、标签、表情回应、楼层跳转、登录方式、写操作能力）。
   - UI 层按能力声明动态展示或隐藏控件；站点专属重功能（如 V2EX 交易/附言高级操作、L 站 LDC 打赏/升保级/小程序）通过能力扩展或内置浏览器兜底。
4. **彻底原生内容渲染**：
   - 移除主帖 WebView。所有站点的正文与回复统一解析为 `List<ContentBlock>`（段落、标题、引用、代码块、图片、列表、折叠块、表格、链接卡片等），由 `:core:content` 纯 Compose 原生渲染。
5. **轻量标准网络与过盾栈**：
   - 基于 OkHttp + 按 `SiteId` 隔离的 CookieJar + 系统 WebView 过盾/登录桥（自动同步 Cookie 与 User-Agent，Coil 图片加载复用同源 `OkHttpClient`）。
   - 不引入 GeckoView 或第三方闭源 `.so`，网络连通性遵循系统网络/代理环境。
6. **协议合规**：
   - `:engine:discourse` 与 `:site:linuxdo` 严格基于 Discourse 公开标准 JSON API 独立实现，不复制任何第三方非商业协议项目的源码或二进制库。

---

## 2. 模块依赖拓扑

```text
:app                       # 单壳入口、站点切换器、带 SiteId 的统一路由与 DeepLink 分发
 ├── :feature:forum        # 统一信息流、话题详情与楼层流、版块目录、收藏、搜索、用户主页、通知与 WebView 过盾/登录
 ├── :feature:gallery      # 统一图片灯箱（复用站点 OkHttpClient、流式保存与分享）
 ├── :feature:settings     # 站点管理、主题/字号、网络与缓存设置、内置兜底浏览器
 ├── :site:v2ex            # V2EX Adapter（HTML + API v2 + 独立 SoV2EX）
 ├── :site:linuxdo         # Linux.do 站点实例（基于 :engine:discourse）
 └── :core:data            # 按 SiteId 隔离的 Session / Cache / History + SiteRegistry + SiteDataHooks

:site:linuxdo ──► :engine:discourse ──► :core:network ──► :core:forum-api
:site:v2ex    ────────────────────────► :core:network ──► :core:forum-api
:core:data    ──► :core:network + :core:model + :core:forum-api
:feature:*    ──► :core:ui + :core:content + :core:data + :core:forum-api
```

### 强约束（架构护栏）
- `:core:forum-api` 为纯 JVM 模块，**禁止依赖 Android SDK、OkHttp、Jsoup、Compose 或任何具体站点协议**。
- `:feature:*` **禁止依赖** `:site:*` 或 `:engine:*`。
- 所有站点私有令牌（如 V2EX 的 `once`/`tParam`/`starUrl`、Discourse 的 `X-CSRF-Token`/`post_stream`）一律封装在各站点 Adapter 内部，**禁止泄露到 `:core:forum-api` 公开模型**。

---

## 3. 核心抽象契约（`:core:forum-api`）

### 3.1 站点身份与能力声明
- `SiteId(val value: String)`：站点唯一键（如 `v2ex`、`linuxdo`），贯穿路由、缓存、Cookie、Session、历史记录。
- `SiteDescriptor`：站点元信息（名称、域名、品牌色、图标标识、默认主页链接、能力集合 `SiteCapabilities`）。
- `SiteCapabilities`：
  - `supportsTags: Boolean`（Discourse 支持，V2EX 不支持）
  - `supportsAppendix: Boolean`（V2EX 附言支持，Discourse 不支持）
  - `supportsReactions: Boolean`（Discourse 表情回应 / 点赞，V2EX 感谢）
  - `supportsQuoteReply: Boolean`（指定楼层回复/引用）
  - `supportsFloorJump: Boolean`（Discourse 按 `post_ids` 跳楼）
  - `supportsCreateTopic: Boolean`（支持原生发帖或降级跳内置浏览器）
  - `replyPaginationMode: ReplyPaginationMode`（`PAGE_NUMBER` vs `POST_STREAM`）
  - `authMethods: Set<AuthMethod>`（`WEBVIEW_LOGIN`、`PASSWORD`、`API_TOKEN`）

### 3.2 统一分页游标（`PageCursor`）
屏蔽 V2EX 页码分页与 Discourse 游标/楼层切片的差异：
- `PageCursor.Initial`：首页/第一批数据
- `PageCursor.PageNumber(val page: Int)`：传统页码（V2EX 列表与话题分页）
- `PageCursor.Token(val value: String)`：不透明游标（Discourse `more_topics_url`、搜索游标等）
- `PageCursor.PostIds(val ids: List<String>)`：Discourse `post_stream.stream` 下一批楼层 ID 切片

所有分页接口统一返回 `PagedResult<T>(items, nextCursor, hasMore, totalCount)`。

### 3.3 全原生内容块模型（`ContentBlock`）
所有站点的 HTML/Markdown 在各自 Adapter 或 `:core:content` 公共解析器中转换为不可变块列表：
- 行内样式 `InlineSpan`：`Text`、`Link`、`Code`、`Mention`、`Emoji`
- 块级元素 `ContentBlock`：
  - `Paragraph(spans)`
  - `Heading(level, spans)`
  - `Quote(author, floor, blocks)`（支持嵌套引用）
  - `CodeBlock(code, language)`
  - `Image(url, alt, width, height)`（点击直连 `:feature:gallery`）
  - `BulletList(items)` / `OrderedList(start, items)`
  - `Collapsible(summary, blocks)`（对应 Discourse `<details>` 折叠块）
  - `Table(headers, rows)`
  - `LinkCard(title, description, url, thumbnailUrl)`（对应 Discourse Onebox）
  - `Divider`
  - `HtmlFallback(plainText, rawUrl)`（极端无法原生渲染元素时的温和降级，提供原文查看入口）

### 3.4 统一错误与过盾协作（`ForumError`）
- `ForumError.ChallengeRequired(siteId, challengeUrl, reason)`：网络层探测到 Cloudflare 盾或人机验证时抛出，上层统一弹出 WebView 过盾页，过盾后同步 Cookie/UA 并自动重试原请求。
- `ForumError.AuthRequired(siteId)`：触发当前站点登录流程。
- `ForumError.RateLimited(retryAfterSeconds)`、`NotFound`、`NetworkFailure`、`UnsupportedCapability`。

### 3.5 子源接口（按职责拆分，可按需空实现）
`ForumSite` 聚合以下子源，便于新站点按能力渐进实现：
- `feed: FeedSource`（动态 Tab 列表 + 信息流分页）
- `topic: TopicSource`（话题详情 + 楼层流分页 + 轻量互动：回复、点赞/感谢、收藏/取消收藏）
- `boards: BoardSource`（版块/分类分组 + 单版块帖子流）
- `search: SearchSource?`（可选搜索能力）
- `members: MemberSource?`（可选用户主页）
- `notifications: NotificationSource?`（可选通知列表与未读数）
- `auth: AuthSource`（当前会话查询、登录状态验证、登出、WebView 登录入口配置）

---

## 4. V2EX 与 Linux.do 映射对照

| 统一概念 | V2EX (`:site:v2ex`) | Linux.do (`:engine:discourse` + `:site:linuxdo`) |
| :--- | :--- | :--- |
| `FeedTab` | `all`, `tech`, `creative`, `hot`, `recent`... | `latest`, `top`, `new`, `unread`, 关注分类 |
| `BoardRef` | Node (`python`, `apple`) | Category + SubCategory + Tag |
| 话题列表分页 | `PageCursor.PageNumber` | `PageCursor.Token(more_topics_url)` |
| 话题楼层分页 | `PageCursor.PageNumber`（每页 100 楼） | `PageCursor.PostIds`（按 `post_stream.stream` 切片拉取 `/t/{id}/posts.json`） |
| 正文解析 | Jsoup 解析 `.topic_content` / `.reply_content` → `ContentBlock` | Jsoup 解析 Discourse `cooked` HTML（含 `aside.quote` / `details` / `onebox`）→ `ContentBlock` |
| 写操作防重放 | 内部缓存 `once` / `actionUrl` | 内部管理 `/session/csrf.json` 的 `X-CSRF-Token` |
| 过盾与登录 | 常规 Cookie + 2FA / WebView 登录 | WebView 登录 + `cf_clearance` 与 `_t` Cookie 同步 |
| 点赞/感谢 | `thankTopic` / `thankReply` | `POST /post_actions.json` (like) / reactions |
| 收藏 | `starTopic` / `unstarTopic` | `POST /bookmarks.json` / `DELETE /bookmarks/{id}.json` |

---

## 5. 数据隔离与路由规范

1. **路由强携带 `SiteId`**（见 `app/.../V4Routes.kt`）：
   - `V4Route.Home`
   - `V4Route.Topic(siteId, topicId, initialFloor = null)`
   - `V4Route.BoardTopics(siteId, boardId, boardName = "")`
   - `V4Route.Member(siteId, username)`
   - `V4Route.Search(siteId)`
   - `V4Route.WebAuth(siteId, url, title = "")`
   - `V4Route.SiteSettings(siteId)`
   - 全局路由：`V4Route.Gallery`、`V4Route.Settings`、`V4Route.DarkModeSettings`、`V4Route.NetworkSettings`、`V4Route.Faq`、`V4Route.WapBrowser`
2. **存储命名空间隔离**：
   - `CookieStore`：按 `siteId` 独立持久化并绑定对应 `User-Agent`。
   - `SessionStore`：`Map<SiteId, UserAccount>`。
   - `HistoryStore` / `CacheStore`：所有 Key 均以 `${siteId.value}:` 为前缀。
3. **跨站深链分发**：
   - `SiteRegistry.resolveUrl(url)` 遍历已注册站点的 `matchUrl(url)`，自动识别 `v2ex.com/t/...` 或 `linux.do/t/topic/...` 并路由到对应站点的 `Route.Topic`。

---

## 6. 分阶段实施路线图

- **M0（已完成）**：确立 `v4` 架构设计文档 + `:core:forum-api` 纯接口原型与单元测试。
- **M1（已完成）**：搭建 `:core:network`（按 `SiteId` 隔离的 OkHttp/加密 CookieJar + WebView 过盾桥）、`:core:content`（HTML → `ContentBlock` 解析器 + Compose 原生块级渲染组件）与 `:core:data`（隔离存储 + `SiteRegistry`）。
- **M2（已完成）**：实现 `:site:v2ex`、`:engine:discourse` + `:site:linuxdo` 的只读能力，接入 `:app` 站点切换器与 `:feature:forum` / `:feature:gallery`，实现双站原生极简刷帖。
- **M3（已完成）**：补齐双站登录、CF 过盾自动重放、回复、点赞/感谢、收藏、搜索、用户主页、基础通知与全维度安全加固。
- **M4（后续演进）**：验证接入第二个 Discourse 站点或第三个异构论坛，进一步下沉 `:core:model` 中的 v3 遗留解析 DTO。
