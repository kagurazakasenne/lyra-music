package library

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"

	"lyra/internal/model"
	"lyra/internal/store"
)

const (
	metaMusicRoots     = "music_roots"
	metaRootsUpdatedAt = "roots_updated_at_ns"
	metaLastScanAtNS   = "last_scan_at_ns"
	maxMusicRoots      = 8
)

// RootSetting is the persisted form of a configured music directory.
type RootSetting struct {
	Path string `json:"path"`
	Name string `json:"name,omitempty"`
}

// Root is a resolved music directory inside a virtual library namespace.
// With a single root the prefix is empty and folders keep their historical
// layout (top-level folders of the music directory sit directly under the
// library root). With several roots every root becomes a top-level folder
// named after Prefix.
type Root struct {
	Path   string
	Name   string
	Prefix string
}

// Roots is an immutable view of the configured music directories.
type Roots struct {
	list  []Root
	multi bool
}

func (r *Roots) Multi() bool     { return r.multi }
func (r *Roots) List() []Root    { return r.list }
func (r *Roots) Len() int        { return len(r.list) }
func (r *Roots) Paths() []string { out := make([]string, 0, len(r.list)); for _, x := range r.list { out = append(out, x.Path) }; return out }

// Resolve maps a track/folder path stored in the database (virtual path) to an
// absolute path below one of the configured roots.
func (r *Roots) Resolve(virtual string) (abs string, root Root, ok bool) {
	v := strings.TrimPrefix(virtual, "/")
	if v == "" {
		return "", Root{}, false
	}
	if !r.multi {
		root = r.list[0]
		abs, err := safeJoin(root.Path, v)
		if err != nil {
			return "", root, false
		}
		return abs, root, true
	}
	prefix, rest, _ := strings.Cut(v, "/")
	for _, cand := range r.list {
		if cand.Prefix == prefix {
			abs, err := safeJoin(cand.Path, rest)
			if err != nil {
				return "", cand, false
			}
			return abs, cand, true
		}
	}
	return "", Root{}, false
}

// Virtualize converts an absolute path below a root into its virtual path.
func (r *Roots) Virtualize(abs string) (string, bool) {
	abs = filepath.Clean(abs)
	for _, root := range r.list {
		rel, err := filepath.Rel(root.Path, abs)
		if err != nil || rel == "." || rel == ".." || strings.HasPrefix(rel, ".."+string(filepath.Separator)) {
			continue
		}
		rel = filepath.ToSlash(rel)
		if root.Prefix == "" {
			return rel, true
		}
		return root.Prefix + "/" + rel, true
	}
	return "", false
}

// DisplayPath renders the virtual path the way a user would look for it on the
// NAS: the primary music directory is rewritten to MUSIC_DISPLAY_ROOT, extra
// roots are shown with their container path.
func (r *Roots) DisplayPath(virtual, musicDir, displayRoot string) string {
	abs, root, ok := r.Resolve(virtual)
	if !ok {
		return strings.TrimRight(displayRoot, "/") + "/" + strings.TrimPrefix(virtual, "/")
	}
	cleanMusic := filepath.Clean(musicDir)
	cleanRoot := filepath.Clean(root.Path)
	if cleanRoot == cleanMusic {
		rel, err := filepath.Rel(cleanRoot, abs)
		if err == nil {
			return strings.TrimRight(displayRoot, "/") + "/" + filepath.ToSlash(rel)
		}
	}
	return filepath.ToSlash(abs)
}

func defaultRootSettings(defaultDir string) []RootSetting {
	return []RootSetting{{Path: filepath.Clean(defaultDir)}}
}

// NormalizeRootSettings validates and cleans user supplied root settings.
func NormalizeRootSettings(in []RootSetting, dataDir string) ([]RootSetting, error) {
	if len(in) == 0 {
		return nil, errors.New("至少需要保留一个音乐目录")
	}
	if len(in) > maxMusicRoots {
		return nil, fmt.Errorf("最多只能配置 %d 个音乐目录", maxMusicRoots)
	}
	cleanData := ""
	if dataDir != "" {
		cleanData = filepath.Clean(dataDir)
	}
	seen := map[string]bool{}
	out := make([]RootSetting, 0, len(in))
	for _, rs := range in {
		p := strings.TrimSpace(rs.Path)
		if p == "" {
			continue
		}
		if strings.ContainsAny(p, "\x00\r\n") {
			return nil, errors.New("音乐目录路径包含非法字符")
		}
		if !strings.HasPrefix(p, "/") {
			return nil, fmt.Errorf("音乐目录必须是容器内的绝对路径：%s", p)
		}
		p = filepath.Clean(p)
		if p == "/" || p == "." {
			return nil, errors.New("不能把整个根文件系统设为音乐目录")
		}
		if isReservedPath(p) {
			return nil, fmt.Errorf("这个目录是系统保留目录，不能作为音乐目录：%s", p)
		}
		if cleanData != "" && (p == cleanData || strings.HasPrefix(p, cleanData+"/")) {
			return nil, fmt.Errorf("不能把数据目录（固态盘）设为音乐目录：%s", p)
		}
		if seen[p] {
			continue
		}
		for _, prev := range out {
			if strings.HasPrefix(p, prev.Path+"/") || strings.HasPrefix(prev.Path, p+"/") {
				return nil, fmt.Errorf("音乐目录不能相互包含：%s 与 %s", prev.Path, p)
			}
		}
		seen[p] = true
		name := cleanText(strings.ReplaceAll(strings.TrimSpace(rs.Name), "/", "-"), 60)
		out = append(out, RootSetting{Path: p, Name: name})
	}
	if len(out) == 0 {
		return nil, errors.New("至少需要保留一个音乐目录")
	}
	return out, nil
}

