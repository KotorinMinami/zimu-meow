# 字幕喵 · 油管字幕 🐾

> 在安卓上看 YouTube 时，用**你自己的大模型**把字幕实时翻译成中文，通过无障碍悬浮层显示在最上层；顺便把标题、简介、评论（还有 Reddit）也翻了。

- 用自己的帐号登录、看自己的推荐，就是在 App 里开一个 YouTube 网页
- 直接截获播放器自己拉取的字幕轨道，不听音频、不做语音识别，所以字幕和原视频的时间轴完全一致
- 任意 OpenAI 兼容接口（DeepSeek / 通义 / Kimi / 智谱 / OpenRouter / Ollama / LM Studio …），自带 Key，不经过任何第三方服务器
- 流式输出 + 预翻译：播放到时一般已经译好，来不及的逐字显示
- 无依赖、APK 约 1.5MB，minSdk 26（Android 8.0），targetSdk 36

> 个人项目，PoC 阶段，仅供学习交流。和 YouTube / Google / Reddit 没有任何关系。

---

## 功能

### 🎬 视频字幕翻译
- **自动取字幕**：注入脚本截获播放器自己的 `/api/timedtext` 请求（自带 PO token），自动打开字幕，优先级为人工英文 → 其他人工字幕 → 自动生成
- **自动字幕合句**：自动生成字幕是逐词碎片，先按停顿 / 句末标点 / 长度合成句子再翻译
- **逐句带上下文**：每句附带前两句、后一句作为语境，只输出这一句的译文；同时提前翻译后面几句
- **悬浮层显示**：用无障碍服务挂 `TYPE_ACCESSIBILITY_OVERLAY` 悬浮窗（不读取屏幕内容）。竖屏时贴在视频正下方，全屏时在底部；可以拖动，横竖屏分开记位置
- **样式**：双语或只看译文、字号可调；字幕条还能加一对小猫耳
- **会跳过的时候**：广告期间暂停显示；离开 App 或离开 YouTube 页面时清空
- **从官方 App 跳过来**：在 YouTube App 里「分享 → 油管字幕」，或者在链接的「打开方式」里选它

### 🌐 网页翻译（YouTube + Reddit）
- **两种模式**：「译」按钮整页翻译；「👆」点选翻译，点哪段翻哪段
- **双语对照 / 只看译文**：长按「译」切换
- **翻译范围**：标题、简介、评论、帖子正文；作者、按钮、导航等界面元素跳过，已经是中文的也跳过
- **省 token**：只翻视口附近的内容；多段合成一次请求，用 `<seg id>` 编号、边收边拆；译文按原文缓存

