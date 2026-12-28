package library

import (
	"bytes"
	"context"
	"crypto/sha1"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"image"
	"image/jpeg"
	"os"
	"os/exec"
	"path/filepath"
	"time"

	"github.com/dhowden/tag"
	"golang.org/x/image/draw"
	_ "golang.org/x/image/bmp"
	_ "golang.org/x/image/webp"

	"lyra/internal/store"
)

type CoverStore struct {
	db     *store.Store
	dir    string
	size   int
	ffmpeg string
}

func NewCoverStore(db *store.Store, dir string, size int, ffmpeg string) (*CoverStore, error) {
	if size <= 0 {
		size = 640
	}
	if err := os.MkdirAll(dir, 0o750); err != nil {
		return nil, err
	}
	return &CoverStore{db: db, dir: dir, size: size, ffmpeg: ffmpeg}, nil
}

func (c *CoverStore) Path(fileName string) string { return filepath.Join(c.dir, fileName) }

func (c *CoverStore) cached(ctx context.Context, sourceKey string) (int64, bool) {
	var id int64
	var fileName string
	err := c.db.DB.QueryRowContext(ctx,
		`SELECT c.id, c.file_name FROM cover_sources cs JOIN covers c ON c.id=cs.cover_id WHERE cs.source_key=?`, sourceKey).
		Scan(&id, &fileName)
	if err != nil {
		return 0, false
	}
	if _, err := os.Stat(c.Path(fileName)); err != nil {
		_, _ = c.db.DB.ExecContext(ctx, `DELETE FROM cover_sources WHERE source_key=?`, sourceKey)
		return 0, false
	}
	return id, true
}

// FromImageFile caches a folder image (cover.jpg, folder.png, ...) on the SSD.
func (c *CoverStore) FromImageFile(ctx context.Context, abs, sourceKey string) (int64, error) {
	if id, ok := c.cached(ctx, sourceKey); ok {
		return id, nil
	}
	st, err := os.Stat(abs)
	if err != nil {
		return 0, err
	}
	if st.Size() > 60<<20 {
		return c.fromFFmpeg(ctx, abs, sourceKey)
	}
	data, err := os.ReadFile(abs)
	if err != nil {
		return 0, err
	}
	jpg, err := c.resizeJPEG(data)
	if err != nil {
		return c.fromFFmpeg(ctx, abs, sourceKey)
	}
	return c.saveJPEG(ctx, jpg, sourceKey)
}

func (c *CoverStore) FromPicture(ctx context.Context, pic *tag.Picture, sourceKey string) (int64, error) {
	if id, ok := c.cached(ctx, sourceKey); ok {
		return id, nil
	}
	if pic == nil || len(pic.Data) == 0 {
		return 0, errors.New("empty picture")
	}
	jpg, err := c.resizeJPEG(pic.Data)
	if err != nil {
		return 0, err
	}
	return c.saveJPEG(ctx, jpg, sourceKey)
}

// FromAudioEmbedded extracts the first attached picture using ffmpeg. This covers
// formats dhowden/tag does not parse (APE, WMA, WavPack, AIFF, DSF, ...).
func (c *CoverStore) FromAudioEmbedded(ctx context.Context, abs, sourceKey string) (int64, error) {
	if id, ok := c.cached(ctx, sourceKey); ok {
		return id, nil
	}
	return c.fromFFmpeg(ctx, abs, sourceKey)
}

func (c *CoverStore) fromFFmpeg(ctx context.Context, abs, sourceKey string) (int64, error) {
	tmp, err := os.CreateTemp(c.dir, ".cover-*.jpg")
	if err != nil {
		return 0, err
	}
	tmpPath := tmp.Name()
	tmp.Close()
	defer os.Remove(tmpPath)

	filter := fmt.Sprintf("scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d", c.size, c.size, c.size, c.size)
	cctx, cancel := context.WithTimeout(ctx, 90*time.Second)
	defer cancel()
	cmd := exec.CommandContext(cctx, c.ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error",
		"-i", abs, "-map", "0:v:0", "-frames:v", "1", "-vf", filter, "-q:v", "3", "-f", "image2", "-y", tmpPath)
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil {
		return 0, fmt.Errorf("ffmpeg cover: %s", stderr.String())
	}
	data, err := os.ReadFile(tmpPath)
	if err != nil || len(data) == 0 {
		return 0, errors.New("ffmpeg produced no cover")
	}
	return c.saveJPEG(ctx, data, sourceKey)
}

func (c *CoverStore) resizeJPEG(data []byte) ([]byte, error) {
	img, _, err := image.Decode(bytes.NewReader(data))
	if err != nil {
		return nil, err
	}
	b := img.Bounds()
	w, h := b.Dx(), b.Dy()
	if w <= 0 || h <= 0 {
		return nil, errors.New("empty image")
	}
	side := w
	if h < side {
		side = h
	}
	x0 := b.Min.X + (w-side)/2
	y0 := b.Min.Y + (h-side)/2
	src := image.Rect(x0, y0, x0+side, y0+side)
	dst := image.NewRGBA(image.Rect(0, 0, c.size, c.size))
	draw.CatmullRom.Scale(dst, dst.Bounds(), img, src, draw.Src, nil)
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, dst, &jpeg.Options{Quality: 84}); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

func (c *CoverStore) saveJPEG(ctx context.Context, jpg []byte, sourceKey string) (int64, error) {
	sum := sha1.Sum(jpg)
	hash := hex.EncodeToString(sum[:])
	fileName := hash + ".jpg"
	path := c.Path(fileName)

	var id int64
	err := c.db.DB.QueryRowContext(ctx, `SELECT id FROM covers WHERE hash=?`, hash).Scan(&id)
	if errors.Is(err, sql.ErrNoRows) {
		if err := os.WriteFile(path, jpg, 0o640); err != nil {
			return 0, err
		}
		now := time.Now().Unix()
		res, err := c.db.DB.ExecContext(ctx,
			`INSERT INTO covers(hash, file_name, width, height, bytes, created_at) VALUES(?,?,?,?,?,?)`,
			hash, fileName, c.size, c.size, len(jpg), now)
		if err != nil {
			// Another writer may have inserted the same hash concurrently.
			if e2 := c.db.DB.QueryRowContext(ctx, `SELECT id FROM covers WHERE hash=?`, hash).Scan(&id); e2 != nil {
				return 0, err
			}
		} else {
			id, _ = res.LastInsertId()
		}
	} else if err != nil {
		return 0, err
	} else {
		if _, statErr := os.Stat(path); statErr != nil {
			if err := os.WriteFile(path, jpg, 0o640); err != nil {
				return 0, err
			}
		}
	}
	_, err = c.db.DB.ExecContext(ctx,
		`INSERT INTO cover_sources(source_key, cover_id) VALUES(?,?)
		 ON CONFLICT(source_key) DO UPDATE SET cover_id=excluded.cover_id`, sourceKey, id)
	return id, err
}