// BuildRoots turns settings into the runtime namespace.
func BuildRoots(settings []RootSetting) *Roots {
	if len(settings) <= 1 {
		dir := "/music"
		if len(settings) == 1 {
			dir = settings[0].Path
		}
		return &Roots{list: []Root{{Path: dir, Name: "音乐库", Prefix: ""}}}
	}
	used := map[string]bool{}
	list := make([]Root, 0, len(settings))
	for i, rs := range settings {
		base := strings.TrimSpace(rs.Name)
		if base == "" {
			base = filepath.Base(rs.Path)
		}
		base = cleanText(strings.ReplaceAll(base, "/", "-"), 60)
		if base == "" || base == "." || base == ".." || base == "/" {
			base = fmt.Sprintf("音乐目录 %d", i+1)
		}
		name := base
		for n := 2; used[strings.ToLower(name)]; n++ {
			name = fmt.Sprintf("%s %d", base, n)
		}
		used[strings.ToLower(name)] = true
		list = append(list, Root{Path: rs.Path, Name: name, Prefix: name})
	}
	return &Roots{list: list, multi: true}
}

// LoadRootSettings reads the persisted root list, falling back to defaultDir.
func LoadRootSettings(ctx context.Context, db *store.Store, defaultDir string) []RootSetting {
	raw, err := db.GetMeta(ctx, metaMusicRoots)
	if err != nil || strings.TrimSpace(raw) == "" {
		return defaultRootSettings(defaultDir)
	}
	var saved []RootSetting
	if err := json.Unmarshal([]byte(raw), &saved); err != nil {
		// Tolerate a plain list of paths (hand written or from an older build).
		var legacy []string
		if err2 := json.Unmarshal([]byte(raw), &legacy); err2 != nil || len(legacy) == 0 {
			return defaultRootSettings(defaultDir)
		}
		for _, p := range legacy {
			saved = append(saved, RootSetting{Path: p})
		}
	}
	cleaned, err := NormalizeRootSettings(saved, "")
	if err != nil || len(cleaned) == 0 {
		return defaultRootSettings(defaultDir)
	}
	return cleaned
}

// LoadRoots loads and builds the runtime namespace.
func LoadRoots(ctx context.Context, db *store.Store, defaultDir string) *Roots {
	return BuildRoots(LoadRootSettings(ctx, db, defaultDir))
}

// SaveRootSettings validates, persists and returns the new runtime namespace.
func SaveRootSettings(ctx context.Context, db *store.Store, in []RootSetting, defaultDir, dataDir string) (*Roots, error) {
	cleaned, err := NormalizeRootSettings(in, dataDir)
	if err != nil {
		return nil, err
	}
	raw, err := json.Marshal(cleaned)
	if err != nil {
		return nil, err
	}
	if err := db.SetMeta(ctx, metaMusicRoots, string(raw)); err != nil {
		return nil, err
	}
	return BuildRoots(cleaned), nil
}

// ReservedPaths returns the system directories that must never be indexed.
func isReservedPath(p string) bool {
	for _, prefix := range []string{
		"/proc", "/sys", "/dev", "/etc", "/tmp", "/run", "/usr", "/bin", "/sbin",
		"/lib", "/lib32", "/lib64", "/var", "/boot", "/root", "/media", "/mnt", "/srv", "/opt",
	} {
		if p == prefix || strings.HasPrefix(p, prefix+"/") {
			return true
		}
	}
	return false
}

