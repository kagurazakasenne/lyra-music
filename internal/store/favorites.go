package store

import (
	"context"
	"database/sql"
	"errors"
	"strings"
	"time"

	"lyra/internal/model"
)

// Favorite-category and whole-album / whole-folder favorite operations.
//
// Tracks keep using the original favorites table (now with an optional
// category_id). Albums and folders have their own explicit favorite tables so
// "收藏整张专辑 / 整个文件夹" is independent from hearting single tracks.

var (
	ErrCategoryExists   = errors.New("favorite category already exists")
	ErrCategoryLimit    = errors.New("too many favorite categories")
	ErrCategoryNotFound = errors.New("favorite category not found")
	ErrNotFavorited     = errors.New("not favorited")
	ErrInvalidKind      = errors.New("invalid favorite kind")
)

const MaxFavoriteCategories = 50

// The built-in "默认收藏夹" is virtual: it is not stored in favorite_categories
// and owns every favorite whose category_id is NULL. Exposing it with ID 0
// keeps old favorites (and old clients sending null) in the default category.
const (
	DefaultCategoryID   int64 = 0
	DefaultCategoryName       = "默认收藏夹"
)

func normalizeCategoryID(id *int64) *int64 {
	if id == nil || *id == DefaultCategoryID {
		return nil
	}
	return id
}

func (s *Store) categoryOwned(ctx context.Context, userID, id int64) (bool, error) {
	var one int
	err := s.DB.QueryRowContext(ctx, `SELECT 1 FROM favorite_categories WHERE id=? AND user_id=?`, id, userID).Scan(&one)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	return err == nil, err
}

// isReservedCategoryName reports whether name clashes with the built-in default
// category. Case-insensitive, matching the UNIQUE COLLATE NOCASE rule.
func isReservedCategoryName(name string) bool {
	return strings.EqualFold(strings.TrimSpace(name), DefaultCategoryName)
}

func nullableID(id *int64) any {
	if id == nil {
		return nil
	}
	return *id
}

func isUniqueErr(err error) bool {
	return err != nil && strings.Contains(strings.ToLower(err.Error()), "unique constraint")
}

// ---------- Categories ----------

func (s *Store) ListFavoriteCategories(ctx context.Context, userID int64) ([]model.FavoriteCategory, error) {
	out := make([]model.FavoriteCategory, 0)
	// The built-in default category always comes first.
	def := model.FavoriteCategory{ID: DefaultCategoryID, Name: DefaultCategoryName, Position: -1, IsDefault: true}
	if err := s.DB.QueryRowContext(ctx, `
		SELECT
			(SELECT COUNT(*) FROM favorites WHERE user_id=? AND category_id IS NULL),
			(SELECT COUNT(*) FROM favorite_albums WHERE user_id=? AND category_id IS NULL),
			(SELECT COUNT(*) FROM favorite_folders WHERE user_id=? AND category_id IS NULL)`,
		userID, userID, userID).Scan(&def.TrackCount, &def.AlbumCount, &def.FolderCount); err != nil {
		return nil, err
	}
	def.ItemCount = def.TrackCount + def.AlbumCount + def.FolderCount
	out = append(out, def)

	rows, err := s.DB.QueryContext(ctx, `
		SELECT c.id, c.name, c.position, c.created_at,
			(SELECT COUNT(*) FROM favorites f WHERE f.user_id = c.user_id AND f.category_id = c.id),
			(SELECT COUNT(*) FROM favorite_albums fa WHERE fa.user_id = c.user_id AND fa.category_id = c.id),
			(SELECT COUNT(*) FROM favorite_folders ff WHERE ff.user_id = c.user_id AND ff.category_id = c.id)
		FROM favorite_categories c
		WHERE c.user_id = ?
		ORDER BY c.position, c.id`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var c model.FavoriteCategory
		if err := rows.Scan(&c.ID, &c.Name, &c.Position, &c.CreatedAt, &c.TrackCount, &c.AlbumCount, &c.FolderCount); err != nil {
			return nil, err
		}
		c.ItemCount = c.TrackCount + c.AlbumCount + c.FolderCount
		out = append(out, c)
	}
	return out, rows.Err()
}

