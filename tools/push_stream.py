#!/usr/bin/env python3
"""通过 adb 把一条字幕「流式」推到手机悬浮层（调试用，需先装好 App 并启动过一次）。

用法:
  python3 tools/push_stream.py "Hello world" "你好，世界" [--delay 0.05] [-s 设备序列号]
"""
import argparse
import random
import shlex
import subprocess
import time

PKG = "com.kotori.ytsub"


def send(adb, **extras):
    parts = ["am", "broadcast", "-n", PKG + "/.ControlReceiver"]
    for key, value in extras.items():
        parts += ["--es", key, value]
    cmd = " ".join(shlex.quote(p) for p in parts)
    subprocess.run(adb + ["shell", cmd], check=True, stdout=subprocess.DEVNULL)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("source", help="原文")
    ap.add_argument("translation", help="译文（会被切成 1~3 个字一段逐段推送）")
    ap.add_argument("--delay", type=float, default=0.05, help="每段之间额外等待的秒数")
    ap.add_argument("-s", "--serial", help="adb 设备序列号")
    args = ap.parse_args()

    adb = ["adb"] + (["-s", args.serial] if args.serial else [])
    t0 = time.time()
    send(adb, cmd="begin", src=args.source)
    text, i = args.translation, 0
    while i < len(text):
        n = random.randint(1, 3)
        send(adb, cmd="append", zh=text[i:i + n])
        i += n
        time.sleep(args.delay)
    send(adb, cmd="finish")
    print("done in %.1fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
