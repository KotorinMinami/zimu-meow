package com.kotori.ytsub

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * 内置浏览器（YouTube / Reddit）：
 * - YouTube：m.youtube.com + 注入脚本取字幕 / 播放时间，交给 [YouTubeSubtitleController]；
 * - 两个站点都注入网页翻译脚本，交给 [PageTranslator]，右侧悬浮按钮（[PageTrButtons]）开关。
 * 也接收这两个站点的链接（打开方式 / 分享），直接打开。
 */
class BrowserActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var statusView: TextView
    private lateinit var warningView: TextView
    private var pendingUrl: String? = null
    private lateinit var controller: YouTubeSubtitleController
    private lateinit var pageTranslator: PageTranslator
    private lateinit var trButtons: PageTrButtons
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var fallbackScripts: List<Pair<String, Set<Site>>> = emptyList()
    private var currentSite: Site? = null
    private lateinit var popupSheet: LinearLayout
    private lateinit var popupTitle: TextView
    private var popup: WebView? = null
    private var resumed = false
    private var playerRect: Pair<Float, Float>? = null // (底边 CSS px, dpr)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)

        webView = WebView(this)
        statusView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply { // 和字幕条同一套深紫 + 樱花粉描边
                cornerRadius = dp(12).toFloat()
                setColor(0xB32A2134.toInt())
                setStroke(dp(1), 0x99FF9EC0.toInt())
            }
            visibility = View.GONE
            setOnClickListener { visibility = View.GONE }
        }
        warningView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(0xEEF2638F.toInt())
                setStroke(dp(1), 0x80FFFFFF.toInt())
            }
            text = "字幕悬浮层掉线了 (>_<)  点这里去重新开启"
            visibility = View.GONE
            setOnClickListener { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        pageTranslator = PageTranslator(this)
        trButtons = PageTrButtons(this, onFullPage = ::toggleFullPage, onMode = ::toggleMode, onPick = ::togglePick)
        buildPopupSheet()
        val content = FrameLayout(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(Color.BLACK)
            addView(webView, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(trButtons.view, trButtons.layoutParams())
            addView(statusView, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).apply {
                setMargins(dp(8), dp(8), dp(8), dp(8))
            })
            addView(warningView, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP).apply {
                setMargins(dp(12), dp(8), dp(12), 0)
            })
            addView(popupSheet, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        setContentView(FrameLayout(this).apply {
            addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(fullscreenContainer, FrameLayout.LayoutParams(MATCH, MATCH))
        })
        // 首次布局和横竖屏切换后，把悬浮按钮放回（并限制在）可见范围内
        content.addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) trButtons.restorePosition(v.height)
        }
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        controller = YouTubeSubtitleController(this)
        controller.onStatus = { text ->
            statusView.text = text
            statusView.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            checkOverlay()
        }
        controller.onPlayerRect = { bottom, dpr ->
            playerRect = bottom?.let { it to dpr }
            updateAnchor()
        }
        configureWebView()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }

        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(urlFrom(intent) ?: HOME_URL)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = urlFrom(intent) ?: return
        // 从首页按钮进来、而且已经在这个站点上：保持原样接着看
        if (intent.getBooleanExtra(EXTRA_SITE_HOME, false) && siteOf(webView.url) == siteOf(url)) return
        webView.loadUrl(url)
    }

    override fun onResume() {
        super.onResume()
        syncPageTranslation()
        webView.onResume()
        popup?.onResume()
        controller.onResume()
        resumed = true
        updateAnchor()
        pendingUrl?.let {
            pendingUrl = null
            webView.loadUrl(it)
        }
        AccessibilityGuard.tryAutoFix(this)
        webView.postDelayed({ checkOverlay() }, 1200)
    }

    /** 在 YouTube 上、悬浮层又没在运行时，在页面顶部提示一下（Reddit 用不到字幕悬浮层）。 */
    private fun checkOverlay() {
        val show = resumed && currentSite == Site.YOUTUBE && !SubtitleAccessibilityService.isRunning
        warningView.visibility = if (show) View.VISIBLE else View.GONE
    }

    override fun onPause() {
        resumed = false
        updateAnchor()
        controller.onPause()
        webView.onPause()
        popup?.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        OverlayPlacement.anchor(null)
        controller.release()
        pageTranslator.release()
        closePopup()
        webView.destroy()
        super.onDestroy()
    }

    /** 从设置同步整页翻译 / 只看译文（首页可能改过）；没配置大模型时整页翻译不生效。 */
    private fun syncPageTranslation() {
        val full = PageTrSettings.fullPage(this) && LlmConfig.load(this).isComplete
        setPageState(pageTranslator.state.copy(fullPage = full, onlyTranslation = PageTrSettings.onlyTranslation(this)))
    }

    private fun setPageState(state: PageTranslator.State) {
        pageTranslator.setState(state)
        trButtons.render(state)
    }

    /** 网页翻译要用大模型；没配置时提示一下，返回 false。 */
    private fun requireLlm(): Boolean {
        if (LlmConfig.load(this).isComplete) return true
        Toast.makeText(this, "先在首页「翻译大模型」里填好接口，才能翻译网页哦", Toast.LENGTH_SHORT).show()
        return false
    }

    private fun toggleFullPage() {
        val on = !pageTranslator.state.fullPage
        if (on && !requireLlm()) return
        PageTrSettings.setFullPage(this, on)
        setPageState(pageTranslator.state.copy(fullPage = on))
        toast(if (on) "整页翻译已开启 ✧  长按「译」可切换只看译文" else "整页翻译已关闭，页面恢复原样")
    }

    private fun toggleMode() {
        val only = !pageTranslator.state.onlyTranslation
        PageTrSettings.setOnlyTranslation(this, only)
        setPageState(pageTranslator.state.copy(onlyTranslation = only))
        toast(if (only) "只看译文（按钮变成「中」）" else "双语对照（按钮变成「译」）")
    }

    private fun togglePick() {
        val on = !pageTranslator.state.pick
        if (on && !requireLlm()) return
        setPageState(pageTranslator.state.copy(pick = on))
        toast(if (on) "点选翻译：点哪段翻哪段，再点一次还原 👆" else "点选翻译已关闭，点击恢复正常")
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    @Deprecated("Android 13 以下的返回键")
    @Suppress("DEPRECATION")
    override fun onBackPressed() = handleBack()

    private fun handleBack() {
        val p = popup
        when {
            p != null -> if (p.canGoBack()) p.goBack() else closePopup()
            customView != null -> exitFullscreen()
            webView.canGoBack() -> webView.goBack()
            else -> finish()
        }
    }

    /**
     * 主窗口和登录小窗口共用的浏览器身份：JS / 存储 / Cookie；UA 去掉 WebView 标记，Client Hints 品牌改成 Chrome。
     * （新版 WebView 会无视「不发 X-Requested-With」的设置，Google 账号登录仍可能被判定为内嵌浏览器而拦下，见 README。）
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun applyBrowserIdentity(view: WebView) {
        val settings = view.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.userAgentString = chromeUserAgent(settings.userAgentString)
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            runCatching {
                val current = WebSettingsCompat.getUserAgentMetadata(settings)
                val major = Regex("Chrome/(\\d+)").find(settings.userAgentString)?.groupValues?.get(1) ?: "140"
                val full = current.fullVersion ?: "$major.0.0.0"
                fun brand(name: String, v: String, fv: String) =
                    UserAgentMetadata.BrandVersion.Builder().setBrand(name).setMajorVersion(v).setFullVersion(fv).build()
                WebSettingsCompat.setUserAgentMetadata(
                    settings,
                    UserAgentMetadata.Builder(current)
                        .setBrandVersionList(
                            listOf(brand("Google Chrome", major, full), brand("Chromium", major, full), brand("Not_A Brand", "24", "24.0.0.0")),
                        )
                        .build(),
                )
            }.onFailure { DebugLog.log("设置 UA 元数据失败：${it.message}") }
        }
    }

    private fun configureWebView() {
        applyBrowserIdentity(webView)
        // 「用 Google / Apple 登录」会用 window.open 开小窗口，再通过 window.opener 把结果交回原页面；
        // 不支持多窗口的话小窗口会直接顶掉原页面，登录永远完成不了。小窗口在 onCreateWindow 里开
        webView.settings.setSupportMultipleWindows(true)
        webView.settings.javaScriptCanOpenWindowsAutomatically = true

        val allOrigins = Site.entries.flatMap { it.origins }.toSet()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "ytsubNative", allOrigins) { _, message, _, isMainFrame, reply ->
                val data = message.data
                if (isMainFrame && data != null && !pageTranslator.onMessage(data, reply)) controller.onMessage(data)
            }
        } else {
            DebugLog.log("WebView 版本过旧（不支持 WebMessageListener），请更新 Android System WebView")
        }
        val scripts = SCRIPTS.map { (name, sites) -> assets.open(name).bufferedReader().use { it.readText() } to sites }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            scripts.forEach { (js, sites) -> WebViewCompat.addDocumentStartJavaScript(webView, js, sites.flatMap { it.origins }.toSet()) }
        } else {
            fallbackScripts = scripts
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                // Reddit 网页版的帖子链接是「App 优先」的跳转地址，装了 Reddit App 的手机上会被拉走；直接换成网页版
                if (uri.host == "applink.reddit.com") {
                    view.loadUrl(uri.buildUpon().authority("www.reddit.com").build().toString())
                    return true
                }
                return uri.scheme != "http" && uri.scheme != "https" // 不跳去 YouTube / Reddit App、应用商店等
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                currentSite = siteOf(url)
                val onYouTube = currentSite == Site.YOUTUBE
                trButtons.view.visibility = if (currentSite != null) View.VISIBLE else View.GONE
                checkOverlay()
                if (!onYouTube) {
                    // 离开 YouTube（去 Reddit、Google 登录页等）时字幕脚本不会运行，要主动清掉字幕和锚点
                    controller.leaveVideo()
                    playerRect = null
                    updateAnchor()
                }
                fallbackScripts.forEach { (js, sites) -> if (currentSite in sites) view.evaluateJavascript(js, null) }
            }

            // 渲染进程崩溃或被系统回收时，默认会把整个 App 进程（连同无障碍服务）一起杀掉；这里接住并重建 WebView
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                HealthLog.add(
                    this@BrowserActivity,
                    if (detail.didCrash()) "网页渲染进程崩溃，已重建" else "网页渲染进程被系统回收，已重建",
                )
                if (view === webView) recreateWebView()
                return true
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) = enterFullscreen(view, callback)
            override fun onHideCustomView() = exitFullscreen()

            // 只接用户点出来的小窗口（登录、target=_blank 链接），网页自己偷偷弹的不开；同一时间只开一个
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (!isUserGesture || popup != null) return false
                (resultMsg.obj as WebView.WebViewTransport).webView = createPopup()
                resultMsg.sendToTarget()
                return true
            }
        }
    }

    // ---- 小窗口（登录弹窗、新窗口打开的链接） ----

    /** 盖在页面上的一层：顶部标题栏（来源 + 关闭），下面是小窗口的 WebView。 */
    private fun buildPopupSheet() {
        popupTitle = TextView(this).apply {
            setTextColor(getColor(R.color.plum))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val close = TextView(this).apply {
            text = "✕  关闭"
            setTextColor(getColor(R.color.sakura_deep))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(0xFFFFE6EE.toInt())
            }
            setOnClickListener { closePopup() }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(10), dp(8))
            setBackgroundColor(Color.WHITE)
            addView(popupTitle, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(close, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        popupSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            elevation = dp(8).toFloat()
            visibility = View.GONE
            isClickable = true // 别让点击漏到下面的页面
            addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(View(this@BrowserActivity).apply { setBackgroundColor(0xFFFFD3E0.toInt()) }, LinearLayout.LayoutParams(MATCH, dp(1)))
        }
    }

    private fun createPopup(): WebView {
        val child = WebView(this)
        applyBrowserIdentity(child)
        child.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme
                return scheme != "http" && scheme != "https" // 不跳去别的 App
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                popupTitle.text = popupLabel(url)
            }

            // 小窗口的渲染进程没了就关掉它，别把整个 App 带崩
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (view === popup) closePopup()
                return true
            }
        }
        child.webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView) { // 登录完成后页面自己 window.close()
                if (window === popup) closePopup()
            }
        }
        popup = child
        popupTitle.text = "打开中…"
        popupSheet.addView(child, LinearLayout.LayoutParams(MATCH, 0, 1f))
        popupSheet.visibility = View.VISIBLE
        trButtons.view.visibility = View.GONE
        return child
    }

    private fun closePopup() {
        val child = popup ?: return
        popup = null
        popupSheet.removeView(child)
        popupSheet.visibility = View.GONE
        child.destroy()
        trButtons.view.visibility = if (currentSite != null) View.VISIBLE else View.GONE
    }

    private fun recreateWebView() {
        if (customView != null) exitFullscreen()
        closePopup()
        val old = webView
        val url = old.url?.takeIf { siteOf(it) != null } ?: HOME_URL
        val parent = old.parent as ViewGroup
        val index = parent.indexOfChild(old)
        parent.removeView(old)
        old.destroy()
        webView = WebView(this)
        parent.addView(webView, index, FrameLayout.LayoutParams(MATCH, MATCH))
        controller.leaveVideo()
        playerRect = null
        updateAnchor()
        configureWebView()
        if (resumed) webView.loadUrl(url) else pendingUrl = url // 在后台就等回到前台再加载，免得偷偷播放
    }

    private fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = callback
        fullscreenContainer.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
        fullscreenContainer.visibility = View.VISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        setSystemBarsHidden(true)
        updateAnchor()
    }

    private fun exitFullscreen() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        setSystemBarsHidden(false)
        webView.post { updateAnchor() }
    }

    /** 竖屏在页面里看视频时，让字幕条贴在播放器正下方；全屏 / 离开 / 看不到播放器时取消。 */
    private fun updateAnchor() {
        val rect = playerRect
        var top: Int? = null
        if (resumed && customView == null && rect != null) {
            val loc = IntArray(2)
            webView.getLocationOnScreen(loc)
            val y = loc[1] + (rect.first * rect.second).toInt() + dp(4)
            if (y < window.decorView.height - dp(120)) top = y
        }
        OverlayPlacement.anchor(top)
    }

    private fun setSystemBarsHidden(hidden: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val c = window.insetsController ?: return
            if (hidden) {
                c.hide(WindowInsets.Type.systemBars())
                c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                c.show(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (hidden) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else {
                0
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    /** 支持的站点：首页地址，和注入脚本 / 消息通道生效的来源。 */
    enum class Site(val home: String, val origins: Set<String>) {
        YOUTUBE("https://m.youtube.com/", setOf("https://*.youtube.com")),
        REDDIT("https://www.reddit.com/", setOf("https://*.reddit.com", "https://reddit.com")),
    }

    companion object {
        private val HOME_URL = Site.YOUTUBE.home
        private const val EXTRA_SITE_HOME = "site_home"

        /** 注入脚本和它们生效的站点：字幕只在 YouTube，网页翻译两边都要。 */
        private val SCRIPTS = listOf(
            "ytsub_inject.js" to setOf(Site.YOUTUBE),
            "ytsub_pagetr.js" to setOf(Site.YOUTUBE, Site.REDDIT),
        )
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        /** 首页按钮用：打开某个站点；浏览器已经在这个站点上就接着看，不重新加载。 */
        fun open(context: Context, site: Site): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(site.home), context, BrowserActivity::class.java)
                .putExtra(EXTRA_SITE_HOME, true)

        /** 从「打开方式」或「分享」的 Intent 里取出 YouTube / Reddit 链接。 */
        fun urlFrom(intent: Intent?): String? {
            intent ?: return null
            val raw = when (intent.action) {
                Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?.let { Regex("https?://\\S+").find(it)?.value }
                Intent.ACTION_VIEW -> intent.dataString
                else -> null
            } ?: return null
            return raw.takeIf { siteOf(it) != null }
        }

        /** 小窗口标题：登录页标成「登录」，其余显示网站域名。 */
        fun popupLabel(url: String?): String {
            val host = runCatching { java.net.URI(url).host }.getOrNull().orEmpty().removePrefix("www.")
            val login = host == "accounts.google.com" || host == "appleid.apple.com" || host.endsWith("facebook.com")
            return if (login) "🔐 登录 · $host" else "🌐 $host"
        }

        fun siteOf(url: String?): Site? {
            val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: return null
            fun on(domain: String) = host == domain || host.endsWith(".$domain")
            return when {
                on("youtube.com") || on("youtu.be") -> Site.YOUTUBE
                on("reddit.com") || on("redd.it") -> Site.REDDIT
                else -> null
            }
        }

        /** WebView 默认 UA 去掉 wv / Version/4.0 标记，换成与 Chrome 手机版一致的精简 UA。 */
        fun chromeUserAgent(webViewUa: String): String {
            val major = Regex("Chrome/(\\d+)").find(webViewUa)?.groupValues?.get(1) ?: "140"
            return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
        }
    }
}
