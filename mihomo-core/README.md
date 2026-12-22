# mihomo-core

把 Mihomo（Clash.Meta）内核编成 `app/libs/mihomocore.aar`。App 用反射调用它（见 `MihomoCore.kt`），
没放 aar 时 App 照常编译，点连接会提示“缺少 VPN 内核”。

## 编译

**方式一：GitHub Actions（推荐，本地不用装 Go / NDK）**
把项目推到 GitHub → Actions → `build-mihomo-core` → Run workflow（可填内核版本）→ 下载 artifact `mihomocore-aar`，
放进 `qianduan/app/libs/`。

**方式二：本地**
```bash
export ANDROID_NDK_HOME=/path/to/ndk
./build.sh            # 或 MIHOMO_VERSION=v1.19.xx ./build.sh
```

## 暴露的函数（Java 里是 `mihomocore.Mihomocore` 的静态方法）

| 函数 | 作用 |
|---|---|
| `start(homeDir, profileYaml, optionsJson)` | `profileYaml` 是服务器 `xiaotian.yaml` 的原文；`optionsJson` 是手机上才有的信息（见下），内核把两者合并后启动 |
| `stop()` | 停止并关闭 TUN |
| `parseProxies(profileYaml)` | 返回配置里 `proxies` 的 JSON 数组，App 用它显示线路列表 |
| `totalUp()` / `totalDown()` | 启动以来的累计字节数（App 自己做差算速度） |
| `measureProxyDelay(proxyJson, url, ms)` | 不用连接，临时建出站测延迟 |

`optionsJson` 形如 `{"tunFd":123,"mtu":1500,"selected":"香港节点1🇭🇰","hosts":{"a1.xtssc.top":"1.2.3.4"}}`。

## 配置怎么合并（profile.go）

yaml 里的**节点、代理组、DNS、规则原样保留**，App 里不内置任何规则。只有这几处由内核按手机的情况处理：

- 去掉本地监听 / 控制面板相关字段：`mixed-port`、`external-controller`、`secret`、`allow-lan`、`tun` 等（手机上走 VPN 隧道；留着控制端口会让其他 App 能控制内核）；
- 写入 `tun`（用 VpnService 的文件描述符），去掉 `dns.listen`，yaml 没写 `dns` 时补一个最小可用的；
- `profile.store-selected` 强制为 false，保证 App 里选的线路不会被内核缓存的旧选择顶掉；
- 把 `selected` 节点放到 `PROXY` 组（没有就用第一个 `select` 组）的第一位；
- `hosts` 合并进配置；`mode` / `find-process-mode` / `geo-auto-update` 只在 yaml 没写时才补默认值。

## 为什么这么做（参考的开源项目）

- ClashMetaForAndroid：内核在进程内，`sing_tun` 的 `FileDescriptor` 接 VpnService 的 fd，fd 用 `detachFd()` 交给内核；
- FlClash：同样是 mihomo 内核 + VpnService。
本项目 App 自己被 `addDisallowedApplication` 排除在 VPN 之外，所以不需要 CMFA 那套 `protect(fd)` 回调。

## 第一次编译可能要对的地方

这份 Go 代码**没有在我这边编译过**（环境里没有 Go / NDK）。用到的 mihomo 接口里，
`statistic.DefaultManager.Total()` 是对照 CMFA 源码确认过的；下面这些是按 mihomo 上游的写法写的，
版本不同时可能要微调（编译报错会直接指到这几行）：

- `executor.ParseWithBytes` / `executor.ApplyConfig(cfg, true)` / `executor.Shutdown()`
- `adapter.ParseProxy` 和 `Proxy.URLTest(ctx, url, nil)`
- `log.Subscribe()` / `log.UnSubscribe()` 和 `ev.LogLevel` / `ev.Payload`

配置里的 TUN 字段名（`inet4-address`、`file-descriptor`、`dns-hijack`）和 GeoIP 文件名 `country.mmdb`
同理，第一次运行看 logcat 确认。