### ⚡ 大模型调优
- **默认关闭「思考」**：各家开关写法不同，按接口域名自动带上对应参数。不认这些参数（返回 400）时自动去掉重试，之后这个接口不再发，见[下表](#关闭思考的参数)
- **复用连接**：HTTP 连接复用，开始翻译前先把连接建好，省掉每句的 TLS 握手
- **自定义提示词**：字幕、网页可以分开写；`{lang}` 会替换成目标语言。输出格式要求自动追加在后面，改提示词不会把解析弄坏
- **其他可选项**：目标语言可改；可以填额外请求参数 JSON（如 `{"temperature": 0.3}`）
- **调试信息**：推理模型的 `<think>…</think>` 会被过滤；每句的首字延迟和总耗时记在日志里

### 🧸 防掉线
无障碍服务掉线的常见原因，以及对应的处理：
1. **WebView 渲染进程崩溃，把整个 App 带走**：现在会接住并重建 WebView
2. **被清理后台 / 强制停止**：设置页里有电池优化白名单和各厂商自启动设置的入口
3. **掉线后自动重连（可选）**：用 adb 授权一次，打开 App 时发现掉线会自动重新开启

另有持久化的「稳定性记录」，掉线时能看出是哪种原因。

---

## 和同类开源项目的对比

> 2026-12 调研，信息来自各项目 README，可能有变化。

大致有四条技术路线：

| 路线 | 代表项目 | 字幕来源 | 翻译 | 要 root | 优点 / 代价 |
|---|---|---|---|---|---|
| **App 内 WebView + 截获字幕轨道** | **本项目**、[dual-sub-replay](https://github.com/botanikjon-droid/dual-sub-replay) | YouTube 原字幕 | 本项目：自带 Key 的大模型；dual-sub-replay：ML Kit / Bergamot 本地翻译 | 否 | 时间轴准、译文有上下文、不费电；但只能在 App 内置浏览器里看 |
| **Hook 官方 YouTube App** | [KTranslaterYT](https://github.com/FFDVDGD/KTranslaterYT)（基于 KISS Translator） | YouTube 原字幕 | 免费接口 / 大模型 | **要**（LSPosed） | 体验最原生；门槛高 |
| **录内部音频 + 本地语音识别 + 悬浮窗** | [simul-subtitle](https://github.com/KorenKrita/simul-subtitle)、[LiveSub](https://github.com/MagNorns/LiveSub)、[EyeOpener-Translator](https://github.com/zt-Fang/EyeOpener-Translator)、[InstantCaption](https://github.com/zmxhot/InstantCaption)、[LiveCaptionN](https://github.com/chartmann1590/LiveTranscribe-Android) | 语音识别 | 大模型 / 本地模型 / ML Kit | 否 | 任何 App、直播都能用；识别有误差、耗电、延迟高，DRM 内容录不到 |
| **无障碍读取系统「实时字幕」** | [samsung-live-caption-translator](https://github.com/b1aNaa/samsung-live-caption-translator) | Google Live Caption | 百度 / Qwen-MT / DeepSeek / OpenAI 兼容 | 否 | 不用录屏、DRM 也能用；要有 Google Live Caption（大部分国行 ROM 没有） |
| **浏览器扩展** | [KISS Translator](https://github.com/fishjar/kiss-translator)、[Read Frog](https://github.com/mengxi-ream/read-frog)、[Mira Translator](https://os9sur.github.io/mira-trans/) | YouTube 原字幕 | 多引擎 + 大模型，可自定义提示词 | 否 | 桌面端最成熟；手机上得用支持扩展的浏览器（Kiwi / Firefox / Edge） |

本项目的取舍：
- **字幕质量**：走「原字幕 + 大模型」路线，省掉语音识别的误差，用大模型的上下文能力翻得更自然
- **不要 root**：在 App 里开 WebView，代价是只能在内置浏览器里看
- **显示**：用无障碍悬浮层，全屏视频上也能稳定显示，暂时没用 `SYSTEM_ALERT_WINDOW`

可以借鉴的地方：
- [simul-subtitle](https://github.com/KorenKrita/simul-subtitle) 的术语表和场景预设
- [KISS Translator](https://github.com/fishjar/kiss-translator) 的 AI 语义断句和字幕全文列表
- [dual-sub-replay](https://github.com/botanikjon-droid/dual-sub-replay) 的单句点击重播（学语言用）

---

## 安装和使用

1. **安装**：装上 `dist/ytsub-debug.apk`（构建方法见下文）
2. **开启悬浮层**：打开 App →「打开无障碍设置」→ 开启「油管字幕 · 字幕悬浮层」
   - 开关是灰的：「应用信息」→ 右上角 ⋮ →「允许受限制的设置」，再回去开启（Android 13+ 对非商店安装应用的限制）
3. **配置大模型**：在「🍡 翻译大模型」里填接口地址、API Key、模型，点「保存并试一下 ✧」，示例句会流式翻译到悬浮层
4. **看视频**：点「▶ 去看 YouTube」，正常看视频就行，字幕会自动出现
5. **建议设置一下**：「🧸 防掉线小设置」

### 大模型配置示例

| 服务 | 接口地址 | 模型（举例） |
|---|---|---|
| DeepSeek | `https://api.deepseek.com` | `deepseek-chat` |
| 通义千问 | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus`、`qwen-turbo` |
| 硅基流动 | `https://api.siliconflow.cn/v1` | 各开源模型 |
| OpenRouter | `https://openrouter.ai/api/v1` | 任意 |
| Ollama（局域网） | `http://电脑IP:11434` | 本地模型 |
| LM Studio / vLLM | `http://电脑IP:端口/v1` | 本地模型 |

只填域名会自动补 `/v1/chat/completions`。字幕翻译对首字延迟很敏感，**推荐用非推理模型**，或者保持「关闭思考」开着。

### 关闭思考的参数

勾选「关闭思考」后，按接口域名自动带上：

| 接口 | 参数 |
|---|---|
| DeepSeek、智谱、豆包（火山方舟）、Kimi | `"thinking": {"type": "disabled"}` |
| 通义（DashScope）、硅基流动、ModelScope | `"enable_thinking": false` |
| OpenAI | gpt-5.x → `reasoning_effort: "none"`；gpt-5 → `"minimal"`；o 系列 → `"low"` |
| Gemini | `"reasoning_effort": "none"` |
| OpenRouter | `"reasoning": {"enabled": false}` |
| Ollama（端口 11434） | `"reasoning_effort": "none"`、`"think": false` |
| 其他（vLLM / SGLang 等自建） | `"enable_thinking": false`、`"chat_template_kwargs": {"enable_thinking": false}` |

另外：
- **Qwen3 系列**：不管托管在哪家，都会在提示词末尾加 `/no_think`
- **不在表里的服务**：自己在「额外请求参数 JSON」里加，这里的优先级最高
- **怎么确认生效**：如果模型还在思考，「开发者小工具」的日志里会出现 ⚠ 提示

---

## 原理

```
 ┌──────────── BrowserActivity (WebView) ────────────┐
 │ youtube.com  ← 注入 ytsub_inject.js：截获 timedtext、上报播放时间/广告/播放器位置
 │              ← 注入 ytsub_pagetr.js：找文字块、插入译文（网页翻译）
 └───────┬──────────────────────────────┬────────────┘
         │ 字幕轨道 + currentTime        │ <seg> 批量文本
         ▼                              ▼
  CaptionParser → SubtitleSession   PageTranslator ──┐
         │  （当前句 + 预翻译）                        │
         ▼                                           ▼
     LlmTranslator ─────────────► OpenAiCompatClient（SSE 流式、关思考、连接复用）
         │ 增量译文
         ▼
     SubtitleHub ──► SubtitleAccessibilityService（无障碍悬浮层） / App 内预览
```

---

## 构建

工程用 AGP 9.5.3（内置 Kotlin）、Gradle 9.9.3、JDK 21，没有第三方运行时依赖，只用了 androidx.webkit。

```bash
./gradlew assembleDebug          # 本机有 Android SDK 时
REMOTE=user@host scripts/remote_build.sh   # 同步到远程构建机构建，APK 拷回 dist/ytsub-debug.apk
scripts/remote_build.sh testDebugUnitTest
```

### 调试工具（`tools/`）
- `mock_llm_server.py`：本地模拟 OpenAI 兼容接口，没有 Key 也能联调
  - 模拟器里接口地址填 `http://10.0.2.2:8787`
  - `--think` 模拟推理模型输出
  - `--strict` 模拟拒绝未知参数的服务
  - 日志里能看到每个请求带的额外参数和连接复用情况
- `push_stream.py`：从电脑经 adb 逐段推一条字幕到悬浮层
- `webview_eval.mjs`：在调试版的 WebView 里执行 JS

adb 控制命令（只有 adb / 系统能发）：
```bash
C="adb shell am broadcast -n com.kotori.ytsub/.ControlReceiver"
$C --es cmd config --es base_url https://api.deepseek.com --es model deepseek-chat --es api_key sk-xxx
$C --es cmd config --es lang 日本語 --es sub_prompt '译成{lang}，语气可爱' --ez no_think true
$C --es cmd translate --es src 'Hello world'
$C --es cmd demo --es mode llm --ez loop true
adb shell pm grant com.kotori.ytsub android.permission.WRITE_SECURE_SETTINGS   # 掉线自动恢复
```

### 代码结构（`app/src/main/java/com/kotori/ytsub/`）

| 文件 | 作用 |
|---|---|
| `BrowserActivity` | 内置浏览器（YouTube / Reddit、全屏、分享入口、渲染进程崩溃重建） |
| `YouTubeSubtitleController` | 页面事件（视频 / 字幕 / 时间 / 广告 / 播放器位置）→ 字幕会话 |
| `CaptionParser` | timedtext 解析（json3 / srv3 / XML），自动字幕合句 |
| `SubtitleSession` | 播放时间 → 当前字幕，触发预翻译 |
| `Translator` / `LlmTranslator` | 翻译器接口与大模型实现（逐句、带上下文、限并发、可取消、重试） |
| `OpenAiCompatClient` / `LlmConfig` | OpenAI 兼容流式客户端与配置 |
| `LlmTuning`（`ThinkingControl` / `Prompts`） | 关思考参数、提示词模板 |
| `PageTranslator` / `PageTrButtons` | 网页翻译（分批、流式拆 `<seg>`、缓存）和浏览器里的悬浮按钮 |
| `SubtitleHub` / `SubtitleView` | 进程内字幕总线、双语字幕条 |
| `SubtitleAccessibilityService` | 无障碍服务，只用来挂悬浮层 |
| `AccessibilityGuard` / `HealthLog` | 无障碍状态检测、自动恢复、稳定性记录 |
| `MainActivity` / `HeroMascot` / `KawaiiDrawables` | 首页、吉祥物字幕喵、波点背景和猫耳字幕条 |
| `assets/ytsub_inject.js` / `ytsub_pagetr.js` | 注入页面的字幕脚本和网页翻译脚本 |

更细的实现说明和踩坑记录见 [`docs/DEVNOTES.md`](docs/DEVNOTES.md)。

---

## 已知限制

- **Google 登录**：WebView 会带上 `X-Requested-With` 头，Google 可能提示「此浏览器或应用可能不安全」。要稳定登录得换 GeckoView 内核或导入 Cookie
- **官方 YouTube App**：在官方 App 里看视频没有翻译字幕，要「分享」到本 App 里看
- **Reddit 拦截**：Reddit 会按 IP 拦截部分网络，这时要登录或换网络
- **掉线自动恢复**：只在打开 App 时触发；App 进程已经被杀时，没法在后台自己拉起服务
- **YouTube 改版**：页面结构变了，注入脚本里的选择器可能就要跟着改

## 路线图

- [ ] 术语表 / 专有名词表（频道级）
- [ ] 整轨字幕批量预翻译 + 译文本地缓存（重看不花 token）
- [ ] 没有字幕的视频：接入语音识别（Whisper 接口）
- [ ] 换 GeckoView 内核，解决 Google 登录
- [ ] 单句重播、生词本等语言学习功能

## 许可证

[MIT](LICENSE)

## 致谢

调研和设计参考了上面表格里的各个开源项目，感谢它们的作者。
