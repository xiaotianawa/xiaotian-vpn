//go:build tools

// 这个文件不参与编译，只是让 go mod tidy 保留 gomobile 需要的依赖，
// 否则 gomobile bind 会报：golang.org/x/mobile is not in the module dependency graph。
package mihomocore

import _ "golang.org/x/mobile/bind"
