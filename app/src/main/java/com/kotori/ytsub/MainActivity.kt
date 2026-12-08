package com.kotori.ytsub

import android.animation.ObjectAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity(), SubtitleHub.Sink {

    private lateinit var statusView: TextView
    private lateinit var mascot: HeroMascot
    private lateinit var preview: SubtitleView
    private lateinit var demoButton: Button
    private lateinit var loopBox: CheckBox
    private lateinit var baseUrlField: EditText
    private lateinit var apiKeyField: EditText
    private lateinit var modelField: EditText
    private lateinit var probeField: EditText
    private lateinit var noThinkBox: CheckBox
    private lateinit var langField: EditText
    private lateinit var subPromptField: EditText
    private lateinit var pagePromptField: EditText
    private lateinit var extraBodyField: EditText
    private lateinit var llmModeButton: RadioButton
    private lateinit var prefetchBox: CheckBox
    private lateinit var logView: TextView
    private lateinit var healthView: TextView
    private lateinit var pageFullBox: CheckBox
    private lateinit var pageOnlyButton: RadioButton

    /** 输入框当前显示的、与本地保存一致的配置；用于判断用户是否改过。 */
    private var shownConfig = LlmConfig("", "", "")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)
        findViewById<View>(R.id.root).background = PolkaDotDrawable(
            getColor(R.color.page_bg),
            getColor(R.color.polka_dot),
            getColor(R.color.polka_heart),
            resources.displayMetrics.density,
        )
        findViewById<View>(R.id.hero).clipToOutline = true // 背景泡泡跟着圆角裁掉
        mascot = HeroMascot(
            findViewById<ImageView>(R.id.img_mascot),
            findViewById(R.id.tv_bubble),
            findViewById(R.id.tv_mascot_pop),
            listOf(findViewById(R.id.spark_1), findViewById(R.id.spark_2), findViewById(R.id.spark_3)),
        )

        statusView = findViewById(R.id.a11y_status)
        findViewById<Button>(R.id.btn_open_youtube).setOnClickListener {
            DemoPlayer.stop()
            LlmProbe.cancel()
            warnIfOverlayOff()
            startActivity(BrowserActivity.open(this, BrowserActivity.Site.YOUTUBE))
        }
        findViewById<Button>(R.id.btn_open_reddit).setOnClickListener {
            DemoPlayer.stop()
            LlmProbe.cancel()
            startActivity(BrowserActivity.open(this, BrowserActivity.Site.REDDIT))
        }
        findViewById<Button>(R.id.btn_open_a11y).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btn_app_info).setOnClickListener { AccessibilityGuard.openAppDetails(this) }
        findViewById<Button>(R.id.btn_battery).setOnClickListener { AccessibilityGuard.requestIgnoreBatteryOptimizations(this) }
        findViewById<Button>(R.id.btn_autostart).setOnClickListener { AccessibilityGuard.openAutostartSettings(this) }
        findViewById<Button>(R.id.btn_autofix).setOnClickListener { showAutoFixHelp() }

        healthView = findViewById(R.id.tv_health)
        val devContainer = findViewById<View>(R.id.dev_container)
        val devHeader = findViewById<TextView>(R.id.dev_header)
        devHeader.setOnClickListener {
            val show = devContainer.visibility != View.VISIBLE
            devContainer.visibility = if (show) View.VISIBLE else View.GONE
            devHeader.text = if (show) "🔧  开发者小工具  ▾" else "🔧  开发者小工具  ▸"
            if (show) healthView.text = HealthLog.text(this)
        }
        findViewById<TextView>(R.id.tv_footer).text =
            "v${packageManager.getPackageInfo(packageName, 0).versionName} · made with ♡ by 字幕喵 🐾"

        preview = SubtitleView(this).apply { placeholder = getString(R.string.preview_placeholder) }
        findViewById<FrameLayout>(R.id.preview_container).apply {
            clipToOutline = true // 小山坡跟着圆角裁掉
            addView(
                preview,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM,
                ),
            )
        }

        baseUrlField = findViewById(R.id.et_base_url)
        apiKeyField = findViewById(R.id.et_api_key)
        modelField = findViewById(R.id.et_model)
        probeField = findViewById(R.id.et_probe)
        probeField.setText(SAMPLE_SENTENCE)
        noThinkBox = findViewById(R.id.cb_no_think)
        langField = findViewById(R.id.et_target_lang)
        subPromptField = findViewById(R.id.et_prompt_sub)
        pagePromptField = findViewById(R.id.et_prompt_page)
        extraBodyField = findViewById(R.id.et_extra_body)
        subPromptField.hint = Prompts.DEFAULT_SUBTITLE
        extraBodyField.hint = "如 {\"temperature\": 0.3}"
        pagePromptField.hint = Prompts.DEFAULT_PAGE
        val promptContainer = findViewById<View>(R.id.prompt_container)
        val promptHeader = findViewById<TextView>(R.id.tv_prompt_header)
        promptHeader.setOnClickListener {
            val show = promptContainer.visibility != View.VISIBLE
            promptContainer.visibility = if (show) View.VISIBLE else View.GONE
            promptHeader.text = if (show) "✏️  自定义提示词  ▾" else "✏️  自定义提示词  ▸"
        }
        findViewById<Button>(R.id.btn_prompt_default).setOnClickListener {
            if (subPromptField.text.isBlank()) subPromptField.setText(Prompts.DEFAULT_SUBTITLE)
            if (pagePromptField.text.isBlank()) pagePromptField.setText(Prompts.DEFAULT_PAGE)
        }
        findViewById<Button>(R.id.btn_probe).setOnClickListener {
            val cfg = saveLlmConfig() ?: return@setOnClickListener
            warnIfOverlayOff()
            LlmProbe.translate(cfg, probeField.text.toString().trim().ifEmpty { SAMPLE_SENTENCE })
        }

        demoButton = findViewById(R.id.btn_demo)
        loopBox = findViewById(R.id.cb_loop)
        llmModeButton = findViewById(R.id.rb_llm)
        prefetchBox = findViewById(R.id.cb_prefetch)
        renderPrefetchBox()
        findViewById<RadioGroup>(R.id.rg_mode).setOnCheckedChangeListener { _, _ -> renderPrefetchBox() }
        demoButton.setOnClickListener {
            if (DemoPlayer.isPlaying) {
                DemoPlayer.stop()
            } else if (llmModeButton.isChecked) {
                val cfg = saveLlmConfig() ?: return@setOnClickListener
                warnIfOverlayOff()
                DemoPlayer.startLlm(cfg, prefetch = prefetchBox.isChecked, loop = loopBox.isChecked)
            } else {
                warnIfOverlayOff()
                DemoPlayer.startSimulated(loop = loopBox.isChecked)
            }
        }

        logView = findViewById(R.id.tv_log)
        findViewById<Button>(R.id.btn_clear_log).setOnClickListener { DebugLog.clear() }

        val sizeLabel = findViewById<TextView>(R.id.text_size_label)
        val seek = findViewById<SeekBar>(R.id.seek_text_size)
        val currentSp = SubtitleStyle.textSp(this)
        seek.max = SubtitleStyle.MAX_TEXT_SP - SubtitleStyle.MIN_TEXT_SP
        seek.progress = currentSp - SubtitleStyle.MIN_TEXT_SP
        sizeLabel.text = getString(R.string.text_size_label, currentSp)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                val sp = SubtitleStyle.MIN_TEXT_SP + progress
                sizeLabel.text = getString(R.string.text_size_label, sp)
                if (fromUser) {
                    SubtitleStyle.setTextSp(this@MainActivity, sp)
                    SubtitleHub.notifyStyleChanged()
                }
            }

            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = Unit
        })

        findViewById<CheckBox>(R.id.cb_show_source).apply {
            isChecked = SubtitleStyle.showSource(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                SubtitleStyle.setShowSource(this@MainActivity, checked)
                SubtitleHub.notifyStyleChanged()
            }
        }

        findViewById<CheckBox>(R.id.cb_cat_ears).apply {
            isChecked = SubtitleStyle.catEars(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                SubtitleStyle.setCatEars(this@MainActivity, checked)
                SubtitleHub.notifyStyleChanged()
            }
        }

        pageFullBox = findViewById(R.id.cb_page_full)
        pageOnlyButton = findViewById(R.id.rb_page_only)
        showPageTrSettings()
        pageFullBox.setOnCheckedChangeListener { _, checked -> PageTrSettings.setFullPage(this, checked) }
        findViewById<RadioGroup>(R.id.rg_page_mode).setOnCheckedChangeListener { _, _ ->
            PageTrSettings.setOnlyTranslation(this, pageOnlyButton.isChecked)
        }

        findViewById<TextView>(R.id.adb_help).text = adbHelp()
        if (savedInstanceState == null) playEntrance(findViewById(R.id.content))
    }

    override fun onStart() {
        super.onStart()
        SubtitleHub.addSink(this)
        mascot.start()
        DemoPlayer.onStateChanged = { renderDemoButton() }
        renderDemoButton()
        DebugLog.listener = { logView.text = DebugLog.text() }
        logView.text = DebugLog.text()
    }

    override fun onResume() {
        super.onResume()
        if (AccessibilityGuard.tryAutoFix(this)) {
            Toast.makeText(this, "悬浮层掉线了，已经帮你自动重连 ฅ^•ﻌ•^ฅ", Toast.LENGTH_SHORT).show()
        }
        showLlmConfig()
        showPageTrSettings() // 浏览器里的按钮也会改
        renderStatus()
        // 从系统设置刚开启服务返回、或刚自动重连时，连接可能稍晚一点完成
        statusView.postDelayed({ renderStatus() }, 800)
    }

    override fun onStop() {
        SubtitleHub.removeSink(this)
        mascot.stop()
        DemoPlayer.onStateChanged = null
        DebugLog.listener = null
        super.onStop()
    }

    override fun onPause() {
        // 用户改过但还没点按钮，也帮他存下来；没改过就不写，避免覆盖 adb 推过来的配置
        val current = readLlmFields()
        if (current != shownConfig) persist(current)
        super.onPause()
    }

    override fun onSubtitle(line: SubtitleHub.Line?) = preview.bind(line)

    override fun onStyleChanged() {
        preview.applyStyle()
        preview.bind(SubtitleHub.current)
    }

    private fun renderStatus() {
        val state = AccessibilityGuard.state(this)
        val detail = findViewById<TextView>(R.id.a11y_detail)
        val openButton = findViewById<Button>(R.id.btn_open_a11y)
        when (state) {
            AccessibilityGuard.State.RUNNING -> {
                statusView.text = "✓ 悬浮层已就绪"
                statusView.setTextColor(getColor(R.color.mint))
                statusView.setBackgroundResource(R.drawable.chip_ok)
                detail.text = "字幕会浮在所有 App 最上层，按住字幕条可以上下拖动～"
                openButton.text = "无障碍设置"
            }
            AccessibilityGuard.State.ENABLED_NOT_RUNNING -> {
                statusView.text = "⚠ 掉线了：显示已开启，但没在运行"
                statusView.setTextColor(getColor(R.color.sakura_deep))
                statusView.setBackgroundResource(R.drawable.chip_warn)
                detail.text = "常见于被清理后台或刚更新 App。去无障碍设置里把「油管字幕 · 字幕悬浮层」关掉再打开就好；" +
                    "下面的防掉线设置能减少这种情况。"
                openButton.text = "去重新开启"
            }
            AccessibilityGuard.State.DISABLED -> {
                statusView.text = "✗ 还没开启无障碍"
                statusView.setTextColor(getColor(R.color.sakura_deep))
                statusView.setBackgroundResource(R.drawable.chip_warn)
                detail.text = "设置 → 无障碍 → 已下载的应用 →「油管字幕 · 字幕悬浮层」→ 开启。\n" +
                    "开关是灰色点不动？点「应用信息」→ 右上角 ⋮ →「允许受限制的设置」再回来。"
                openButton.text = "去开启"
            }
        }

        val battery = AccessibilityGuard.isIgnoringBatteryOptimizations(this)
        findViewById<TextView>(R.id.tv_battery).text =
            if (battery) "电池优化 ✓ 已加入白名单" else "电池优化：未加入白名单\n后台可能被系统回收"
        findViewById<Button>(R.id.btn_battery).visibility = if (battery) View.GONE else View.VISIBLE
        val autoFix = AccessibilityGuard.canAutoFix(this)
        findViewById<TextView>(R.id.tv_autofix).text =
            if (autoFix) "掉线自动恢复 ✓ 已开启\n打开 App 时发现掉线会自动重连" else "掉线自动恢复：未开启\n需要用电脑 adb 授权一次"
        findViewById<Button>(R.id.btn_autofix).text = if (autoFix) "说明" else "怎么开"

        val llmReady = LlmConfig.load(this).isComplete
        mascot.show(
            sad = state != AccessibilityGuard.State.RUNNING,
            message = when {
                state == AccessibilityGuard.State.DISABLED -> "先帮我打开「无障碍」嘛～ (>﹏<)"
                state == AccessibilityGuard.State.ENABLED_NOT_RUNNING -> "呜…悬浮层掉线了，重开一下就好 (；´д｀)"
                !llmReady -> "悬浮层好啦！再填一下大模型就完美 ✧"
                else -> "一切就绪～ 去看视频吧 (≧▽≦)/"
            },
        )
        if (findViewById<View>(R.id.dev_container).visibility == View.VISIBLE) healthView.text = HealthLog.text(this)
    }

    private fun showPageTrSettings() {
        pageFullBox.isChecked = PageTrSettings.fullPage(this)
        findViewById<RadioGroup>(R.id.rg_page_mode).check(
            if (PageTrSettings.onlyTranslation(this)) R.id.rb_page_only else R.id.rb_page_dual,
        )
    }

    private fun renderDemoButton() {
        demoButton.setText(if (DemoPlayer.isPlaying) R.string.demo_stop else R.string.demo_start)
    }

    /** 预翻译只对大模型模式有意义；模拟模式下置灰。 */
    private fun renderPrefetchBox() {
        prefetchBox.isEnabled = llmModeButton.isChecked
        prefetchBox.alpha = if (prefetchBox.isEnabled) 1f else 0.45f
    }

    /** 首次打开时各块依次从下面轻轻弹上来。 */
    private fun playEntrance(container: ViewGroup) {
        val rise = 24 * resources.displayMetrics.density
        for (i in 0 until container.childCount) {
            val v = container.getChildAt(i)
            val delay = 45L * i
            v.alpha = 0f
            v.translationY = rise
            v.animate().alpha(1f).setStartDelay(delay).setDuration(300).start()
            ObjectAnimator.ofFloat(v, View.TRANSLATION_Y, rise, 0f).apply {
                startDelay = delay
                duration = 520
                interpolator = OvershootInterpolator(1.2f)
                start()
            }
        }
    }

    private fun readLlmFields() = LlmConfig(
        baseUrlField.text.toString().trim(),
        apiKeyField.text.toString().trim(),
        modelField.text.toString().trim(),
        disableThinking = noThinkBox.isChecked,
        targetLanguage = langField.text.toString().trim().ifEmpty { LlmConfig.DEFAULT_LANG },
        subtitlePrompt = normalizePrompt(subPromptField, Prompts.DEFAULT_SUBTITLE),
        pagePrompt = normalizePrompt(pagePromptField, Prompts.DEFAULT_PAGE),
        extraBody = extraBodyField.text.toString().trim(),
    )

    /** 和默认一字不差就当没改（以后默认提示词升级也能跟上）。 */
    private fun normalizePrompt(field: EditText, default: String): String {
        val s = field.text.toString().trim()
        return if (s == default.trim()) "" else s
    }

    private fun persist(cfg: LlmConfig) {
        val old = shownConfig
        LlmConfig.save(this, cfg)
        shownConfig = cfg
        if (old.targetLanguage != cfg.targetLanguage || old.pagePrompt != cfg.pagePrompt) PageTranslator.clearCache()
    }

    private fun showLlmConfig() {
        val cfg = LlmConfig.load(this)
        shownConfig = cfg
        baseUrlField.setText(cfg.baseUrl)
        apiKeyField.setText(cfg.apiKey)
        modelField.setText(cfg.model)
        noThinkBox.isChecked = cfg.disableThinking
        langField.setText(cfg.targetLanguage)
        // 保持用户展开后点过「填入默认」的样子：没自定义时如果框里正好是默认文本就不清掉
        if (cfg.subtitlePrompt.isNotEmpty() || subPromptField.text.toString().trim() != Prompts.DEFAULT_SUBTITLE.trim()) {
            subPromptField.setText(cfg.subtitlePrompt)
        }
        if (cfg.pagePrompt.isNotEmpty() || pagePromptField.text.toString().trim() != Prompts.DEFAULT_PAGE.trim()) {
            pagePromptField.setText(cfg.pagePrompt)
        }
        extraBodyField.setText(cfg.extraBody)
    }

    /** 保存输入框里的配置；必填项不全时提示并返回 null。 */
    private fun saveLlmConfig(): LlmConfig? {
        val cfg = readLlmFields()
        persist(cfg)
        if (cfg.extraBody.isNotEmpty() && runCatching { org.json.JSONObject(cfg.extraBody) }.isFailure) {
            Toast.makeText(this, "额外请求参数不是合法 JSON，会被忽略哦", Toast.LENGTH_SHORT).show()
        }
        if (!cfg.isComplete) {
            Toast.makeText(this, "请先填写接口地址和模型", Toast.LENGTH_SHORT).show()
            return null
        }
        return cfg
    }

    private fun warnIfOverlayOff() {
        if (!SubtitleAccessibilityService.isRunning) {
            Toast.makeText(this, R.string.toast_overlay_off, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAutoFixHelp() {
        val granted = AccessibilityGuard.canAutoFix(this)
        val msg = if (granted) {
            "已经授权啦 ✓\n\n打开 App 或内置浏览器时，如果发现悬浮层掉线，会自动把无障碍服务重新打开，不用再去系统设置里找。"
        } else {
            "手机打开「USB 调试」连上电脑，执行一次下面的命令（只需一次；卸载重装后要重新授权）：\n\n" +
                "${AccessibilityGuard.GRANT_COMMAND}\n\n之后打开 App 时发现悬浮层掉线，会自动重新打开无障碍服务。"
        }
        val builder = AlertDialog.Builder(this)
            .setTitle("掉线自动恢复")
            .setMessage(msg)
            .setPositiveButton("好的", null)
        if (!granted) {
            builder.setNeutralButton("复制命令") { _, _ ->
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("adb", AccessibilityGuard.GRANT_COMMAND))
                Toast.makeText(this, "已复制 ✓", Toast.LENGTH_SHORT).show()
            }
        }
        builder.show()
    }

    private fun adbHelp(): String {
        val c = "adb shell am broadcast -n $packageName/.ControlReceiver"
        return """
            # 内置演示（--ez loop true 循环；--es mode llm 用大模型）
            $c --es cmd demo
            $c --es cmd demo --es mode llm --ez loop true
            $c --es cmd stop
            # 配置大模型 / 用大模型翻译一句
            $c --es cmd config --es base_url https://api.deepseek.com --es model deepseek-chat --es api_key sk-xxx
            $c --es cmd translate --es src 'Hello world'
            # 逐段流式推送一条字幕
            $c --es cmd begin --es src 'Hello world'
            $c --es cmd append --es zh '你好，'
            $c --es cmd append --es zh '世界'
            $c --es cmd finish
            $c --es cmd clear
        """.trimIndent()
    }

    private companion object {
        const val SAMPLE_SENTENCE = "Honestly, I didn't expect this little trick to work so well, but it totally did."
    }
}
