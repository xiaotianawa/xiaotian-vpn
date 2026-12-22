package mihomocore

// 这个文件只依赖标准库和 yaml.v3，不依赖 mihomo。

import (
	"encoding/json"
	"errors"
	"fmt"

	"gopkg.in/yaml.v3"
)

// Options 是 App 在连接时告诉内核的“这台手机上的事”，服务器下发的 yaml 里不会有这些。
type Options struct {
	TunFd    int               `json:"tunFd"`    // VpnService 建好的 TUN 文件描述符
	MTU      int               `json:"mtu"`      // 和 VpnService.Builder.setMtu 保持一致
	Selected string            `json:"selected"` // 用户选中的节点名（proxies[].name）；空 = 不干预，完全按 yaml 自己的默认
	Hosts    map[string]string `json:"hosts"`    // 节点域名 → IP，App 在 VPN 之外提前解析好的
}

// 新版 mihomo 不再读 tun.inet4-address：TUN 的 IPv4 地址固定取 dns.fake-ip-range 的首个地址再加 /30。
// 所以这里把 fake-ip-range 钉死成 198.18.0.1/16，TUN 地址就一定是 198.18.0.1/30，
// 必须和 XtVpnService 里 addAddress("198.18.0.1", 30) 保持一致，否则内核监听会报
// "listen tcp4 198.18.0.1:0: bind: cannot assign requested address"。
const fakeIPRange = "198.18.0.1/16"

// 手机上是 VPN 隧道，不需要（也不应该）开本地监听端口、控制面板或再套一层 TUN：
// 这些字段不管 yaml 里写没写，都在这里去掉。尤其 external-controller + secret，
// 留着会让手机上的其他 App 能通过 127.0.0.1 控制内核。
var phoneOwnedKeys = []string{
	"port", "socks-port", "mixed-port", "redir-port", "tproxy-port",
	"allow-lan", "bind-address", "lan-allowed-ips", "lan-disallowed-ips",
	"authentication", "skip-auth-prefixes",
	"external-controller", "external-controller-tls", "external-controller-unix", "external-controller-pipe",
	"external-ui", "external-ui-name", "external-ui-url", "secret",
	"listeners", "tun",
}

// loadProfile 把 yaml 解析成 map。锚点（&a / *a）和合并键（<<）由 yaml.v3 展开。
func loadProfile(profileYaml string) (map[string]any, error) {
	var raw map[string]any
	if err := yaml.Unmarshal([]byte(profileYaml), &raw); err != nil {
		return nil, fmt.Errorf("配置不是有效的 YAML：%w", err)
	}
	if raw == nil {
		return nil, errors.New("配置是空的")
	}
	return normalize(raw).(map[string]any), nil
}

// normalize 把 yaml 里可能出现的 map[any]any 统一成 map[string]any（后面要转 JSON，也方便按名字取字段）。
func normalize(v any) any {
	switch t := v.(type) {
	case map[string]any:
		for k, x := range t {
			t[k] = normalize(x)
		}
		return t
	case map[any]any:
		m := make(map[string]any, len(t))
		for k, x := range t {
			m[fmt.Sprint(k)] = normalize(x)
		}
		return m
	case []any:
		for i, x := range t {
			t[i] = normalize(x)
		}
		return t
	}
	return v
}

