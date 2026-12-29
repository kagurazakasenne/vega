package library

import (
	"bufio"
	"context"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"syscall"
	"time"

	"vega/internal/model"
)

// GPU detection for hardware transcoding.
//
// Intel / AMD GPUs (integrated or discrete) are used through VAAPI with a
// specific /dev/dri/renderD* node, so a machine with both an iGPU and a dGPU
// can pick either one. NVIDIA GPUs are used through NVENC/CUDA when the
// container has /dev/nvidia0 and FFmpeg ships h264_nvenc. Detection only
// touches sysfs and /dev, never a media disk.

var revRe = regexp.MustCompile(`\s*\(rev [^)]*\)\s*$`)
var bracketRe = regexp.MustCompile(`\[([^\]]+)\]`)

// ffmpegEncoders returns the set of encoder names compiled into ffmpeg.
func ffmpegEncoders(ffmpeg string) map[string]bool {
	out := map[string]bool{}
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, ffmpeg, "-nostdin", "-hide_banner", "-encoders")
	data, err := cmd.Output()
	if err != nil {
		return out
	}
	sc := bufio.NewScanner(strings.NewReader(string(data)))
	for sc.Scan() {
		// Lines look like: " V..... h264_vaapi           VAAPI H.264 encoder"
		fields := strings.Fields(sc.Text())
		if len(fields) < 2 || len(fields[0]) != 6 {
			continue
		}
		if strings.HasPrefix(fields[0], "V") || strings.HasPrefix(fields[0], "A") || strings.HasPrefix(fields[0], "S") {
			out[fields[1]] = true
		}
	}
	return out
}

func vendorName(id string) string {
	switch strings.ToLower(strings.TrimSpace(id)) {
	case "0x8086":
		return "Intel"
	case "0x1002":
		return "AMD"
	case "0x10de":
		return "NVIDIA"
	case "0x1af4", "0x1234", "0x1b36":
		return "VirtIO"
	case "0x15ad":
		return "VMware"
	case "0x1414":
		return "Microsoft"
	default:
		if id == "" {
			return ""
		}
		return id
	}
}

func fallbackGPUName(vendor string) string {
	switch vendor {
	case "Intel":
		return "Intel 显卡"
	case "AMD":
		return "AMD 显卡"
	case "NVIDIA":
		return "NVIDIA 显卡"
	case "VirtIO":
		return "虚拟显卡"
	default:
		if vendor != "" {
			return vendor + " 显卡"
		}
		return "显卡"
	}
}

func cleanGPUName(raw, vendor string) string {
	name := strings.TrimSpace(revRe.ReplaceAllString(raw, ""))
	// Drop the PCI class prefix: "00:02.0 VGA compatible controller: Intel ..."
	if i := strings.Index(name, ": "); i >= 0 {
		left := name[:i]
		if strings.Contains(left, "controller") || strings.Contains(left, "bridge") || len(left) < 12 {
			name = name[i+2:]
		}
	}
	// Prefer the marketing name inside brackets: "GA107 [GeForce RTX 3050]".
	if m := bracketRe.FindStringSubmatch(name); m != nil && len(m[1]) > 2 && !strings.Contains(m[1], "/") && !strings.HasPrefix(strings.ToLower(m[1]), "amd") {
		name = bracketRe.ReplaceAllString(name, "$1")
	}
	for _, rep := range [][2]string{
		{"Intel Corporation ", "Intel "},
		{"Advanced Micro Devices, Inc. [AMD/ATI] ", "AMD "},
		{"Advanced Micro Devices, Inc. ", "AMD "},
		{"NVIDIA Corporation ", "NVIDIA "},
		{"Corporation ", ""},
		{"[AMD/ATI] ", ""},
		{"[AMD] ", ""},
	} {
		name = strings.ReplaceAll(name, rep[0], rep[1])
	}
	name = strings.Join(strings.Fields(name), " ")
	return name
}

// lspciName looks up the human readable GPU name through pciutils. It returns
// "" when lspci is unavailable.
func lspciName(slot string) string {
	if slot == "" {
		return ""
	}
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	out, err := exec.CommandContext(ctx, "lspci", "-s", slot).Output()
	if err != nil {
		return ""
	}
	line := strings.TrimSpace(strings.SplitN(string(out), "\n", 2)[0])
	if line == "" {
		return ""
	}
	return cleanGPUName(line, "")
}

