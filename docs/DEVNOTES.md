# 油管字幕（PoC）

目标：安卓 App 内浏览 YouTube（可登录）→ 获取字幕 → 大模型翻译 → 用无障碍悬浮层显示中文字幕。
**进度**：✅ v0.1 无障碍悬浮层流式显示（真机通过）　✅ v0.2 大模型翻译（OpenAI 兼容接口，流式 + 预翻译，真机通过）　✅ v0.3 内置 YouTube 浏览器：自动取字幕 + 翻译（真机通过）　🚧 v0.4 可爱风首页 + 防掉线　🚧 v0.5 网页翻译（YouTube + Reddit，整页 / 点选，模拟器 + 模拟接口通过）

## 构建（在远程 Mac mini 上，本机不装工具链）

```bash
scripts/remote_build.sh   # 同步到远程构建机（REMOTE 或 scripts/.remote_host）构建，APK 拷回 dist/ytsub-debug.apk
```

构建机环境：JDK 21（brew `openjdk@21`）、Android SDK `~/Library/Android/sdk`、模拟器 AVD `ytsub_test`（Android 16）。
工程：AGP 9.5.3（内置 Kotlin）/ Gradle 9.9.3 / compileSdk 36 / minSdk 26，无第三方依赖。

## 真机测试

1. 安装 `dist/ytsub-debug.apk`
2. 打开 App →「打开无障碍设置」→ 开启「油管字幕 · 字幕悬浮层」
   - 开关是灰的：「应用信息」→ 右上角 ⋮ →「允许受限制的设置」，再回去开启（Android 13+ 对旁加载应用的限制）
3. 点「开始演示」（默认循环），切到 YouTube 或任意 App，看字幕是否流式显示在最上层
4. 按住字幕条上下拖动（横竖屏分别记忆位置）；在 App 里调字号、开关英文原文和字幕条小猫耳

## 大模型翻译（v0.2）

App「② 大模型翻译」里填接口地址、API Key、模型 →「保存并测试翻译」；再到「③ 字幕演示」选「大模型翻译」→「开始演示」。

- 任意 OpenAI 兼容的 `/chat/completions` 流式接口：DeepSeek、通义（compatible-mode）、Moonshot、OpenRouter、Ollama / LM Studio（局域网 http 也行）
- 每句单独请求，带前两句、后一句做语境；「预翻译」提前翻译后 3 句，播放到时多数已译好，来不及的流式显示；循环播放复用已有译文
- 推理模型的 `<think>…</think>` 会被过滤；首字延迟、耗时、报错记在「⑤ 运行日志」，报错也会直接显示在字幕条上
- 没有 Key 时：`python3 tools/mock_llm_server.py --key test-key` 起本地模拟接口（模拟器填 `http://10.0.2.2:8787`，真机填电脑局域网 IP）

## 内置 YouTube 浏览器（v0.3）

首页「▶ 打开 YouTube」，或在 YouTube App 里「分享」→「油管字幕」（YouTube 链接的「打开方式」里也有）。

- 页面加载前注入 `assets/ytsub_inject.js`：截获播放器自己的字幕请求（`/api/timedtext`，自带 PO token），自动打开字幕（优先人工英文 → 其他人工 → 自动生成），隐藏网页自带字幕，每 100ms 上报播放时间，广告期间暂停
- 自动生成字幕是逐词碎片，按停顿 / 句末标点 / 长度先合成句子再翻译
- 竖屏时字幕条贴在视频正下方；全屏时回到底部；离开 App、离开 YouTube 页面时清空
- Google 登录：UA 去掉 `wv`、Client Hints 品牌改成 Chrome。但新版 WebView 不再理会「不发 `X-Requested-With`」的设置（请求里总带着 App 包名），Google 可能据此把它判定为内嵌浏览器，在输完邮箱后提示「此浏览器或应用可能不安全」——这是 Google 的策略，WebView 里绕不过去；要稳定登录得换浏览器内核（GeckoView）或导入 Cookie
- 弹窗登录（Reddit 的「Continue with Google」等 `window.open` 小窗口）：用户点出来的小窗口在页面上方单独打开（带「关闭」），保留 `window.opener`，登录完成后自动关闭；网页自己偷偷弹的窗口不开
- 右下角状态条：字幕语言 / 句数 / 是否在翻译；点一下隐藏
- 调试版可用 Chrome DevTools 协议连进 WebView：`node tools/webview_eval.mjs '<js>'`（用法见文件头）

