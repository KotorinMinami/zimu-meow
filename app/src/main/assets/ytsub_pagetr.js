// 网页翻译（类似「沉浸式翻译」），在 YouTube 和 Reddit 页面 document start 注入。
//  - 整页模式：找出标题 / 正文 / 评论等文字块，只翻译进入视口附近的，滚动、列表复用、局部刷新时自动补上；
//  - 点选模式（指哪打哪）：点一段文字就只翻这一段，再点一次（原文或译文）还原；点中文字时不会触发页面跳转；
//  - 显示：双语（译文插在原文下面）或只看译文（原文隐藏，译文顶替它的位置）。
// 每个站点一份规则（SITES），其余逻辑共用。
// 翻译由 App 完成：页面 → App 用 ytsubNative.postMessage（type 以 pt_ 开头），App → 页面走 message 事件。
// sid 区分页面实例：整页重新加载后，旧页面迟到的回复（id 会重复）直接丢掉。
(function () {
  'use strict';
  var native = window.ytsubNative;
  if (window.__ytsubPageTr || !native) return;
  window.__ytsubPageTr = true;

  // ---- 站点规则 ----
  //  host：可能是「一段文字」的元素；content：内容区，整页模式下这里的文字不设字数门槛；
  //  chrome：界面元素和元信息（按钮、导航、作者、时间、广告……），整页模式跳过；
  //  nest：文字块嵌套时取外层（YouTube 的 attributed string 会套娃）还是取内层（Reddit 的 li > p 取 p）；
  //  quiet：这些区域里的 DOM 变化不触发重新扫描（一直在跳的计时器之类）。
  var SITES = {
    youtube: {
      // 新版组件里几乎所有文字都在 yt-core-attributed-string 渲染出的这个 span 里
      host: 'span.ytAttributedStringHost, .yt-core-attributed-string',
      content: [
        '.ytLockupMetadataViewModelTitle', // 首页 / 搜索的视频标题
        '.shortsLockupViewModelHostMetadataTitle', // Shorts 标题
        '.media-item-headline', // 播放页下方的相关视频
        '.YtmCompactMediaItemHeadline',
        '.ytVideoMetadataViewModelTitle', // 播放页标题
        '.ytVideoTitleHeaderViewModelTitle', // 简介面板里的标题
        'collapsible-string', // 简介正文
        '.YtmCommentRendererText', // 评论
        '.ytCommentsEntryPointTeaserViewModelTeaser', // 播放页上的评论预览
      ],
      chrome: [
        'ytm-pivot-bar-renderer', 'ytm-mobile-topbar-renderer', 'ytm-chip-cloud-chip-renderer',
        'ytm-feed-filter-chip-bar-renderer', 'badge-shape', '.ytSpecButtonShapeNextHost',
        'yt-content-metadata-view-model', 'ytm-badge-and-byline-renderer', '.YtmCommentRendererHeader',
        'yt-video-subtitle-view-model', '.html5-video-player', 'ytm-menu-renderer', 'ad-slot-renderer',
        '.ytVideoAttributeViewModelHost', // 简介里的歌曲 / 人物卡片（基本是名字）
        'ytm-playlist-panel-entry-point', // 播放列表「下一个」小条，高度固定
      ],
      nest: 'outer',
      quiet: '.html5-video-player', // 进度时间一直在变
    },
    reddit: {
      // 新版（shreddit）的标题和 Markdown 正文都在 light DOM 里（通过 slot 投进组件），段落按 p / li / 标题拆
      host: 'p, li, h1, h2, h3, h4, h5, h6, blockquote, a[slot=title], a.title',
      content: [
        '[slot=title]', // 信息流 / 帖子页的标题
        '[slot=text-body]', // 帖子正文
        '[slot=comment]', // 评论
        '.md', // 其他 Markdown 内容（旧版 old.reddit 的正文和评论也是 .md）
        '.i18n-list-item-post-title', // 帖子页下方的相关帖子
        'a.title', // 旧版的帖子标题
      ],
      chrome: [
        'faceplate-screen-reader-content', // 给读屏用的隐藏副本
        'shreddit-ad-post', 'shreddit-comments-page-ad', 'ad-event-tracker', '.promotedlink',
        'reddit-header-small', 'reddit-header-large', 'header', 'nav', 'faceplate-tracker[noun=user_menu]',
        'shreddit-post-flair', '.flair', 'faceplate-timeago', '[slot=authorName]', '[slot=credit-bar]',
        '.feed-card-text-preview', // 信息流里的正文预览只露三行，点进帖子再翻完整正文
        'pre', 'code',
      ],
      nest: 'inner',
      quiet: 'faceplate-timeago',
    },
  };
  var SITE_NAME = /(^|\.)reddit\.com$/.test(location.hostname) ? 'reddit' : 'youtube';
  var SITE = SITES[SITE_NAME];
  var HOST = SITE.host, CONTENT = SITE.content.join(','), CHROME = SITE.chrome.join(',');
  var TAG = 'ytsub-tr';
  document.documentElement.classList.add('ytsub-site-' + SITE_NAME);

  var fullOn = false, pickOn = false, onlyMode = false;
  var states = new WeakMap(); // 文字块元素 -> { src, status, tr, text }
  var tracked = new Set(); // 当前带着译文节点（或正在翻译）的块
  var cache = new Map(); // 原文 -> 译文
  var pending = new Map(); // 原文 -> 请求 id
  var idToSrc = new Map();
  var streaming = new Map(); // 原文 -> 流式中的半截译文
  var nextId = 1, outbox = [], outPrio = [], flushTimer = 0;
  var sid = Math.random().toString(36).slice(2);
  var io = null, mo = null, scanTimer = 0;

  // type 放在第一个字段：App 只看开头就能分辨是不是网页翻译的消息
  function post(msg) {
    msg.sid = sid;
    try { native.postMessage(JSON.stringify(msg)); } catch (e) {}
  }

  // ---- 文字和语言判断 ----
  /** 块里的原文（不含我们插进去的译文），空白规整过。 */
  function textOf(el) {
    var out = '';
    if (el.querySelector(TAG)) {
      var w = document.createTreeWalker(el, NodeFilter.SHOW_TEXT, {
        acceptNode: function (n) { return n.parentElement.closest(TAG) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT; },
      }), n;
      while ((n = w.nextNode())) out += n.data;
    } else {
      out = el.textContent;
    }
    return out.replace(/[ \t\u00a0]+/g, ' ').replace(/ *\n */g, '\n').replace(/\n{3,}/g, '\n\n').trim().slice(0, 6000);
  }

  /** 是否值得翻译：去掉网址 / @ / # / r/ u/ 后，非中文字母够多；minWords 是空格分词语言的最少词数。 */
  function needsTranslate(src, minWords) {
    var t = src.replace(/https?:\/\/\S+/g, ' ').replace(/[@#][^\s]+/g, ' ').replace(/\b[ru]\/\w+/g, ' ');
    if (/[぀-ヿ가-힯]/.test(t)) return true; // 日文假名 / 韩文
    var letters = (t.match(/\p{L}/gu) || []).length;
    var han = (t.match(/\p{Script=Han}/gu) || []).length;
    if (letters - han < 2 || han * 2 >= letters) return false; // 基本是中文，或者几乎没有字母
    var words = t.split(/\s+/).filter(function (w) { return /\p{L}/u.test(w); }).length;
    return words >= minWords || (words === 1 && letters - han >= 12); // 泰文等不用空格分词的语言
  }

  /** 按站点的嵌套规则，这个元素是不是一个独立的文字块。 */
  function isBlock(host) {
    if (SITE.nest === 'outer') return !(host.parentElement && host.parentElement.closest(HOST));
    return !host.querySelector(HOST);
  }

  function isCandidate(host) {
    if (host.closest(CHROME) || host.closest(TAG) || host.isContentEditable || !isBlock(host)) return false;
    var src = textOf(host);
    return host.closest(CONTENT) ? needsTranslate(src, 1) : needsTranslate(src, 4);
  }

  // ---- 和 App 通信 ----
  function request(src, prio) {
    if (pending.has(src)) return;
    var id = nextId++;
    pending.set(src, id);
    idToSrc.set(id, src);
    (prio ? outPrio : outbox).push({ id: id, text: src });
    if (prio) { clearTimeout(flushTimer); flush(); } else if (!flushTimer) flushTimer = setTimeout(flush, 150);
  }

  function flush() {
    flushTimer = 0;
    if (outPrio.length) post({ type: 'pt_req', prio: true, items: outPrio.splice(0) });
    if (outbox.length) post({ type: 'pt_req', items: outbox.splice(0) });
  }

  native.addEventListener('message', function (e) {
    var m;
    try { m = JSON.parse(e.data); } catch (err) { return; }
    if (m.type === 'pt_state') return applyState(m);
    if (m.sid !== sid) return;
    var src = idToSrc.get(m.id);
    if (src == null) return;
    if (m.type === 'pt_partial') {
      streaming.set(src, m.text);
    } else {
      streaming.delete(src);
      pending.delete(src);
      idToSrc.delete(m.id);
      if (m.type === 'pt_done') {
        cache.set(src, m.text);
        if (cache.size > 3000) cache.delete(cache.keys().next().value);
      }
    }
    tracked.forEach(function (host) {
      var st = states.get(host);
      if (st.src !== src || st.status === 'off') return;
      if (m.type === 'pt_partial') { st.status = 'stream'; st.text = m.text; }
      else if (m.type === 'pt_done') { st.status = 'done'; st.text = m.text; }
      else { st.status = 'err'; st.text = m.msg || ''; }
      render(host, st);
    });
  });

  function applyState(m) {
    onlyMode = m.mode === 'only';
    document.documentElement.classList.toggle('ytsub-only', onlyMode);
    if (m.pick !== pickOn) { pickOn = !!m.pick; if (!pickOn) clearHighlight(); }
    if (m.on !== fullOn) {
      fullOn = !!m.on;
      if (fullOn) { ensureObservers(); scheduleScan(0); } else { clearAll(); }
    }
  }

  // ---- 渲染 ----
  /**
   * 译文节点紧跟在原文后面（同一个父元素）。原文带 slot（Reddit 组件）时译文也带同一个 slot，
   * 才会被投到组件里同一个位置。块级原文记下它的外边距和字体：双语时把译文贴到原文下方、只看译文时顶替原文；
   * 字体要照抄，因为 slot 进组件的译文继承的是组件内部容器的字体，和原文身上 class 给的不一样。
   */
  function placeTr(host, st) {
    if (!st.tr) {
      var tr = st.tr = document.createElement(TAG);
      tr.setAttribute('translate', 'no');
      var slot = host.getAttribute('slot');
      if (slot) tr.setAttribute('slot', slot);
      var cs = getComputedStyle(host);
      st.kind = cs.display === 'inline' ? 'inl' : cs.display === 'list-item' ? 'li' : 'blk';
      if (st.kind !== 'inl') {
        tr.style.setProperty('--ytsub-mt', cs.marginTop);
        tr.style.setProperty('--ytsub-mb', cs.marginBottom);
        // 原文自己用内边距 / 外边距缩进的（Reddit 帖子页标题），译文也缩进同样多，左边的粉条才和文字对齐
        tr.style.setProperty('--ytsub-ml', (parseFloat(cs.marginLeft) + parseFloat(cs.paddingLeft) || 0) + 'px');
        tr.style.setProperty('--ytsub-mr', (parseFloat(cs.marginRight) + parseFloat(cs.paddingRight) || 0) + 'px');
        tr.style.setProperty('--ytsub-font', cs.fontWeight + ' ' + cs.fontSize + '/' + cs.lineHeight + ' ' + cs.fontFamily);
        tr.style.setProperty('--ytsub-color', cs.color);
      }
    }
    if (host.parentNode && (st.tr.parentNode !== host.parentNode || st.tr.previousSibling !== host)) {
      host.parentNode.insertBefore(st.tr, host.nextSibling);
    }
  }

  function render(host, st) {
    placeTr(host, st);
    var tr = st.tr;
    tr.className = 'ytsub-' + st.status + ' ytsub-' + st.kind;
    if (st.status === 'wait') tr.textContent = '';
    else if (st.status === 'err') tr.textContent = '⚠ ' + (st.text || '翻译失败') + '（点这里重试）';
    else tr.textContent = st.text;
  }

  function start(host, st, prio) {
    tracked.add(host);
    host.setAttribute('data-ytsub-host', ''); // 只看译文时靠它把原文藏起来
    if (cache.has(st.src)) { st.status = 'done'; st.text = cache.get(st.src); }
    else if (streaming.has(st.src)) { st.status = 'stream'; st.text = streaming.get(st.src); }
    else { st.status = 'wait'; request(st.src, prio); }
    render(host, st);
  }

  function removeTr(host, st) {
    if (st.tr) st.tr.remove();
    tracked.delete(host);
  }

  function clearAll() {
    tracked.forEach(function (host) { removeTr(host, states.get(host)); states.delete(host); });
    tracked.clear();
    document.querySelectorAll(TAG).forEach(function (n) { n.remove(); });
    if (io) { io.disconnect(); io = null; }
    if (mo && !pickOn) { mo.disconnect(); mo = null; }
    states = new WeakMap();
  }

  // ---- 整页模式：扫描 + 视口 ----
  function ensureObservers() {
    if (!io && fullOn) {
      io = new IntersectionObserver(function (entries) {
        entries.forEach(function (en) {
          if (!en.isIntersecting) return;
          io.unobserve(en.target);
          var st = states.get(en.target);
          if (st && st.status === 'seen' && st.src === textOf(en.target)) start(en.target, st, false);
        });
      }, { rootMargin: '300px 0px 800px 0px' });
    }
    if (!mo && document.body) {
      var ignore = TAG + (SITE.quiet ? ',' + SITE.quiet : '');
      mo = new MutationObserver(function (records) {
        for (var i = 0; i < records.length; i++) {
          var r = records[i], t = r.target.nodeType === 1 ? r.target : r.target.parentElement;
          if (!t || !t.closest || t.closest(ignore)) continue; // 自己的译文节点，或者一直在变的区域
          if (r.type === 'childList' && r.addedNodes.length === 1 && r.addedNodes[0].nodeName === 'YTSUB-TR') continue;
          scheduleScan(400);
          return;
        }
      });
      mo.observe(document.body, { childList: true, subtree: true, characterData: true });
    }
  }

  function scheduleScan(delay) {
    if (!scanTimer) scanTimer = setTimeout(scan, delay);
  }

  function scan() {
    scanTimer = 0;
    if (!document.body) { scheduleScan(300); return; }
    ensureObservers();
    // 已经翻过的块：列表复用后原文变了就重来；译文节点被页面冲掉了就补回去
    tracked.forEach(function (host) {
      var st = states.get(host);
      if (!host.isConnected) { tracked.delete(host); return; }
      if (textOf(host) !== st.src) {
        removeTr(host, st);
        states.delete(host);
        return;
      }
      if (st.tr && st.tr.previousSibling !== host) placeTr(host, st);
    });
    if (!fullOn) return;
    document.querySelectorAll(HOST).forEach(function (host) {
      var st = states.get(host);
      if (st) {
        if (st.status !== 'skip' && st.status !== 'off' && st.status !== 'seen') return;
        if (st.src === textOf(host)) return; // 没变化
      }
      var src = textOf(host);
      if (!isCandidate(host)) { states.set(host, { src: src, status: 'skip' }); return; }
      states.set(host, { src: src, status: 'seen' });
      io.observe(host);
    });
  }

  // ---- 点选模式 ----
  /**
   * 某个元素属于哪个文字块：先按站点规则找 host（外层 / 内层），找不到就找第一个有直接文字的祖先。
   * 只认主文档里的元素：组件 Shadow DOM 里的是按钮之类的界面文字，样式也进不去。
   */
  function blockAt(el) {
    if (el && el.nodeType !== 1) el = el.parentElement;
    if (!el || el.getRootNode() !== document) return null;
    var tr = el.closest(TAG);
    if (tr) return tr.previousSibling && tr.previousSibling.nodeType === 1 ? tr.previousSibling : null;
    var host = el.closest(HOST);
    if (host && SITE.nest === 'outer') {
      for (var p = host.parentElement && host.parentElement.closest(HOST); p; p = p.parentElement && p.parentElement.closest(HOST)) host = p;
    }
    if (host) return host;
    for (var e = el, i = 0; e && e !== document.body && i < 5; e = e.parentElement, i++) {
      for (var c = e.firstChild; c; c = c.nextSibling) {
        if (c.nodeType === 3 && /\p{L}/u.test(c.data)) return e;
      }
    }
    return null;
  }

  /**
   * 手指下面的文字块。Reddit 的帖子卡片上盖着一层透明的整卡链接，点到的总是它，
   * 所以点中的元素不属于任何文字块时，再按坐标往下层找。
   */
  function blockUnder(e) {
    var path = e.composedPath ? e.composedPath() : [e.target];
    var b = blockAt(path[0]) || blockAt(e.target);
    if (b || e.clientX == null) return b;
    var stack = document.elementsFromPoint(e.clientX, e.clientY);
    for (var i = 0; i < stack.length && i < 8; i++) {
      if ((b = blockAt(stack[i]))) return b;
    }
    return null;
  }

  function isShown(host) {
    var st = states.get(host);
    return !!(st && st.tr && st.tr.isConnected && st.status !== 'off' && st.status !== 'seen' && st.status !== 'skip');
  }

  function togglePick(host) {
    var st = states.get(host);
    if (isShown(host)) {
      if (st.status === 'err') { st.status = 'wait'; pending.delete(st.src); start(host, st, true); return; }
      removeTr(host, st);
      st.status = 'off'; // 用户关掉的，整页模式也不再自动加回来（除非原文变了）
      return;
    }
    st = { src: textOf(host), status: 'wait' };
    states.set(host, st);
    start(host, st, true);
    ensureObservers();
  }

  var highlighted = null, hlTimer = 0;
  function highlight(el) {
    clearHighlight();
    if (!el) return;
    highlighted = el;
    el.classList.add('ytsub-aim');
  }
  function clearHighlight() {
    clearTimeout(hlTimer);
    if (highlighted) highlighted.classList.remove('ytsub-aim');
    highlighted = null;
  }

  function pickTarget(e) {
    var host = blockUnder(e);
    if (!host) return null;
    if (isShown(host)) return host;
    return needsTranslate(textOf(host), 2) ? host : null; // 单个词（more、Reply 之类）照常点击
  }

  window.addEventListener('pointerdown', function (e) {
    if (pickOn) highlight(pickTarget(e));
  }, true);
  ['pointerup', 'pointercancel'].forEach(function (t) {
    window.addEventListener(t, function () { if (highlighted) hlTimer = setTimeout(clearHighlight, 250); }, true);
  });
  window.addEventListener('scroll', function () { if (highlighted) clearHighlight(); }, true);
  window.addEventListener('click', function (e) {
    var host = null;
    if (pickOn) {
      host = pickTarget(e);
    } else if (document.querySelector(TAG + '.ytsub-err')) {
      // 整页模式下翻译失败的，点那行提示重试（Reddit 卡片上有透明链接盖着，也按坐标找一下）
      var err = TAG + '.ytsub-err', line = e.target.closest && e.target.closest(err);
      if (!line && e.clientX != null) line = document.elementsFromPoint(e.clientX, e.clientY).filter(function (x) { return x.matches(err); })[0];
      if (line) host = blockAt(line);
    }
    if (!host) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    togglePick(host);
  }, true);

  // ---- 样式 ----
  function ensureStyle() {
    if (document.getElementById('ytsub-pagetr-style')) return true;
    var root = document.head || document.documentElement;
    if (!root) return false;
    var s = document.createElement('style');
    s.id = 'ytsub-pagetr-style';
    s.textContent = [
      TAG + '{display:block;margin:3px 0 1px;padding-left:7px;border-left:2px solid rgba(255,126,168,.8);',
      'white-space:pre-wrap;opacity:.92;font-weight:inherit;-webkit-line-clamp:unset}',
      // 块级原文（段落 / 标题）：抵消原文的下边距，译文贴在原文下方，再把下边距还给下一段
      TAG + ':is(.ytsub-blk,.ytsub-li){margin:calc(2px - var(--ytsub-mb,0px)) var(--ytsub-mr,0) var(--ytsub-mb,1px) var(--ytsub-ml,0);',
      'font:var(--ytsub-font);color:var(--ytsub-color)}',
      TAG + '.ytsub-wait{display:inline;border:0;padding:0;margin:0 0 0 4px}',
      TAG + '.ytsub-wait::after{content:"\\22EF";color:#ff7ea8;animation:ytsub-blink 1s infinite}',
      TAG + '.ytsub-stream::after{content:"\\258D";color:#ff7ea8}',
      TAG + '.ytsub-err{color:#f2638f;font-size:.85em;opacity:1}',
      '@keyframes ytsub-blink{50%{opacity:.2}}',
      // YouTube 双语：放开译文所在两层容器上的截断（标题的 line-clamp / max-height / 固定高度）；简介收起时不动
      'html.ytsub-site-youtube:not(.ytsub-only) :not(collapsible-string,.collapsed-string,.collapsed-string-container):has(> ' + TAG + ':not(.ytsub-wait)),',
      'html.ytsub-site-youtube:not(.ytsub-only) :not(collapsible-string,.collapsed-string,.collapsed-string-container):has(> * > ' + TAG + ':not(.ytsub-wait))',
      '{-webkit-line-clamp:unset!important;max-height:none!important;height:auto!important}',
      // 只看译文：原文藏起来，译文顶替它（行内的接在原处；块级的沿用原文的外边距；列表项保留圆点）
      'html.ytsub-only ' + TAG + '{border:0;padding:0;opacity:1}',
      'html.ytsub-only ' + TAG + '.ytsub-inl{display:inline;margin:0}',
      'html.ytsub-only ' + TAG + ':is(.ytsub-blk,.ytsub-li){margin:var(--ytsub-mt,0) var(--ytsub-mr,0) var(--ytsub-mb,0) var(--ytsub-ml,0)}',
      'html.ytsub-only ' + TAG + '.ytsub-li:is(.ytsub-stream,.ytsub-done){display:list-item}',
      'html.ytsub-only ' + TAG + '.ytsub-wait{margin-left:4px}',
      'html.ytsub-only [data-ytsub-host]:has(+ ' + TAG + ':is(.ytsub-stream,.ytsub-done)){display:none!important}',
      // 点选时瞄准的那一段
      '.ytsub-aim{background:rgba(255,126,168,.22)!important;border-radius:6px;box-shadow:0 0 0 3px rgba(255,126,168,.22)}',
    ].join('\n');
    root.appendChild(s);
    return true;
  }
  (function waitHead() { if (!ensureStyle()) setTimeout(waitHead, 50); })();

  post({ type: 'pt_hello' });
})();