// classifyGPU labels a GPU as integrated (核显), discrete (独显) or other using
// vendor + marketing name heuristics. PCI has no reliable "is integrated" bit,
// so this covers the common Intel / AMD / NVIDIA line-ups.
func classifyGPU(vendor, name string) (kind, label string) {
	lower := strings.ToLower(name)
	switch vendor {
	case "NVIDIA":
		return "discrete", "独显"
	case "Intel":
		if strings.Contains(lower, "arc") {
			return "discrete", "独显"
		}
		return "integrated", "核显"
	case "AMD":
		for _, k := range []string{"rx ", "rx-", "radeon pro", "radeon vii", "instinct", "firepro", "wx "} {
			if strings.Contains(lower, k) {
				return "discrete", "独显"
			}
		}
		return "integrated", "核显"
	default:
		return "other", "显卡"
	}
}

// detectGPUs enumerates usable hardware transcoding devices.
func detectGPUs(ffmpeg, hwMode string) []model.GPUInfo {
	if strings.ToLower(hwMode) == "off" {
		return []model.GPUInfo{}
	}
	enc := ffmpegEncoders(ffmpeg)
	hasVAAPI := enc["h264_vaapi"]
	hasNVENC := enc["h264_nvenc"]

	gpus := make([]model.GPUInfo, 0, 3)
	nodes, _ := filepath.Glob("/dev/dri/renderD*")
	sort.Slice(nodes, func(i, j int) bool { return naturalLess(nodes[i], nodes[j]) })
	for _, node := range nodes {
		base := filepath.Base(node)
		sysDir := filepath.Join("/sys/class/drm", base, "device")
		slot := ""
		if real, err := filepath.EvalSymlinks(sysDir); err == nil {
			slot = filepath.Base(real)
		}
		vendor := vendorName(readTrimFile(filepath.Join(sysDir, "vendor")))
		if vendor == "NVIDIA" {
			// NVIDIA render nodes are not usable through VAAPI; they are handled
			// by the NVENC branch below.
			continue
		}
		g := model.GPUInfo{ID: node, Node: node, Vendor: vendor, Backend: "vaapi"}
		g.Name = lspciName(slot)
		if g.Name == "" {
			g.Name = fallbackGPUName(vendor)
		}
		g.Kind, g.KindLabel = classifyGPU(vendor, g.Name)
		switch {
		case !hasVAAPI:
			g.Reason = "当前 FFmpeg 未包含 VAAPI 编码器（h264_vaapi）"
		case syscall.Access(node, 2) != nil:
			g.Reason = "容器无权访问该设备，请映射 /dev/dri 并检查权限"
		default:
			g.Available = true
		}
		gpus = append(gpus, g)
	}

	if _, err := os.Stat("/dev/nvidia0"); err == nil {
		g := model.GPUInfo{
			ID: "cuda:0", Node: "/dev/nvidia0", Vendor: "NVIDIA", Kind: "discrete", KindLabel: "独显",
			Name: "NVIDIA 独显（NVENC）", Backend: "nvenc",
		}
		if hasNVENC {
			g.Available = true
		} else {
			g.Reason = "当前 FFmpeg 未包含 NVENC 编码器（h264_nvenc）"
		}
		gpus = append(gpus, g)
	} else if hasNVENC {
		// No /dev/nvidia0: only mention NVIDIA when a render node exists.
		if len(nodes) > 0 {
			for _, node := range nodes {
				sysDir := filepath.Join("/sys/class/drm", filepath.Base(node), "device")
				if vendorName(readTrimFile(filepath.Join(sysDir, "vendor"))) == "NVIDIA" {
					gpus = append(gpus, model.GPUInfo{
						ID: "cuda:0", Node: "/dev/nvidia0", Vendor: "NVIDIA", Kind: "discrete", KindLabel: "独显",
						Name: "NVIDIA 独显（NVENC）", Backend: "nvenc",
						Reason: "未检测到 /dev/nvidia0，请通过 nvidia-container-toolkit 映射显卡",
					})
					break
				}
			}
		}
	}
	return gpus
}

func readTrimFile(path string) string {
	data, err := os.ReadFile(path)
	if err != nil {
		return ""
	}
	return strings.TrimSpace(string(data))
}