// MountedPaths parses /proc/mounts and returns the mount points that could
// hold media (system mounts excluded). Reading /proc never touches a disk.
func MountedPaths() map[string]bool {
	out := map[string]bool{}
	f, err := os.Open("/proc/mounts")
	if err != nil {
		return out
	}
	defer f.Close()
	sc := bufio.NewScanner(f)
	sc.Buffer(make([]byte, 0, 64*1024), 1<<20)
	for sc.Scan() {
		fields := strings.Fields(sc.Text())
		if len(fields) < 3 {
			continue
		}
		mp := unescapeMount(fields[1])
		if !strings.HasPrefix(mp, "/") || mp == "/" || isReservedPath(mp) {
			continue
		}
		out[filepath.Clean(mp)] = true
	}
	return out
}

func unescapeMount(s string) string {
	if !strings.Contains(s, `\`) {
		return s
	}
	var b strings.Builder
	for i := 0; i < len(s); i++ {
		if s[i] == '\\' && i+3 < len(s) {
			if v, err := parseOctal(s[i+1 : i+4]); err == nil {
				b.WriteByte(byte(v))
				i += 3
				continue
			}
		}
		b.WriteByte(s[i])
	}
	return b.String()
}

func parseOctal(s string) (int, error) {
	v := 0
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '7' {
			return 0, errors.New("not octal")
		}
		v = v*8 + int(s[i]-'0')
	}
	return v, nil
}

// DetectRootCandidates lists directories that can be picked as a music root:
// media-like mount points, direct children of /media and /mnt, and the
// configured default music directory. The data directory (SSD) and anything
// below it is never offered because it cannot be used as a music root. Only
// stat() is used, never readdir on the music disk, so detecting candidates
// cannot spin up a sleeping HDD.
func DetectRootCandidates(defaultDir, dataDir string, roots *Roots) []model.RootCandidate {
	mounted := MountedPaths()
	cleanData := ""
	if dataDir != "" {
		cleanData = filepath.Clean(dataDir)
	}
	inUse := map[string]bool{}
	for _, r := range roots.List() {
		inUse[filepath.Clean(r.Path)] = true
	}
	seen := map[string]bool{}
	out := make([]model.RootCandidate, 0, 8)
	add := func(p string) {
		p = filepath.Clean(p)
		if p == "/" || isReservedPath(p) || seen[p] {
			return
		}
		if cleanData != "" && (p == cleanData || strings.HasPrefix(p, cleanData+"/")) {
			return
		}
		seen[p] = true
		c := model.RootCandidate{Path: p, Name: filepath.Base(p), Mounted: mounted[p], InUse: inUse[p]}
		if st, err := os.Stat(p); err == nil && st.IsDir() {
			c.Exists, c.IsDir = true, true
		}
		if !c.Exists && !c.Mounted {
			return
		}
		out = append(out, c)
	}
	// Mount points first (deterministic order), then well-known media folders.
	mps := make([]string, 0, len(mounted))
	for mp := range mounted {
		mps = append(mps, mp)
	}
	sort.Strings(mps)
	for _, mp := range mps {
		add(mp)
	}
	for _, base := range []string{"/media", "/mnt"} {
		if entries, err := os.ReadDir(base); err == nil {
			for _, e := range entries {
				if e.IsDir() && !strings.HasPrefix(e.Name(), ".") {
					add(filepath.Join(base, e.Name()))
				}
			}
		}
	}
	if defaultDir != "" {
		add(defaultDir)
	}
	sort.SliceStable(out, func(i, j int) bool {
		if out[i].InUse != out[j].InUse {
			return out[i].InUse
		}
		return out[i].Path < out[j].Path
	})
	return out
}

// NeedsRescan reports whether the roots changed after the last finished scan.
func NeedsRescan(ctx context.Context, db *store.Store) bool {
	rawUpd, err := db.GetMeta(ctx, metaRootsUpdatedAt)
	if err != nil {
		return false
	}
	upd, _ := strconv.ParseInt(strings.TrimSpace(rawUpd), 10, 64)
	if upd <= 0 {
		return false
	}
	rawLast, err := db.GetMeta(ctx, metaLastScanAtNS)
	if err != nil {
		return true
	}
	last, _ := strconv.ParseInt(strings.TrimSpace(rawLast), 10, 64)
	return upd > last
}

// MarkRootsUpdated records the moment the root settings changed.
func MarkRootsUpdated(ctx context.Context, db *store.Store) error {
	return db.SetMeta(ctx, metaRootsUpdatedAt, strconv.FormatInt(time.Now().UnixNano(), 10))
}

// MarkScanFinishedNS records the completion time of a scan with nanosecond
// precision so it can be compared against root-setting changes.
func MarkScanFinishedNS(ctx context.Context, db *store.Store) error {
	return db.SetMeta(ctx, metaLastScanAtNS, strconv.FormatInt(time.Now().UnixNano(), 10))
}