## 网页翻译（v0.5，YouTube + Reddit）

首页「▶ 去看 YouTube」「👽 去逛 Reddit」进入内置浏览器（已经在这个站点上就接着看）；两个站点的链接也能从「打开方式」/「分享」进来。内置浏览器右侧两颗小按钮（按住可上下拖动，位置会记住）：

- 「译」：整页翻译开关（和首页「🌐 网页翻译」里的开关是同一个）。长按切换「双语对照」/「只看译文」（按钮变成「中」）
- 「👆」：点选翻译（指哪打哪）。打开后点一段文字只翻这一段，再点一次还原；点中文字时不会触发 YouTube 的跳转，点缩略图等非文字区域照常
- 翻译范围：
  - YouTube：视频标题（首页 / 搜索 / Shorts / 相关视频 / 播放页）、简介、评论
  - Reddit：帖子标题（信息流 / 帖子页 / 相关帖子）、正文、评论，按段落逐段翻；信息流里的正文预览不翻（点进帖子再翻完整的）；广告不翻
  - 作者、时间、按钮、导航等界面元素跳过；已经是中文的跳过
- 站点规则集中在 `ytsub_pagetr.js` 的 `SITES` 里（哪些元素算一段文字、哪些是内容区、哪些跳过）。Reddit 新版是 Web Components：标题和正文在 light DOM 里通过 slot 投进组件，所以译文节点会带上原文同样的 `slot`；帖子卡片上盖着一层透明链接，点选模式会按坐标往下找文字
- Reddit 网页版的帖子链接是 `applink.reddit.com`（「App 优先」跳转），浏览器里直接换成 `www.reddit.com`，不会被拉去 Reddit App
- 只翻视口附近的内容，滚动时补上；YouTube 列表复用、局部刷新时自动重新对齐。多段合成一次请求（`<seg id>` 标号，流式边收边拆），按原文缓存
- 双语模式下会放开标题的两行截断；简介收起时译文在「…more」展开后可见
- 用的是「翻译大模型」里配的接口；翻译失败的段落会显示「点这里重试」
- 调试：`python3 tools/mock_llm_server.py` 也支持网页翻译的批量格式，返回「【译】…」
- 注意：Reddit 会按 IP 拦截机房 / 部分网络（页面显示 "You've been blocked by network security"），这时需要登录 Reddit 或换网络；不是 App 的问题

## 防掉线（v0.4）

无障碍服务和 App 在同一个进程里，常见的掉线原因：

1. App 进程被带崩——尤其是 WebView 渲染进程被系统回收 / 崩溃时，默认会把整个 App 杀掉。现在 `onRenderProcessGone` 会接住并重建 WebView
2. 被清理后台 / 强制停止——实测原生 Android 16 强制停止后系统会直接关掉无障碍服务；国产系统还可能出现「显示已开启但没在运行」
3. 部分国产系统覆盖安装新版后会关掉无障碍（原生系统不会）

App 首页「🧸 防掉线小设置」：电池优化白名单、各厂商自启动设置入口、**掉线自动恢复**——用 adb 授权一次后，打开 App / 内置浏览器时发现掉线会自动重新开启：

```bash
adb shell pm grant com.kotori.ytsub android.permission.WRITE_SECURE_SETTINGS
```

