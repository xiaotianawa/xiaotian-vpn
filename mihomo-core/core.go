// Package mihomocore 把 Mihomo（Clash.Meta）内核包成几个简单的函数，用 gomobile 编成 mihomocore.aar 给 App 用。
//
// 设计参考 ClashMetaForAndroid（core/src/main/golang/native）：
//   - 内核跑在 App 进程里，不是子进程（子进程没法拿到 VpnService 的 TUN 文件描述符）；
//   - TUN 由 VpnService 建好，把 fd 写进配置的 tun.file-descriptor，内核直接读写；
//   - App 自己被 addDisallowedApplication 排除在 VPN 之外，所以内核连节点的 socket 不会绕回 TUN，
//     不需要像 CMFA 那样额外做 protect(fd)。
//
// gomobile 只支持基础类型，所以这里只暴露：Start / Stop / TotalUp / TotalDown / MeasureProxyDelay / ParseProxies
// （ParseProxies 在 profile.go 里）。
package mihomocore

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"runtime"
	"runtime/debug"
	"strings"
	"syscall"
	"sync"
	"time"

	"github.com/metacubex/mihomo/adapter"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel/statistic"
)

var (
	mu      sync.Mutex
	started bool
)

// Start 用服务器下发的完整 yaml 启动内核。homeDir 里要有 country.mmdb（App 已经拷好）。
//
// profileYaml 是服务器上 xiaotian.yaml 的原文，节点 / 代理组 / DNS / 规则都以它为准；
// optionsJSON 是手机上才有的信息（TUN 文件描述符、选中的节点等），格式见 profile.go 里的 Options。
// 两者合并的规则也在 profile.go（buildConfig）。
func Start(homeDir string, profileYaml string, optionsJSON string) (err error) {
	// TUN 文件描述符归内核所有：只要 Start 失败，就由这里保证它被关闭（且只关一次），
	// Java 那边失败时不要再关，否则同一个 fd 关两次会触发 fdsan 闪退。
	fd := -1
	defer func() {
		if r := recover(); r != nil {
			err = fmt.Errorf("mihomo panic: %v\n%s", r, debug.Stack())
		}
		if err != nil && fd > 0 {
			closeFdIfOpen(fd)
		}
	}()

	var opt Options
	if err := json.Unmarshal([]byte(optionsJSON), &opt); err != nil {
		return fmt.Errorf("启动参数不对：%w", err)
	}
	fd = opt.TunFd
	merged, err := buildConfig(profileYaml, opt)
	if err != nil {
		return err
	}

	mu.Lock()
	defer mu.Unlock()
	shutdownLocked()

	C.SetHomeDir(homeDir)
	cfg, err := executor.ParseWithBytes(merged)
	if err != nil {
		return err
	}

	statistic.DefaultManager.ResetStatistic()

	// ApplyConfig 不返回错误：TUN 起不来只会打一条 ERROR 日志。
	// 订阅日志，短暂等一下，把 TUN 相关的错误当成启动失败返回，避免界面显示“已连接”但其实没通。
	sub := log.Subscribe()
	defer log.UnSubscribe(sub)
	executor.ApplyConfig(cfg, true)
	started = true

	timeout := time.After(600 * time.Millisecond)
	for {
		select {
		case ev := <-sub:
			if ev.LogLevel == log.ERROR && strings.Contains(strings.ToLower(ev.Payload), "tun") {
				shutdownLocked()
				return errors.New(ev.Payload)
			}
		case <-timeout:
			return nil
		}
	}
}

// Stop 停止内核。内核会关闭 TUN 文件描述符，系统随之断开 VPN。
func Stop() {
	mu.Lock()
	defer mu.Unlock()
	shutdownLocked()
}

func shutdownLocked() {
	if !started {
		return
	}
	started = false
	func() {
		defer func() { _ = recover() }()
		executor.Shutdown()
	}()
	runtime.GC()
	debug.FreeOSMemory()
}

// TotalUp / TotalDown 是启动以来经过所有出站的累计字节数（App 自己做差得到每秒速度）。
func TotalUp() int64 {
	up, _ := statistic.DefaultManager.Total()
	return up
}

func TotalDown() int64 {
	_, down := statistic.DefaultManager.Total()
	return down
}

// MeasureProxyDelay 不依赖已启动的内核：临时建一个出站，访问 url 并计时，返回毫秒。
// proxyJSON 是 Mihomo 的 proxy 对象（带 name）。超时 / 失败返回 error，消息里含 timeout 的 App 会当作“超时”。
func MeasureProxyDelay(proxyJSON string, url string, timeoutMs int64) (ms int64, err error) {
	defer func() {
		if r := recover(); r != nil {
			err = fmt.Errorf("mihomo panic: %v", r)
		}
	}()

	var m map[string]any
	if err = json.Unmarshal([]byte(proxyJSON), &m); err != nil {
		return 0, err
	}
	p, err := adapter.ParseProxy(m)
	if err != nil {
		return 0, err
	}
	if c, ok := any(p).(interface{ Close() error }); ok {
		defer c.Close()
	}

	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
	defer cancel()
	d, err := p.URLTest(ctx, url, nil)
	if err != nil {
		return 0, err
	}
	return int64(d), nil
}

// closeFdIfOpen：fd 还开着才关。内核在 TUN 启动失败时可能已经把它关掉了，不能再关第二次。
func closeFdIfOpen(fd int) {
	if _, _, errno := syscall.Syscall(syscall.SYS_FCNTL, uintptr(fd), uintptr(syscall.F_GETFD), 0); errno == 0 {
		_ = syscall.Close(fd)
	}
}
