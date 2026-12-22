#!/usr/bin/env bash
# 把 mihomo-core 编成 ../app/libs/mihomocore.aar
# 需要：Go（建议最新稳定版，mihomo 的 go.mod 会要求它）、JDK 17、Android NDK（设置 ANDROID_NDK_HOME）。
set -euo pipefail
cd "$(dirname "$0")"

# 内核版本：去 https://github.com/MetaCubeX/mihomo/releases 选一个稳定版本，改这里
MIHOMO_VERSION="${MIHOMO_VERSION:-v1.19.35}"

go install golang.org/x/mobile/cmd/gomobile@latest
go install golang.org/x/mobile/cmd/gobind@latest
export PATH="$PATH:$(go env GOPATH)/bin"
gomobile init

go get "github.com/metacubex/mihomo@${MIHOMO_VERSION}"
go get golang.org/x/mobile/bind
go get gopkg.in/yaml.v3
go mod tidy

mkdir -p ../app/libs
# with_gvisor：以后想把 tun.stack 改成 gvisor / mixed 也能用
# cmfa：必须带！不带的话 mihomo 在 Android 上会在建 TUN 时读 /data/system/packages.list
#       （给 include-package / 按进程分流用），普通 App 没权限读，就会报错、VPN 起不来。
#       带上后 mihomo 跳过这一步（ClashMetaForAndroid 用的就是这个 tag）。
gomobile bind -v \
  -target=android/arm64,android/arm \
  -androidapi 24 \
  -tags "with_gvisor,cmfa" \
  -ldflags="-s -w -buildid=" \
  -trimpath \
  -o ../app/libs/mihomocore.aar \
  .
ls -lh ../app/libs/mihomocore.aar