func (s *Store) CreateFavoriteCategory(ctx context.Context, userID int64, name string) (model.FavoriteCategory, error) {
	if isReservedCategoryName(name) {
		return model.FavoriteCategory{}, ErrCategoryExists
	}
	var count int
	if err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM favorite_categories WHERE user_id=?`, userID).Scan(&count); err != nil {
		return model.FavoriteCategory{}, err
	}
	if count >= MaxFavoriteCategories {
		return model.FavoriteCategory{}, ErrCategoryLimit
	}
	var c model.FavoriteCategory
	err := s.DB.QueryRowContext(ctx, `
		INSERT INTO favorite_categories(user_id, name, position, created_at)
		VALUES(?, ?, COALESCE((SELECT MAX(position) FROM favorite_categories WHERE user_id=?), -1) + 1, ?)
		RETURNING id, name, position, created_at`, userID, name, userID, time.Now().Unix()).
		Scan(&c.ID, &c.Name, &c.Position, &c.CreatedAt)
	if err != nil {
		if isUniqueErr(err) {
			return model.FavoriteCategory{}, ErrCategoryExists
		}
		return model.FavoriteCategory{}, err
	}
	return c, nil
}

func (s *Store) RenameFavoriteCategory(ctx context.Context, userID, id int64, name string) (model.FavoriteCategory, error) {
	if isReservedCategoryName(name) {
		return model.FavoriteCategory{}, ErrCategoryExists
	}
	var c model.FavoriteCategory
	err := s.DB.QueryRowContext(ctx,
		`UPDATE favorite_categories SET name=? WHERE id=? AND user_id=? RETURNING id, name, position, created_at`,
		name, id, userID).Scan(&c.ID, &c.Name, &c.Position, &c.CreatedAt)
	if err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return c, ErrNotFound
		}
		if isUniqueErr(err) {
			return c, ErrCategoryExists
		}
		return c, err
	}
	return c, nil
}

// DeleteFavoriteCategory removes the category only. Favorites inside it fall
// back to the default category through ON DELETE SET NULL.
func (s *Store) DeleteFavoriteCategory(ctx context.Context, userID, id int64) error {
	res, err := s.DB.ExecContext(ctx, `DELETE FROM favorite_categories WHERE id=? AND user_id=?`, id, userID)
	if err != nil {
		return err
	}
	n, _ := res.RowsAffected()
	if n == 0 {
		return ErrNotFound
	}
	return nil
}

// SetFavoriteCategory moves an already-favorited track, album or folder into a
// category (nil or DefaultCategoryID means the default category). Assigning a
// category to an album that is only favorited through its tracks promotes it
// to an explicit album favorite.
func (s *Store) SetFavoriteCategory(ctx context.Context, userID int64, kind string, refID int64, categoryID *int64) error {
	categoryID = normalizeCategoryID(categoryID)
	if categoryID != nil {
		owned, err := s.categoryOwned(ctx, userID, *categoryID)
		if err != nil {
			return err
		}
		if !owned {
			return ErrNotFound
		}
	}
	switch kind {
	case "track":
		var one int
		err := s.DB.QueryRowContext(ctx, `SELECT 1 FROM favorites WHERE user_id=? AND track_id=?`, userID, refID).Scan(&one)
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFavorited
		}
		if err != nil {
			return err
		}
		_, err = s.DB.ExecContext(ctx, `UPDATE favorites SET category_id=? WHERE user_id=? AND track_id=?`, nullableID(categoryID), userID, refID)
		return err

	case "album":
		ok, err := s.albumExists(ctx, refID)
		if err != nil {
			return err
		}
		if !ok {
			return ErrNotFound
		}
		if categoryID != nil {
			var one int
			err := s.DB.QueryRowContext(ctx, `SELECT 1 FROM favorite_albums WHERE user_id=? AND album_id=?`, userID, refID).Scan(&one)
			if errors.Is(err, sql.ErrNoRows) {
				err = s.DB.QueryRowContext(ctx,
					`SELECT 1 FROM tracks t JOIN favorites f ON f.track_id=t.id AND f.user_id=? WHERE t.album_id=? LIMIT 1`,
					userID, refID).Scan(&one)
				if errors.Is(err, sql.ErrNoRows) {
					return ErrNotFavorited
				}
				if err != nil {
					return err
				}
				_, err = s.DB.ExecContext(ctx, `
					INSERT INTO favorite_albums(user_id, album_id, category_id, created_at) VALUES(?,?,?,?)
					ON CONFLICT(user_id, album_id) DO UPDATE SET category_id=excluded.category_id`,
					userID, refID, *categoryID, time.Now().Unix())
				return err
			}
			if err != nil {
				return err
			}
		}
		_, err = s.DB.ExecContext(ctx, `UPDATE favorite_albums SET category_id=? WHERE user_id=? AND album_id=?`, nullableID(categoryID), userID, refID)
		return err

	case "folder":
		ok, err := s.folderExists(ctx, refID)
		if err != nil {
			return err
		}
		if !ok {
			return ErrNotFound
		}
		var one int
		err = s.DB.QueryRowContext(ctx, `SELECT 1 FROM favorite_folders WHERE user_id=? AND folder_id=?`, userID, refID).Scan(&one)
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFavorited
		}
		if err != nil {
			return err
		}
		_, err = s.DB.ExecContext(ctx, `UPDATE favorite_folders SET category_id=? WHERE user_id=? AND folder_id=?`, nullableID(categoryID), userID, refID)
		return err

	default:
		return ErrInvalidKind
	}
}

// ---------- Album favorites ----------

func (s *Store) albumExists(ctx context.Context, id int64) (bool, error) {
	var one int
	err := s.DB.QueryRowContext(ctx, `SELECT 1 FROM albums WHERE id=?`, id).Scan(&one)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	return err == nil, err
}

// AddAlbumFavorite favorites a whole album. When categoryID names one of the
// user's categories the album is filed there in the same call (an album that
// only existed as a collected-by-hearts album becomes an explicit favorite);
// nil / 0 files it under the default category. Re-favoriting without a category
// keeps the existing category.
func (s *Store) AddAlbumFavorite(ctx context.Context, userID, albumID int64, categoryID *int64) error {
	ok, err := s.albumExists(ctx, albumID)
	if err != nil {
		return err
	}
	if !ok {
		return ErrNotFound
	}
	categoryID = normalizeCategoryID(categoryID)
	if categoryID != nil {
		owned, err := s.categoryOwned(ctx, userID, *categoryID)
		if err != nil {
			return err
		}
		if !owned {
			return ErrCategoryNotFound
		}
		_, err = s.DB.ExecContext(ctx,
			`INSERT INTO favorite_albums(user_id, album_id, category_id, created_at) VALUES(?,?,?,?)
			 ON CONFLICT(user_id, album_id) DO UPDATE SET category_id=excluded.category_id`, userID, albumID, *categoryID, time.Now().Unix())
		return err
	}
	_, err = s.DB.ExecContext(ctx,
		`INSERT INTO favorite_albums(user_id, album_id, category_id, created_at) VALUES(?,?,NULL,?)
		 ON CONFLICT(user_id, album_id) DO NOTHING`, userID, albumID, time.Now().Unix())
	return err
}

func (s *Store) RemoveAlbumFavorite(ctx context.Context, userID, albumID int64) error {
	_, err := s.DB.ExecContext(ctx, `DELETE FROM favorite_albums WHERE user_id=? AND album_id=?`, userID, albumID)
	return err
}

func (s *Store) AlbumFavoriteState(ctx context.Context, userID, albumID int64) (bool, *int64, error) {
	var cat sql.NullInt64
	err := s.DB.QueryRowContext(ctx, `SELECT category_id FROM favorite_albums WHERE user_id=? AND album_id=?`, userID, albumID).Scan(&cat)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil, nil
	}
	if err != nil {
		return false, nil, err
	}
	if cat.Valid {
		v := cat.Int64
		return true, &v, nil
	}
	return true, nil, nil
}

func (s *Store) FavoriteAlbumIDs(ctx context.Context, userID int64) ([]int64, error) {
	return s.queryIDs(ctx, `SELECT album_id FROM favorite_albums WHERE user_id=? ORDER BY created_at DESC, album_id DESC`, userID)
}

// ListFavoriteAlbums returns every album in the personal favorites: albums
// favorited directly plus albums collected from hearted tracks. Direct
// favorites carry Favorite=true and their category; collected ones do not.
func (s *Store) ListFavoriteAlbums(ctx context.Context, userID int64, limit int) ([]model.Album, error) {
	if limit <= 0 {
		limit = -1
	}
	rows, err := s.DB.QueryContext(ctx, `SELECT `+albumCols+`, (fa.album_id IS NOT NULL), fa.category_id
		FROM albums a
		LEFT JOIN favorite_albums fa ON fa.album_id=a.id AND fa.user_id=?
		WHERE fa.album_id IS NOT NULL
		   OR EXISTS (SELECT 1 FROM tracks t JOIN favorites f ON f.track_id=t.id AND f.user_id=? WHERE t.album_id=a.id)
		ORDER BY COALESCE(fa.created_at, (SELECT MAX(f2.created_at) FROM tracks t2 JOIN favorites f2 ON f2.track_id=t2.id AND f2.user_id=? WHERE t2.album_id=a.id)) DESC, a.id DESC
		LIMIT ?`, userID, userID, userID, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.Album, 0)
	for rows.Next() {
		var fav bool
		var cat sql.NullInt64
		a, err := scanAlbum(rows, &fav, &cat)
		if err != nil {
			return nil, err
		}
		a.Favorite = fav
		if cat.Valid {
			v := cat.Int64
			a.CategoryID = &v
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

// ---------- Folder favorites ----------

func (s *Store) folderExists(ctx context.Context, id int64) (bool, error) {
	var one int
	err := s.DB.QueryRowContext(ctx, `SELECT 1 FROM folders WHERE id=?`, id).Scan(&one)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	return err == nil, err
}

// AddFolderFavorite favorites a whole folder; categoryID behaves like in
// AddAlbumFavorite (nil / 0 = default category).
func (s *Store) AddFolderFavorite(ctx context.Context, userID, folderID int64, categoryID *int64) error {
	ok, err := s.folderExists(ctx, folderID)
	if err != nil {
		return err
	}
	if !ok {
		return ErrNotFound
	}
	categoryID = normalizeCategoryID(categoryID)
	if categoryID != nil {
		owned, err := s.categoryOwned(ctx, userID, *categoryID)
		if err != nil {
			return err
		}
		if !owned {
			return ErrCategoryNotFound
		}
		_, err = s.DB.ExecContext(ctx,
			`INSERT INTO favorite_folders(user_id, folder_id, category_id, created_at) VALUES(?,?,?,?)
			 ON CONFLICT(user_id, folder_id) DO UPDATE SET category_id=excluded.category_id`, userID, folderID, *categoryID, time.Now().Unix())
		return err
	}
	_, err = s.DB.ExecContext(ctx,
		`INSERT INTO favorite_folders(user_id, folder_id, category_id, created_at) VALUES(?,?,NULL,?)
		 ON CONFLICT(user_id, folder_id) DO NOTHING`, userID, folderID, time.Now().Unix())
	return err
}

func (s *Store) RemoveFolderFavorite(ctx context.Context, userID, folderID int64) error {
	_, err := s.DB.ExecContext(ctx, `DELETE FROM favorite_folders WHERE user_id=? AND folder_id=?`, userID, folderID)
	return err
}

func (s *Store) FolderFavoriteState(ctx context.Context, userID, folderID int64) (bool, *int64, error) {
	var cat sql.NullInt64
	err := s.DB.QueryRowContext(ctx, `SELECT category_id FROM favorite_folders WHERE user_id=? AND folder_id=?`, userID, folderID).Scan(&cat)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil, nil
	}
	if err != nil {
		return false, nil, err
	}
	if cat.Valid {
		v := cat.Int64
		return true, &v, nil
	}
	return true, nil, nil
}

func (s *Store) FavoriteFolderIDs(ctx context.Context, userID int64) ([]int64, error) {
	return s.queryIDs(ctx, `SELECT folder_id FROM favorite_folders WHERE user_id=? ORDER BY created_at DESC, folder_id DESC`, userID)
}

func (s *Store) ListFavoriteFolders(ctx context.Context, userID int64, limit int) ([]model.Folder, error) {
	if limit <= 0 {
		limit = -1
	}
	rows, err := s.DB.QueryContext(ctx, `SELECT `+folderCols+`, ff.category_id
		FROM folders f
		JOIN favorite_folders ff ON ff.folder_id=f.id AND ff.user_id=?
		WHERE f.path <> ''
		ORDER BY ff.created_at DESC, f.id DESC
		LIMIT ?`, userID, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.Folder, 0)
	for rows.Next() {
		var cat sql.NullInt64
		f, err := scanFolder(rows, &cat)
		if err != nil {
			return nil, err
		}
		f.Favorite = true
		if cat.Valid {
			v := cat.Int64
			f.CategoryID = &v
		}
		out = append(out, f)
	}
	return out, rows.Err()
}

func (s *Store) queryIDs(ctx context.Context, query string, args ...any) ([]int64, error) {
	rows, err := s.DB.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]int64, 0)
	for rows.Next() {
		var id int64
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		out = append(out, id)
	}
	return out, rows.Err()
}
