// 在 m.youtube.com / www.youtube.com 页面开始加载时注入（document start）。
//  1) 截获播放器自己发出的字幕请求（/api/timedtext），把内容交给 App；
//     （不自己拉字幕：现在的字幕请求需要播放器生成的 PO token）
//  2) 自动打开字幕（播放器只有开了字幕才会去拉），并隐藏网页自带的字幕；
//  3) 播放中每 100ms 上报视频时间，广告期间上报 ad 状态。
(function () {
  'use strict';
  if (window.__ytsubInstalled) return;
  window.__ytsubInstalled = true;

  function post(msg) {
    try { if (window.ytsubNative) window.ytsubNative.postMessage(JSON.stringify(msg)); } catch (e) {}
  }
  function log(s) { post({ type: 'log', msg: String(s) }); }
  function abs(u) { try { return new URL(u, location.href).href; } catch (e) { return String(u); } }
  function isTimedText(u) { return typeof u === 'string' && u.indexOf('/api/timedtext') !== -1; }
  function currentVideoId() {
    try {
      var u = new URL(location.href);
      if (u.pathname === '/watch') return u.searchParams.get('v');
      var m = u.pathname.match(/^\/shorts\/([\w-]{6,})/);
      if (m) return m[1];
    } catch (e) {}
    return null;
  }
  function reportCaptions(url, body) {
    post({ type: 'captions', videoId: currentVideoId(), url: abs(url), body: body });
  }

  // ---- 1) 截获字幕请求 ----
  var XHR = XMLHttpRequest.prototype, origOpen = XHR.open, origSend = XHR.send;
  XHR.open = function (method, url) {
    this.__ytsubUrl = String(url);
    return origOpen.apply(this, arguments);
  };
  XHR.send = function () {
    var xhr = this;
    if (isTimedText(xhr.__ytsubUrl)) {
      xhr.addEventListener('load', function () {
        try {
          var body;
          if (xhr.responseType === '' || xhr.responseType === 'text') body = xhr.responseText;
          else if (xhr.response instanceof ArrayBuffer) body = new TextDecoder().decode(xhr.response);
          else body = typeof xhr.response === 'string' ? xhr.response : JSON.stringify(xhr.response);
          reportCaptions(xhr.__ytsubUrl, body);
        } catch (e) { log('xhr capture failed: ' + e); }
      });
    }
    return origSend.apply(this, arguments);
  };
  var origFetch = window.fetch;
  if (origFetch) {
    window.fetch = function (input, init) {
      var url = (typeof Request !== 'undefined' && input instanceof Request) ? input.url : String(input);
      var p = origFetch.apply(this, arguments);
      if (isTimedText(url)) {
        p.then(function (r) { return r.clone().text(); })
          .then(function (t) { reportCaptions(url, t); })
          .catch(function (e) { log('fetch capture failed: ' + e); });
      }
      return p;
    };
  }

  // 让播放器默认开字幕（YouTube 自己的「记住字幕开关」设置）
  try {
    if (!localStorage.getItem('yt-player-sticky-caption')) {
      var now = Date.now();
      localStorage.setItem('yt-player-sticky-caption',
        JSON.stringify({ data: 'true', expiration: now + 30 * 86400000, creation: now }));
    }
  } catch (e) {}

  // ---- 2) 隐藏网页自带字幕 ----
  function ensureStyle() {
    if (document.getElementById('ytsub-style')) return;
    var root = document.head || document.documentElement;
    if (!root) return;
    var s = document.createElement('style');
    s.id = 'ytsub-style';
    s.textContent = '.ytp-caption-window-container,.caption-window,.captions-text{display:none!important}';
    root.appendChild(s);
  }

  // ---- 3) 自动开字幕 ----
  var captionsOnFor = null, attempts = 0, noCaptionsReported = false;
  function player() { return document.getElementById('movie_player') || document.querySelector('.html5-video-player'); }
  function pickTrack(list) {
    function isAsr(t) { return t.kind === 'asr'; }
    function isEn(t) { return /^en/.test(t.languageCode || ''); }
    return list.find(function (t) { return !isAsr(t) && isEn(t); }) ||
      list.find(function (t) { return !isAsr(t); }) ||
      list.find(isAsr) || list[0];
  }
  function ensureCaptions(vid) {
    if (captionsOnFor === vid) return;
    attempts++;
    var p = player();
    if (p && typeof p.getOption === 'function') {
      try {
        if (typeof p.loadModule === 'function') p.loadModule('captions');
        var list = p.getOption('captions', 'tracklist', { includeAsr: true }) || [];
        if (list.length) {
          var t = pickTrack(list);
          p.setOption('captions', 'track', t);
          captionsOnFor = vid;
          log('打开字幕：' + (t.languageCode || '?') + (t.kind === 'asr' ? '（自动生成）' : '') + '，共 ' + list.length + ' 条轨道');
          return;
        }
      } catch (e) {
        if (attempts % 50 === 1) log('ensureCaptions: ' + e);
      }
    }
    if (attempts === 150 && !noCaptionsReported) { // 约 15 秒还没拿到轨道列表
      noCaptionsReported = true;
      post({ type: 'nocaptions', videoId: vid });
      log('没找到字幕轨道（player=' + !!p + ', getOption=' + !!(p && p.getOption) + '）');
    }
  }

  // ---- 4) 上报视频切换 / 播放器位置 / 时间 / 广告 ----
  var lastVid, lastAd = false, lastRectKey = '';
  function reportRect(vid) {
    var msg = { type: 'rect', visible: false }, key = 'none';
    var el = vid && !document.fullscreenElement && (document.getElementById('player-container-id') || player());
    if (el) {
      var r = el.getBoundingClientRect();
      if (r.height > 0 && r.bottom > 0 && r.top < innerHeight) {
        msg = { type: 'rect', visible: true, top: r.top, bottom: r.bottom, dpr: window.devicePixelRatio || 1 };
        key = Math.round(r.top) + ',' + Math.round(r.bottom);
      }
    }
    if (key !== lastRectKey) { lastRectKey = key; post(msg); }
  }
  function tick() {
    ensureStyle();
    var vid = currentVideoId();
    if (vid !== lastVid) {
      lastVid = vid; captionsOnFor = null; attempts = 0; noCaptionsReported = false; lastAd = false;
      post({ type: 'video', videoId: vid });
    }
    reportRect(vid);
    if (!vid) return;
    var v = document.querySelector('video');
    if (!v) return;
    var p = player();
    var ad = !!(p && p.classList && (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting')));
    if (ad !== lastAd) { lastAd = ad; post({ type: 'ad', videoId: vid, ad: ad }); }
    if (ad) return;
    ensureCaptions(vid);
    if (!v.paused) post({ type: 'time', videoId: vid, ms: Math.round(v.currentTime * 1000) });
  }
  setInterval(tick, 100);
  document.addEventListener('seeked', function (e) {
    var v = e.target;
    if (v && v.tagName === 'VIDEO' && !lastAd) post({ type: 'time', videoId: currentVideoId(), ms: Math.round(v.currentTime * 1000) });
  }, true);
})();
