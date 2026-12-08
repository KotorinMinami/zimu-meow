#!/bin/bash
# 把工程同步到远程构建机（Mac mini）构建，APK 拷回本机 dist/。
#   用法：scripts/remote_build.sh [gradle 任务，默认 assembleDebug]
set -euo pipefail
# 构建机地址：环境变量 REMOTE，或写在 scripts/.remote_host（已 gitignore），如 user@build-host
REMOTE="${REMOTE:-$(cat "$(dirname "$0")/.remote_host" 2>/dev/null)}"
[ -n "$REMOTE" ] || { echo "请设置 REMOTE=user@host 或写入 scripts/.remote_host" >&2; exit 1; }
RDIR="${RDIR:-build/ytb_subtitle_app}"
TASK="${1:-assembleDebug}"
cd "$(dirname "$0")/.."

ssh -n "$REMOTE" "mkdir -p $RDIR"
rsync -az --delete \
  --exclude .gradle --exclude .kotlin --exclude build --exclude dist \
  --exclude local.properties --exclude .idea --exclude .DS_Store \
  ./ "$REMOTE:$RDIR/"

ssh -n "$REMOTE" "cd $RDIR \
  && export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
  && export ANDROID_HOME=\$HOME/Library/Android/sdk \
  && echo sdk.dir=\$ANDROID_HOME > local.properties \
  && ./gradlew --console=plain $TASK"

if [ "$TASK" = "assembleDebug" ]; then
  mkdir -p dist
  scp -q "$REMOTE:$RDIR/app/build/outputs/apk/debug/app-debug.apk" dist/ytsub-debug.apk
  echo "APK: $(pwd)/dist/ytsub-debug.apk"
fi
