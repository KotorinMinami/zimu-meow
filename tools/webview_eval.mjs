#!/usr/bin/env node
// 在 App 内置浏览器（调试版）的 YouTube 页面里执行一段 JS 并打印结果，用于排查取字幕问题。
//   adb forward tcp:9222 localabstract:$(adb shell cat /proc/net/unix | grep -o 'webview_devtools_remote_[0-9]*' | head -1)
//   node tools/webview_eval.mjs 'document.getElementById("movie_player").getOption("captions", "tracklist", {includeAsr: true})'
const expr = process.argv[2];
const list = await (await fetch('http://127.0.0.1:9222/json')).json();
const page = list.find(t => t.type === 'page' && /youtube\.com/.test(t.url)) || list[0];
const ws = new WebSocket(page.webSocketDebuggerUrl);
ws.onopen = () => ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate',
  params: { expression: expr, awaitPromise: true, returnByValue: true, userGesture: true } }));
ws.onmessage = ev => {
  const m = JSON.parse(ev.data);
  if (m.id !== 1) return;
  const r = m.result || {};
  if (r.exceptionDetails) console.log('EXCEPTION', r.exceptionDetails.exception && r.exceptionDetails.exception.description);
  else console.log(JSON.stringify(r.result && ('value' in r.result ? r.result.value : r.result.description), null, 1));
  ws.close();
  process.exit(0);
};
setTimeout(() => { console.log('timeout'); process.exit(1); }, 8000);