// ParseProxies 返回配置里 proxies 的 JSON 数组（每项是一个完整的 proxy 对象，含 name）。
// App 用它来显示线路列表，也直接拿每一项去测延迟。
func ParseProxies(profileYaml string) (string, error) {
	cfg, err := loadProfile(profileYaml)
	if err != nil {
		return "", err
	}
	list, _ := cfg["proxies"].([]any)
	out := make([]map[string]any, 0, len(list))
	for _, p := range list {
		m, ok := p.(map[string]any)
		if !ok {
			continue
		}
		if m["name"] == nil {
			continue
		}
		m["name"] = fmt.Sprint(m["name"]) // 名字写成纯数字时 yaml 会当成数字
		out = append(out, m)
	}
	b, err := json.Marshal(out)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

// buildConfig：服务器下发的 yaml 原样保留（节点 / 代理组 / DNS / 规则都以它为准），
// 只改“手机上必须由 App 决定”的几处，然后重新输出成 yaml 交给 mihomo。
func buildConfig(profileYaml string, opt Options) ([]byte, error) {
	cfg, err := loadProfile(profileYaml)
	if err != nil {
		return nil, err
	}
	if list, _ := cfg["proxies"].([]any); len(list) == 0 {
		return nil, errors.New("配置里没有 proxies（节点）")
	}

	for _, k := range phoneOwnedKeys {
		delete(cfg, k)
	}

	// TUN：由 VpnService 的文件描述符驱动，路由已经由 VpnService.Builder 设好
	cfg["tun"] = map[string]any{
		"enable":                true,
		"stack":                 "system",
		"file-descriptor":       opt.TunFd,
		"mtu":                   opt.MTU,
		"dns-hijack":            []any{"any:53"},
		"auto-route":            false,
		"auto-detect-interface": false, // App 本身被排除在 VPN 之外，不需要绑定网卡
	}

	// DNS：用 yaml 自己的；只去掉本地监听端口（TUN 的 dns-hijack 已经接管了 53 端口）。
	// yaml 里完全没写 dns 时给一个最小可用的，否则 TUN 模式下域名解析会出问题。
	if dns, ok := cfg["dns"].(map[string]any); ok {
		delete(dns, "listen")
		dns["fake-ip-range"] = fakeIPRange // 见上面 fakeIPRange 的说明，不能由服务器 yaml 决定
	} else {
		cfg["dns"] = map[string]any{
			"enable":             true,
			"ipv6":               false,
			"enhanced-mode":      "fake-ip",
			"fake-ip-range":      fakeIPRange,
			"default-nameserver": []any{"223.5.5.5", "119.29.29.29"},
			"nameserver":         []any{"223.5.5.5", "119.29.29.29"},
		}
	}

	// 选线由 App 决定：不能让内核从缓存里恢复上次的选择，把 App 刚选的顶掉
	profile, _ := cfg["profile"].(map[string]any)
	if profile == nil {
		profile = map[string]any{}
	}
	profile["store-selected"] = false
	cfg["profile"] = profile

	if len(opt.Hosts) > 0 {
		hosts, _ := cfg["hosts"].(map[string]any)
		if hosts == nil {
			hosts = map[string]any{}
		}
		for h, ip := range opt.Hosts {
			hosts[h] = ip
		}
		cfg["hosts"] = hosts
	}

	// 只在 yaml 没写时补默认值，写了就以 yaml 为准
	setDefault(cfg, "mode", "rule")
	setDefault(cfg, "find-process-mode", "off") // 手机上不需要按进程分流，关掉省电
	setDefault(cfg, "geo-auto-update", false)   // GeoIP 库随 App 内置，不在后台联网下载

	selectNode(cfg, opt.Selected)

	return yaml.Marshal(cfg)
}

func setDefault(cfg map[string]any, key string, value any) {
	if _, ok := cfg[key]; !ok {
		cfg[key] = value
	}
}

// selectNode 把用户选中的节点放到 select 组的第一位（select 组默认出口就是第一项）。
// 目标组：名叫 PROXY 的组；没有就用第一个 select 组。yaml 里的其他组、规则都不动。
func selectNode(cfg map[string]any, selected string) {
	if selected == "" {
		return
	}
	groups, _ := cfg["proxy-groups"].([]any)
	var target map[string]any
	for _, g := range groups {
		m, ok := g.(map[string]any)
		if ok && m["name"] == "PROXY" {
			target = m
			break
		}
	}
	if target == nil {
		for _, g := range groups {
			m, ok := g.(map[string]any)
			if ok && m["type"] == "select" {
				target = m
				break
			}
		}
	}
	if target == nil || target["type"] != "select" {
		return
	}
	old, _ := target["proxies"].([]any)
	list := make([]any, 0, len(old)+1)
	list = append(list, selected)
	for _, p := range old {
		if s, ok := p.(string); ok && s == selected {
			continue
		}
		list = append(list, p)
	}
	target["proxies"] = list
}