「开发者小工具 → 稳定性记录」会持久记下进程启动、服务连接 / 断开、崩溃、渲染进程退出、自动恢复，掉线时看这里就知道是哪种原因。
（注意：`uiautomator` 等测试工具连接时系统会临时挂起无障碍服务，记录里会出现成对的断开 / 连接。）

## 电脑端推送（可选，需 adb 连接手机）

```bash
python3 tools/push_stream.py "Hello world" "你好，世界"   # 逐段推送一条字幕
adb shell am broadcast -n com.kotori.ytsub/.ControlReceiver --es cmd demo --ez loop true
adb shell am broadcast -n com.kotori.ytsub/.ControlReceiver --es cmd demo --es mode llm --ez prefetch true
adb shell "am broadcast -n com.kotori.ytsub/.ControlReceiver --es cmd translate --es src 'Hello world'"
```

## 代码结构（`app/src/main/java/com/kotori/ytsub/`）

| 文件 | 作用 |
|---|---|
| `SubtitleHub` | 进程内字幕总线：来源（演示 / adb / 以后的 LLM）→ 显示端（悬浮层 / App 内预览） |
| `SubtitleAccessibilityService` | 无障碍服务，只用来挂 `TYPE_ACCESSIBILITY_OVERLAY` 悬浮窗，不读屏幕内容 |
| `SubtitleView` | 双语字幕条（译文 + 原文，粉色 `▍` 表示仍在流式输出；背景是 `CatBubbleDrawable`） |
| `DemoPlayer` | 演示时钟：驱动 `SubtitleSession`，可选模拟 / 大模型翻译 |
| `SubtitleSession` | 播放时间 → 当前字幕，并触发预翻译；以后改由 YouTube 播放器的 currentTime 驱动 |
| `Translator` / `SimulatedTranslator` / `LlmTranslator` | 翻译器接口与两种实现（逐条、带上下文、限并发、可取消、重试一次） |
| `OpenAiCompatClient` / `LlmConfig` | OpenAI 兼容流式客户端（SSE，无第三方依赖）与配置 |
| `LlmProbe` | 「测试翻译」：单句流式翻译并记录首字延迟 |
| `BrowserActivity` | 内置浏览器（YouTube / Reddit；WebView、全屏、返回键、分享 / 打开方式入口；`Site` 定义站点和脚本生效范围） |
| `YouTubeSubtitleController` | 页面事件（视频 / 字幕 / 时间 / 广告 / 播放器位置）→ 字幕会话 |
| `CaptionParser` | timedtext 解析（json3 / srv3 / 旧版 XML），自动字幕合句 |
| `OverlayPlacement` | 悬浮层临时锚点（竖屏贴在视频下方） |
| `AccessibilityGuard` | 无障碍状态检测（运行 / 已开启未运行 / 未开启）、自动恢复、电池优化与自启动入口 |
| `HealthLog` / `YtSubApp` | 持久化稳定性记录；全局崩溃记录 |
| `assets/ytsub_inject.js` | 注入页面的脚本（字幕、播放时间、广告） |
| `assets/ytsub_pagetr.js` | 注入页面的网页翻译脚本（找文字块、视口、点选、插入译文） |
| `PageTranslator` | 网页翻译：分批请求大模型、流式拆 `<seg>`（`SegStreamParser`）、缓存；`PageTrSettings` 存开关 |
| `PageTrButtons` | 浏览器里的「译」「👆」悬浮按钮 |
| `ControlReceiver` | adb 推送入口（要求 DUMP 权限，只有 adb / 系统能发） |
| `MainActivity` | 开关引导、演示控制、样式设置 |
| `HeroMascot` | 首页字幕喵：浮动、眨眼、按悬浮层状态换表情，戳一下有反应 |
| `KawaiiDrawables` | 首页波点背景 `PolkaDotDrawable`、猫耳字幕条背景 `CatBubbleDrawable` |
