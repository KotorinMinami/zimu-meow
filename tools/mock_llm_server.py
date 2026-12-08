#!/usr/bin/env python3
"""本地模拟 OpenAI 兼容接口（/chat/completions，SSE 流式），没有 API Key 时联调用。

用法:
  python3 tools/mock_llm_server.py [--port 8787] [--key test-key] [--ttft 0.6] [--think] [--strict]
  --strict：像 OpenAI 一样拒绝不认识的请求参数（400），用来验证「关思考参数不认就去掉重试」。
  日志里的 conn=端口号 相同表示复用了同一条 TCP 连接（HTTP/1.1 keep-alive + chunked）。
  模拟器里接口地址填 http://10.0.2.2:8787 ，真机填电脑的局域网 IP。
不做真翻译：返回「【模拟译文】首词…尾词（N 词）」，方便核对每句字幕和译文是否对得上。
网页翻译的批量请求（<seg id="n">原文</seg>）按同样的格式逐段回「【译】…」。
"""
import argparse
import json
import random
import re
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ARGS = None


def fake_translation(src):
    words = re.findall(r"[A-Za-z0-9']+", src)
    if not words:
        return "【模拟译文】（空）"
    return "【模拟译文】%s…%s（共 %d 个词）" % (words[0], words[-1], len(words))


def fake_page_translation(src):
    words = re.findall(r"[^\s]+", src)
    head = " ".join(words[:4])
    return "【译】%s%s（%d 词）" % (head, "…" if len(words) > 4 else "", len(words))


def chunks(text):
    i = 0
    while i < len(text):
        n = random.randint(1, 3)
        yield text[i:i + n]
        i += n


KNOWN = {"model", "stream", "messages", "temperature", "max_tokens", "top_p"}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        print("[mock] GET %s conn=%d (warm-up)" % (self.path, self.client_address[1]), flush=True)
        self._json(404, {"error": {"message": "mock: GET not supported"}})

    def _json(self, code, obj):
        data = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        if not self.path.endswith("/chat/completions"):
            return self._json(404, {"error": {"message": "mock: unknown path " + self.path}})
        if ARGS.key and self.headers.get("Authorization") != "Bearer " + ARGS.key:
            return self._json(401, {"error": {"message": "Incorrect API key provided (mock)"}})
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))))
        extra = {k: v for k, v in body.items() if k not in {"model", "stream", "messages"}}
        conn = self.client_address[1]
        if ARGS.strict and set(body) - KNOWN:
            print("[mock] conn=%d 400 unknown params %s" % (conn, sorted(set(body) - KNOWN)), flush=True)
            return self._json(400, {"error": {"message": "Unrecognized request argument supplied: %s" % ",".join(sorted(set(body) - KNOWN))}})
        user = body["messages"][-1]["content"]
        segs = re.findall(r'<seg id="(\d+)">([\s\S]*?)</seg>', user)
        if segs:
            text = "\n".join('<seg id="%s">%s</seg>' % (i, fake_page_translation(t)) for i, t in segs)
            print("[mock] conn=%d model=%s extra=%s page segs=%d first=%r" % (conn, body.get("model"), json.dumps(extra), len(segs), segs[0][1][:40]), flush=True)
        else:
            src = re.split(r"【当前】\n|请翻译这一句：\n", user)[-1].strip()
            text = fake_translation(src)
            print("[mock] conn=%d model=%s extra=%s msgs=%d sys=%r src=%r" % (conn, body.get("model"), json.dumps(extra), len(body["messages"]), body["messages"][0]["content"][:24], src[:60]), flush=True)
        if not body.get("stream"):
            return self._json(200, {"choices": [{"index": 0, "message": {"role": "assistant", "content": text}}]})

        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()

        def raw(b):
            self.wfile.write(b"%x\r\n%s\r\n" % (len(b), b))
            self.wfile.flush()

        def send(delta, finish=None):
            chunk = {"id": "mock", "object": "chat.completion.chunk", "created": int(time.time()),
                     "model": body.get("model"),
                     "choices": [{"index": 0, "delta": delta, "finish_reason": finish}]}
            raw(("data: " + json.dumps(chunk, ensure_ascii=False) + "\n\n").encode())

        send({"role": "assistant", "content": ""})
        time.sleep(ARGS.ttft * random.uniform(0.7, 1.3))
        pieces = (["<think>\n先理解", "一下语境……\n</th", "ink>\n\n"] if ARGS.think else []) + list(chunks(text))
        for p in pieces:
            send({"content": p})
            time.sleep(random.uniform(0.03, 0.09))
        send({}, finish="stop")
        raw(b"data: [DONE]\n\n")
        self.wfile.write(b"0\r\n\r\n")
        self.wfile.flush()

    def log_message(self, fmt, *args):
        pass


def main():
    global ARGS
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--key", default="", help="要求的 API Key（留空则不校验）")
    ap.add_argument("--ttft", type=float, default=0.6, help="首 token 延迟（秒）")
    ap.add_argument("--think", action="store_true", help="模拟推理模型，先输出 <think> 段")
    ap.add_argument("--strict", action="store_true", help="拒绝不认识的请求参数（400）")
    ARGS = ap.parse_args()
    print("mock OpenAI-compatible server on 0.0.0.0:%d" % ARGS.port, flush=True)
    ThreadingHTTPServer(("0.0.0.0", ARGS.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
