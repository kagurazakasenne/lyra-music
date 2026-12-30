#!/usr/bin/env python3
"""Lyra end-to-end API test.

Runs against a freshly started Lyra container with an EMPTY data directory and
the fixture library produced by scripts/e2e.sh. Standard library only.
"""
import argparse
import hashlib
import http.cookiejar
import json
import os
import re
import socket
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

PASSED = 0
FAILED = []


def check(name, cond, detail=""):
    global PASSED
    if cond:
        PASSED += 1
        print(f"  PASS  {name}")
    else:
        FAILED.append(name)
        print(f"  FAIL  {name}" + (f"  -- {detail}" if detail else ""))


def section(title):
    print(f"\n== {title}")


class Client:
    def __init__(self, base, ssl_ctx=None):
        self.base = base.rstrip("/")
        self.jar = http.cookiejar.CookieJar()
        handlers = [urllib.request.HTTPCookieProcessor(self.jar)]
        if ssl_ctx is not None:
            handlers.append(urllib.request.HTTPSHandler(context=ssl_ctx))
        self.opener = urllib.request.build_opener(*handlers)

    def request(self, method, path, body=None, headers=None, csrf=True, timeout=90):
        h = {"Accept": "*/*"}
        h.update(headers or {})
        data = None
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            h["Content-Type"] = "application/json"
        if method.upper() not in ("GET", "HEAD", "OPTIONS") and csrf:
            h["X-Requested-With"] = "lyra"
        req = urllib.request.Request(self.base + path, data=data, headers=h, method=method.upper())
        try:
            resp = self.opener.open(req, timeout=timeout)
            return resp.status, {k.lower(): v for k, v in resp.headers.items()}, resp.read()
        except urllib.error.HTTPError as e:
            return e.code, {k.lower(): v for k, v in e.headers.items()}, e.read()

    def api(self, method, path, body=None, expect=200, headers=None):
        status, h, raw = self.request(method, path, body=body, headers=headers)
        if status != expect:
            raise AssertionError(f"{method} {path}: expected {expect}, got {status}: {raw[:400]!r}")
        if raw and "application/json" in h.get("content-type", ""):
            return json.loads(raw.decode("utf-8"))
        return None


def wait_scan(client, timeout=120):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        last = client.api("GET", "/api/scan/status")
        if not last["running"]:
            return last
        time.sleep(0.4)
    raise AssertionError(f"scan did not finish in {timeout}s: {last}")


def wait_prefetch(client, timeout=30):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        last = client.api("GET", "/api/cache/status")
        if not last["prefetch"]["running"]:
            return last
        time.sleep(0.2)
    raise AssertionError(f"prefetch did not finish in {timeout}s: {last}")


def wait_hot_files(client, count, timeout=15):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        last = client.api("GET", "/api/cache/status")
        if last["files"] >= count:
            return last
        time.sleep(0.2)
    raise AssertionError(f"hot cache did not reach {count} files: {last}")


def tls_handshake_info(host, port, server_hostname=None):
    """Returns (fingerprint, tls_version, peer_cert_der) from a real handshake."""
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    with socket.create_connection((host, port), timeout=10) as raw:
        with ctx.wrap_socket(raw, server_hostname=server_hostname or host) as tls:
            der = tls.getpeercert(binary_form=True)
            return ":".join(f"{b:02X}" for b in hashlib.sha256(der).digest()), tls.version(), der


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:18686")
    ap.add_argument("--tls-port", type=int, default=18443)
    ap.add_argument("--music-dir", default="")
    ap.add_argument("--music2-dir", default="")
    ap.add_argument("--data-dir", default="")
    args = ap.parse_args()

    anon = Client(args.base)
    admin = Client(args.base)

    # ------------------------------------------------------------------ health
    section("Health & security headers")
    st, h, raw = anon.request("GET", "/api/health")
    health = json.loads(raw)
    check("GET /api/health -> 200", st == 200, f"status={st}")
    check("health reports manual-only HDD access", health.get("hdd_access") == "manual-scan-and-playback-only", health)
    check("health reports idle storage", health.get("storage") == "idle", health)
    check("health identifies Lyra and exposes TLS info", health.get("name") == "Lyra" and re.fullmatch(r"([0-9A-F]{2}:){31}[0-9A-F]{2}", health.get("tls_fingerprint", "")) is not None and health.get("tls_port") == "8443", {k: health.get(k) for k in ("name", "tls_port", "tls_fingerprint")})
    check("X-Content-Type-Options: nosniff", h.get("x-content-type-options") == "nosniff", h.get("x-content-type-options"))
    check("X-Frame-Options: DENY", h.get("x-frame-options") == "DENY", h.get("x-frame-options"))
    check("CSP locks scripts to self", "script-src 'self'" in h.get("content-security-policy", "") and "default-src 'self'" in h.get("content-security-policy", ""), h.get("content-security-policy"))

    # --------------------------------------------------------------- auth flow
    section("First-run setup & authentication")
    status = anon.api("GET", "/api/auth/status")
    check("fresh instance requires setup", status["setup_required"] is True and status["authenticated"] is False, status)
    check("unauthenticated /api/home -> 401", anon.request("GET", "/api/home")[0] == 401)

    st, _, _ = anon.request("POST", "/api/auth/setup", body={"username": "admin", "password": "Lyra-Admin-2026!"}, csrf=False)
    check("POST without X-Requested-With is rejected (CSRF)", st == 403, f"status={st}")

    st, _, _ = anon.request("POST", "/api/auth/setup", body={"username": "admin", "password": "short"})
    check("weak password rejected", st == 400, f"status={st}")

    st, h, raw = admin.request("POST", "/api/auth/setup", body={"username": "admin", "password": "Lyra-Admin-2026!", "display_name": "管理员"})
    setup = json.loads(raw) if raw else {}
    check("admin setup -> 201", st == 201, f"status={st} {raw[:200]!r}")
    check("setup returns admin role", setup.get("user", {}).get("role") == "admin", setup)
    cookie_header = h.get("set-cookie", "")
    check("session cookie is HttpOnly", "httponly" in cookie_header.lower(), cookie_header)
    check("session cookie is SameSite=Strict", "samesite=strict" in cookie_header.lower(), cookie_header)
    check("password hash never serialized", "argon2" not in raw.decode("utf-8", "ignore").lower() and "password" not in setup.get("user", {}), setup)

    st, _, _ = anon.request("POST", "/api/auth/setup", body={"username": "admin2", "password": "Another-Password-2026!"})
    check("second setup attempt rejected (409)", st == 409, f"status={st}")

    status = admin.api("GET", "/api/auth/status")
    check("authenticated after setup", status["authenticated"] is True and status["user"]["username"] == "admin", status)

    # ------------------------------------------------------------------ HTTPS
    section("HTTPS listener, certificate fingerprint & pinned login")
    fp, tls_ver, der = tls_handshake_info("127.0.0.1", args.tls_port)
    check("TLS handshake succeeds on HTTPS port", len(der) > 0, len(der))
    check("negotiated TLS >= 1.2", tls_ver in ("TLSv1.2", "TLSv1.3"), tls_ver)
    check("handshake certificate matches /api/health fingerprint", fp == health.get("tls_fingerprint"), (fp, health.get("tls_fingerprint")))
    check("certificate is a compact ECDSA P-256 leaf", 350 < len(der) < 1100, len(der))

    tls_ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    tls_ctx.check_hostname = False
    tls_ctx.verify_mode = ssl.CERT_NONE  # the app pins the fingerprint instead of trusting a CA
    https_base = f"https://127.0.0.1:{args.tls_port}"
    sec = Client(https_base, ssl_ctx=tls_ctx)
    h2 = sec.api("GET", "/api/health")
    check("GET https /api/health -> 200", h2.get("status") == "ok", h2)
    st, h, raw = sec.request("POST", "/api/auth/login", body={"username": "admin", "password": "Lyra-Admin-2026!"})
    cookie = h.get("set-cookie", "")
    check("login over HTTPS -> 200", st == 200, f"status={st} {raw[:120]!r}")
    check("HTTPS session cookie is Secure + HttpOnly + SameSite=Strict", "secure" in cookie.lower() and "httponly" in cookie.lower() and "samesite=strict" in cookie.lower(), cookie)
    st, _, _ = sec.request("GET", "/api/home")
    check("HTTPS session can call the API", st == 200, f"status={st}")
    st, h, body = sec.request("GET", "/")
    check("HTTPS also serves the web UI", st == 200 and "text/html" in h.get("content-type", ""), (st, h.get("content-type")))
    st, h, _ = sec.request("GET", "/api/health")
    check("HTTPS responses carry HSTS", "max-age=" in h.get("strict-transport-security", ""), h.get("strict-transport-security"))
    sec.api("POST", "/api/auth/logout", body={}, expect=204)
    st, _, _ = sec.request("GET", "/api/home")
    check("HTTPS logout revokes session -> 401", st == 401, f"status={st}")

    # A plain HTTP request to the TLS port must not succeed.
    try:
        req = urllib.request.Request(f"http://127.0.0.1:{args.tls_port}/api/health")
        with urllib.request.urlopen(req, timeout=5) as r:
            plain_status = r.status
    except Exception as e:  # noqa: BLE001 - any transport error means plain HTTP was refused
        plain_status = getattr(e, "code", 0) or 0
    # Go's TLS listener answers a plaintext request with 400 and closes the connection;
    # either a transport error or that 400 means the request was not served.
    check("plain HTTP on the TLS port is refused", plain_status in (0, 400), f"status={plain_status}")

    # ---------------------------------------------------------- pre-scan state
    section("Pre-scan state (no HDD access)")
    st, _, _ = admin.request("GET", "/api/folders/root")
    check("folders/root before any scan -> 404", st == 404, f"status={st}")
    home = admin.api("GET", "/api/home")
    check("home before scan: zero tracks", home["stats"]["tracks"] == 0, home["stats"])
    check("home before scan: not initialized", home["stats"]["initialized"] is False, home["stats"])
    check("home before scan: no scan running", home["scan"]["running"] is False, home["scan"])

    # ------------------------------------------------------------- first scan
    section("Manual scan")
    t0 = time.time()
    scan = admin.api("POST", "/api/scan", body={}, expect=202)
    check("POST /api/scan -> 202", scan["running"] is True, scan)
    st, _, _ = admin.request("POST", "/api/scan", body={})
    check("concurrent scan rejected (409)", st == 409, f"status={st}")
    final = wait_scan(admin)
    print(f"        scan took {time.time() - t0:.1f}s: {final}")
    check("scan phase done", final["phase"] == "done", final)
    check("scan added 10 tracks", final["added"] == 10 and final["total"] == 10, final)
    check("scan failed 0", final["failed"] == 0, final)
    check("scan removed 0", final["removed"] == 0, final)
    check("scan finished with no error", final["last_error"] == "", final)

    home = admin.api("GET", "/api/home")
    stats = home["stats"]
    check("home stats: 10 tracks", stats["tracks"] == 10, stats)
    check("home stats: 4 folders (root excluded)", stats["folders"] == 4, stats)
    check("home stats: >= 4 artists", stats["artists"] >= 4, stats)
    check("home stats: >= 4 genres", stats["genres"] >= 4, stats)
    check("home stats: >= 6 albums", stats["albums"] >= 6, stats)
    check("home stats: initialized + last_scan_at", stats["initialized"] is True and stats["last_scan_at"] > 0, stats)
    check("home stats: duration & size aggregated", stats["total_duration_ms"] > 0 and stats["total_size_bytes"] > 0, stats)

    # Re-scan without changes must be idempotent.
    admin.api("POST", "/api/scan", body={}, expect=202)
    again = wait_scan(admin)
    check("idempotent rescan: added 0, updated 10, removed 0", again["added"] == 0 and again["updated"] == 10 and again["removed"] == 0, again)

    # ------------------------------------------------------------ all tracks
    section("Tracks, metadata & lyrics")
    tracks_resp = admin.api("GET", "/api/tracks?all=1&sort=title")
    tracks = tracks_resp["tracks"]
    check("GET /api/tracks?all=1 -> 10", len(tracks) == 10 and tracks_resp["total"] == 10, tracks_resp.get("total"))
    by_title = {t["title"]: t for t in tracks}
    for title in ["爱在西元前", "简单爱", "双截棍", "夏天", "那年夏天", "千与千寻", "龙猫", "风之甬道", "远方的寂静"]:
        check(f"track present: {title}", title in by_title, sorted(by_title))
    untagged = next((t for t in tracks if "无标签" in t["title"]), None)
    check("untagged file falls back to filename", untagged is not None, sorted(by_title))
    if untagged:
        check("untagged file gets fallback artist/album/genre",
              untagged["artist"] == "未知歌手" and untagged["album"] == "Loose Tracks" and untagged["genre"] == "未分类", untagged)

    page = admin.api("GET", "/api/tracks?limit=4&offset=0&sort=title")
    check("pagination limit/offset works", len(page["tracks"]) == 4 and page["total"] == 10, page.get("total"))
    for sort in ["title", "artist", "album", "added", "duration"]:
        r = admin.api("GET", f"/api/tracks?all=1&sort={sort}")
        check(f"sort={sort} returns 10 tracks", len(r["tracks"]) == 10, len(r["tracks"]))

    t_mp3 = by_title["爱在西元前"]
    t_flac = by_title["简单爱"]
    t_m4a = by_title["双截棍"]
    t_wav = by_title["夏天"]
    t_ogg = by_title["那年夏天"]
    t_alac = by_title["千与千寻"]
    t_wma = by_title["龙猫"]
    t_aiff = by_title["风之甬道"]
    t_opus = by_title["远方的寂静"]

    check("mp3 metadata parsed", t_mp3["artist"] == "周杰伦" and t_mp3["album"] == "范特西" and t_mp3["year"] == 2001 and t_mp3["track_no"] == 1 and t_mp3["genre"] == "流行", t_mp3)
    check("mp3 is direct-play", t_mp3["needs_transcode"] is False, t_mp3["needs_transcode"])
    check("flac is direct-play with lossless info", t_flac["needs_transcode"] is False and t_flac["format"] == "FLAC" and t_flac["sample_rate"] == 44100, t_flac)
    check("m4a(aac) is direct-play", t_m4a["needs_transcode"] is False and t_m4a["format"] == "M4A", t_m4a)
    check("wav is direct-play", t_wav["needs_transcode"] is False, t_wav["needs_transcode"])
    check("ogg vorbis is direct-play", t_ogg["needs_transcode"] is False, t_ogg["needs_transcode"])
    check("opus is direct-play", t_opus["needs_transcode"] is False, t_opus["needs_transcode"])
    check("alac in m4a needs transcode", t_alac["needs_transcode"] is True and "alac" in t_alac["codec"].lower(), t_alac)
    check("wma needs transcode", t_wma["needs_transcode"] is True, t_wma)
    check("aiff needs transcode", t_aiff["needs_transcode"] is True, t_aiff)

    detail = admin.api("GET", f"/api/tracks/{t_flac['id']}")
    check("sidecar .lrc lyrics loaded & marked synced", detail["lyrics_source"] == "lrc" and detail["lyrics_synced"] is True and "说不上为什么" in detail["lyrics"], {k: detail.get(k) for k in ("lyrics_source", "lyrics_synced")})
    check("absolute storage path exposed", detail["absolute_path"] == "/music/周杰伦 - 范特西/02 简单爱.flac", detail["absolute_path"])
    check("added_at populated", detail["added_at"] > 0, detail["added_at"])

    detail_txt = admin.api("GET", f"/api/tracks/{t_m4a['id']}")
    check("sidecar .txt lyrics loaded as plain text", detail_txt["lyrics_source"] == "txt" and detail_txt["lyrics_synced"] is False and "岩烧店" in detail_txt["lyrics"], detail_txt.get("lyrics_source"))

    detail_none = admin.api("GET", f"/api/tracks/{t_mp3['id']}")
    check("track without lyrics reports empty lyrics", detail_none["lyrics"] == "" and detail_none["lyrics_source"] == "", {k: detail_none.get(k) for k in ("lyrics_source", "lyrics")})

    # -------------------------------------------------------------- folders
    section("Folders & covers")
    root = admin.api("GET", "/api/folders/root")
    check("root folder is named 音乐库", root["folder"]["name"] == "音乐库" and root["folder"]["path"] == "", root["folder"])
    check("root aggregates all 10 tracks", root["folder"]["total_count"] == 10, root["folder"])
    check("root has 3 top-level folders", len(root["children"]) == 3 and root["folder"]["child_count"] == 3, [c["name"] for c in root["children"]])
    check("root cover comes from cover.jpg", root["folder"]["cover_url"].startswith("/api/covers/"), root["folder"]["cover_url"])
    root_tracks = admin.api("GET", f"/api/folders/{root['folder']['id']}/tracks")
    check("root recursive track listing returns all 10 tracks", root_tracks["total"] == 10 and len(root_tracks["tracks"]) == 10, root_tracks.get("total"))
    child_by_name = {c["name"]: c for c in root["children"]}
    check("top-level folders listed", set(child_by_name) == {"周杰伦 - 范特西", "久石让 - 原声精选", "Loose Tracks"}, sorted(child_by_name))
    jay = child_by_name["周杰伦 - 范特西"]
    hisaishi = child_by_name["久石让 - 原声精选"]
    loose = child_by_name["Loose Tracks"]
    check("folder cover from folder image (cover.jpg)", jay["cover_url"].startswith("/api/covers/") and jay["direct_count"] == 3 and jay["total_count"] == 3, jay)
    check("folder cover from folder.png", hisaishi["cover_url"].startswith("/api/covers/") and hisaishi["direct_count"] == 2 and hisaishi["total_count"] == 5, hisaishi)
    check("nested folder counted", hisaishi["child_count"] == 1, hisaishi)
    check("folder without images has no cover", loose["cover_url"] == "", loose["cover_url"])

    jay_detail = admin.api("GET", f"/api/folders/{jay['id']}")
    check("folder detail: breadcrumbs + direct tracks", len(jay_detail["breadcrumbs"]) == 2 and len(jay_detail["tracks"]) == 3, (len(jay_detail["breadcrumbs"]), len(jay_detail["tracks"])))
    check("folder tracks ordered by track number", [t["title"] for t in jay_detail["tracks"]] == ["爱在西元前", "简单爱", "双截棍"], [t["title"] for t in jay_detail["tracks"]])

    hisaishi_detail = admin.api("GET", f"/api/folders/{hisaishi['id']}")
    check("nested subfolder listed", len(hisaishi_detail["children"]) == 1 and hisaishi_detail["children"][0]["name"] == "Disc 2", hisaishi_detail["children"])
    sub = hisaishi_detail["children"][0]
    sub_tracks = admin.api("GET", f"/api/folders/{sub['id']}/tracks")
    check("subfolder recursive track listing", sub_tracks["total"] == 3, sub_tracks.get("total"))
    parent_tracks = admin.api("GET", f"/api/folders/{hisaishi['id']}/tracks")
    check("parent folder recursive track listing includes children", parent_tracks["total"] == 5, parent_tracks.get("total"))

    # ------------------------------------------------- albums / artists / genres
    section("Albums, artists, genres")
    albums_resp = admin.api("GET", "/api/albums?limit=500&sort=recent")
    albums = {a["title"]: a for a in albums_resp["albums"]}
    check("album 范特西 with 3 tracks", "范特西" in albums and albums["范特西"]["track_count"] == 3 and albums["范特西"]["album_artist"] == "周杰伦", albums.get("范特西"))
    check("album cover resolved from folder image", albums["范特西"]["cover_url"].startswith("/api/covers/"), albums["范特西"]["cover_url"])
    check("album Summer groups wav + ogg", "Summer" in albums and albums["Summer"]["track_count"] == 2, albums.get("Summer"))
    check("album My Neighbor Totoro groups wma + aiff", "My Neighbor Totoro" in albums and albums["My Neighbor Totoro"]["track_count"] == 2, albums.get("My Neighbor Totoro"))
    check("album Spirited Away present", "Spirited Away" in albums and albums["Spirited Away"]["track_count"] == 1, sorted(albums))
    for sort in ["recent", "title", "artist", "year"]:
        r = admin.api("GET", f"/api/albums?limit=500&sort={sort}")
        check(f"albums sort={sort} works", len(r["albums"]) == albums_resp["total"], len(r["albums"]))

    fan = admin.api("GET", f"/api/albums/{albums['范特西']['id']}")
    check("album detail returns ordered tracks", [t["title"] for t in fan["tracks"]] == ["爱在西元前", "简单爱", "双截棍"], [t["title"] for t in fan["tracks"]])
    check("album duration aggregated", fan["album"]["duration_ms"] > 0, fan["album"])

    artists_resp = admin.api("GET", "/api/artists?limit=500")
    artists = {a["name"]: a for a in artists_resp["artists"]}
    check("artist 周杰伦 with 3 tracks & cover", artists["周杰伦"]["track_count"] == 3 and artists["周杰伦"]["cover_url"].startswith("/api/covers/"), artists.get("周杰伦"))
    check("artist 久石让 with 5 tracks", artists["久石让"]["track_count"] == 5, artists.get("久石让"))
    check("artist 林海 present", "林海" in artists, sorted(artists))
    jay_artist = admin.api("GET", f"/api/artists/{artists['周杰伦']['id']}")
    check("artist detail: albums + tracks", len(jay_artist["albums"]) == 1 and len(jay_artist["tracks"]) == 3, (len(jay_artist["albums"]), len(jay_artist["tracks"])))

    genres_resp = admin.api("GET", "/api/genres")
    genres = {g["name"]: g for g in genres_resp["genres"]}
    check("genre 流行 with 3 tracks", genres["流行"]["track_count"] == 3, genres.get("流行"))
    check("genre 原声 with 5 tracks", genres["原声"]["track_count"] == 5, genres.get("原声"))
    genre_detail = admin.api("GET", f"/api/genres/{genres['流行']['id']}")
    check("genre detail returns tracks", len(genre_detail["tracks"]) == 3, len(genre_detail["tracks"]))

    # ---------------------------------------------------------------- search
    section("Search")
    s1 = admin.api("GET", "/api/search?q=" + urllib.parse.quote("周杰伦"))
    check("search by artist finds tracks/albums/artists", len(s1["tracks"]) == 3 and any(a["title"] == "范特西" for a in s1["albums"]) and any(a["name"] == "周杰伦" for a in s1["artists"]), {k: len(s1[k]) for k in ("tracks", "albums", "artists")})
    s2 = admin.api("GET", "/api/search?q=Summer")
    check("search album title", any(a["title"] == "Summer" for a in s2["albums"]), [a["title"] for a in s2["albums"]])
    s3 = admin.api("GET", "/api/search?q=Disc")
    check("search folder name", any(f["name"] == "Disc 2" for f in s3["folders"]), [f["name"] for f in s3["folders"]])
    s4 = admin.api("GET", "/api/search?q=" + urllib.parse.quote("千与千寻"))
    check("search Chinese track title", any(t["title"] == "千与千寻" for t in s4["tracks"]), [t["title"] for t in s4["tracks"]])
    s5 = admin.api("GET", "/api/search?q=" + urllib.parse.quote("%"))
    check("LIKE wildcard is escaped", len(s5["tracks"]) == 0 and len(s5["albums"]) == 0, {k: len(s5[k]) for k in ("tracks", "albums")})
    s6 = admin.api("GET", "/api/search?q=")
    check("empty search returns empty groups", s6["tracks"] == [] and s6["albums"] == [], s6)

    # ---------------------------------------------------------------- covers
    section("Cover cache")
    cover_url = albums["范特西"]["cover_url"]
    st, h, body = admin.request("GET", cover_url)
    check("cover served as JPEG", st == 200 and h.get("content-type") == "image/jpeg" and body[:2] == b"\xff\xd8", (st, h.get("content-type"), body[:4]))
    check("cover is immutable-cached with ETag", "immutable" in h.get("cache-control", "") and "etag" in h, h.get("cache-control"))
    st, _, _ = admin.request("GET", cover_url, headers={"If-None-Match": h.get("etag", "")})
    check("cover conditional request -> 304", st == 304, f"status={st}")
    st, _, _ = anon.request("GET", cover_url)
    check("cover requires auth -> 401", st == 401, f"status={st}")

    # ------------------------------------------------------------- streaming
    section("Streaming & on-demand transcode")

    def fetch_stream(track, headers=None):
        return admin.request("GET", f"/api/tracks/{track['id']}/stream", headers=headers)

    st, h, body = fetch_stream(t_mp3, {"Range": "bytes=0-1023"})
    check("mp3 Range -> 206 audio/mpeg", st == 206 and h.get("content-type") == "audio/mpeg" and len(body) == 1024 and h.get("accept-ranges") == "bytes", (st, h.get("content-type"), len(body)))
    check("mp3 Content-Range matches file size", h.get("content-range", "").startswith("bytes 0-1023/") and int(h.get("content-range", "0/0").split("/")[1]) == t_mp3["file_size"], h.get("content-range"))
    st, h, body = fetch_stream(t_mp3)
    check("mp3 full GET -> 200 and exact size", st == 200 and len(body) == t_mp3["file_size"], (st, len(body), t_mp3["file_size"]))

    st, h, body = fetch_stream(t_flac, {"Range": "bytes=0-511"})
    check("flac Range -> 206 audio/flac", st == 206 and h.get("content-type") == "audio/flac" and len(body) == 512, (st, h.get("content-type")))
    st, h, body = fetch_stream(t_m4a, {"Range": "bytes=0-255"})
    check("m4a(aac) Range -> 206 audio/mp4", st == 206 and h.get("content-type") == "audio/mp4" and len(body) == 256, (st, h.get("content-type")))
    st, h, body = fetch_stream(t_ogg, {"Range": "bytes=0-255"})
    check("ogg Range -> 206 audio/ogg", st == 206 and h.get("content-type") == "audio/ogg", (st, h.get("content-type")))
    st, h, body = fetch_stream(t_wav, {"Range": "bytes=0-255"})
    check("wav Range -> 206 audio/wav", st == 206 and h.get("content-type") == "audio/wav", (st, h.get("content-type")))
    st, h, body = fetch_stream(t_opus, {"Range": "bytes=0-255"})
    check("opus Range -> 206 audio/ogg", st == 206 and h.get("content-type") == "audio/ogg", (st, h.get("content-type")))

    # ALAC (lossless, non-browser) -> FLAC, cached on SSD.
    st, h, body = fetch_stream(t_alac, {"Range": "bytes=0-1023"})
    check("alac transcoded to FLAC (Range 206)", st == 206 and h.get("content-type") == "audio/flac" and len(body) == 1024, (st, h.get("content-type"), len(body), body[:120]))
    st, h, full_alac = fetch_stream(t_alac)
    check("alac transcode full body is FLAC stream", st == 200 and full_alac[:4] == b"fLaC" and h.get("content-type") == "audio/flac", (st, full_alac[:8]))
    st2, _, full_alac2 = fetch_stream(t_alac)
    check("alac second play served from cache (identical bytes)", st2 == 200 and full_alac2 == full_alac, (st2, len(full_alac2), len(full_alac)))

    # WMA (lossy, non-browser) -> MP3 192k, cached on SSD.
    st, h, full_wma = fetch_stream(t_wma)
    check("wma transcoded to MP3", st == 200 and h.get("content-type") == "audio/mpeg" and (full_wma[:3] == b"ID3" or full_wma[0] == 0xFF), (st, h.get("content-type"), full_wma[:8]))
    st, h, full_wma2 = fetch_stream(t_wma, {"Range": "bytes=0-4095"})
    check("wma cached transcode supports Range", st == 206 and len(full_wma2) == 4096 and h.get("content-type") == "audio/mpeg", (st, len(full_wma2)))

    # AIFF (lossless PCM) -> FLAC.
    st, h, full_aiff = fetch_stream(t_aiff)
    check("aiff transcoded to FLAC", st == 200 and h.get("content-type") == "audio/flac" and full_aiff[:4] == b"fLaC", (st, h.get("content-type"), full_aiff[:8]))

    if args.data_dir:
        tdir = os.path.join(args.data_dir, "transcodes")
        files = sorted(os.listdir(tdir)) if os.path.isdir(tdir) else []
        check("transcode cache written on SSD data dir", any(f.endswith(".flac") for f in files) and any(f.endswith(".mp3") for f in files) and not any(f.endswith(".part") for f in files), files)
        cdir = os.path.join(args.data_dir, "covers")
        cfiles = [f for f in os.listdir(cdir)] if os.path.isdir(cdir) else []
        check("cover cache written on SSD data dir", len(cfiles) >= 3 and all(f.endswith(".jpg") for f in cfiles), cfiles)

    # ------------------------------------------------- favorites & profile
    section("Favorites, profile & recent plays")
    admin.api("PUT", f"/api/tracks/{t_flac['id']}/favorite", expect=204)
    ids = admin.api("GET", "/api/me/favorites/ids")["ids"]
    check("favorite added", ids == [t_flac["id"]], ids)
    home = admin.api("GET", "/api/home")
    check("home shows favorite track", [t["id"] for t in home["favorites"]] == [t_flac["id"]] and home["favorites"][0]["favorite"] is True, home["favorites"])
    check("home aggregates favorite album/artist", any(a["title"] == "范特西" for a in home["favorite_albums"]), home["favorite_albums"])
    prof = admin.api("GET", "/api/me/profile")
    check("profile lists favorites + stats", len(prof["tracks"]) == 1 and prof["stats"]["favorites"] == 1 and len(prof["albums"]) == 1 and len(prof["artists"]) == 1, prof["stats"])

    # --------------------------- favorite categories & album/folder favorites
    section("Favorite categories, whole-album & whole-folder favorites")
    album_summer = albums["Summer"]["id"]
    album_fan = albums["范特西"]["id"]
    folder_jay = jay["id"]
    folder_sub = sub["id"]
    root_id = root["folder"]["id"]

    admin.api("PUT", f"/api/albums/{album_summer}/favorite", expect=204)
    admin.api("PUT", f"/api/albums/{album_summer}/favorite", expect=204)  # idempotent
    admin.api("PUT", f"/api/folders/{folder_sub}/favorite", expect=204)
    ids_res = admin.api("GET", "/api/me/favorites/ids")
    check("favorite ids expose album_ids and folder_ids", ids_res["album_ids"] == [album_summer] and ids_res["folder_ids"] == [folder_sub] and ids_res["ids"] == [t_flac["id"]], ids_res)
    alb = admin.api("GET", f"/api/albums/{album_summer}")
    check("album detail reports favorite=true", alb["album"]["favorite"] is True, alb["album"])
    fld = admin.api("GET", f"/api/folders/{folder_sub}")
    check("folder detail reports favorite=true", fld["folder"]["favorite"] is True, fld["folder"])
    check("unfavorited album/folder default to favorite=false", fan["album"]["favorite"] is False and jay_detail["folder"]["favorite"] is False, (fan["album"].get("favorite"), jay_detail["folder"].get("favorite")))

    st, _, _ = admin.request("PUT", "/api/albums/999999/favorite")
    check("favoriting a missing album -> 404", st == 404, f"status={st}")
    st, _, _ = admin.request("PUT", "/api/folders/999999/favorite")
    check("favoriting a missing folder -> 404", st == 404, f"status={st}")
    st, _, _ = admin.request("PUT", f"/api/folders/{root_id}/favorite")
    check("favoriting the library root -> 400", st == 400, f"status={st}")
    st, _, _ = admin.request("PUT", "/api/albums/abc/favorite")
    check("favoriting with a non-numeric id -> 400", st == 400, f"status={st}")

    home = admin.api("GET", "/api/home")
    fav_album_titles = [a["title"] for a in home["favorite_albums"]]
    check("home favorite_albums merges explicit and collected albums", "Summer" in fav_album_titles and "范特西" in fav_album_titles, fav_album_titles)
    summer_home = next(a for a in home["favorite_albums"] if a["title"] == "Summer")
    fan_home = next(a for a in home["favorite_albums"] if a["title"] == "范特西")
    check("explicit album favorite flagged, collected one not", summer_home["favorite"] is True and fan_home["favorite"] is False, (summer_home.get("favorite"), fan_home.get("favorite")))
    check("home lists favorited folder compactly", [f["id"] for f in home["favorite_folders"]] == [folder_sub] and home["favorite_folders"][0]["name"] == "Disc 2" and home["favorite_folders"][0]["favorite"] is True, home["favorite_folders"])
    def_cat = home["favorite_categories"][0] if home["favorite_categories"] else {}
    check("home lists the built-in default category first with counts",
          len(home["favorite_categories"]) == 1 and def_cat.get("id") == 0 and def_cat.get("name") == "默认收藏夹" and def_cat.get("is_default") is True
          and (def_cat.get("track_count"), def_cat.get("album_count"), def_cat.get("folder_count"), def_cat.get("item_count")) == (1, 1, 1, 3),
          home["favorite_categories"])
    prof = admin.api("GET", "/api/me/profile")
    check("profile returns folders and categories", [f["id"] for f in prof["folders"]] == [folder_sub] and [c["name"] for c in prof["favorite_categories"]] == ["默认收藏夹"], (prof.get("folders"), prof.get("favorite_categories")))

    created_cat = admin.api("POST", "/api/me/favorite-categories", body={"name": "  深夜循环  "}, expect=201)
    cat1 = created_cat["category"]
    check("category created with trimmed name", cat1["name"] == "深夜循环" and cat1["item_count"] == 0, cat1)
    st, _, _ = admin.request("POST", "/api/me/favorite-categories", body={"name": "深夜循环"})
    check("duplicate category name -> 409", st == 409, f"status={st}")
    st, _, _ = admin.request("POST", "/api/me/favorite-categories", body={"name": "   "})
    check("blank category name -> 400", st == 400, f"status={st}")
    st, _, _ = admin.request("POST", "/api/me/favorite-categories", body={"name": "长" * 25})
    check("category name over 24 chars -> 400", st == 400, f"status={st}")
    cat2 = admin.api("POST", "/api/me/favorite-categories", body={"name": "通勤"}, expect=201)["category"]
    cats = admin.api("GET", "/api/me/favorite-categories")["categories"]
    check("categories listed as default first, then in creation order", [c["name"] for c in cats] == ["默认收藏夹", "深夜循环", "通勤"], cats)
    st, _, _ = admin.request("POST", "/api/me/favorite-categories", body={"name": "默认收藏夹"})
    check("cannot create a category named like the default one -> 409", st == 409, f"status={st}")
    st, _, _ = admin.request("PATCH", "/api/me/favorite-categories/0", body={"name": "改个名"})
    check("default category cannot be renamed -> 400", st == 400, f"status={st}")
    st, _, _ = admin.request("DELETE", "/api/me/favorite-categories/0")
    check("default category cannot be deleted -> 400", st == 400, f"status={st}")
    ren = admin.api("PATCH", f"/api/me/favorite-categories/{cat2['id']}", body={"name": "上班路上"})
    check("category renamed", ren["category"]["name"] == "上班路上", ren)
    st, _, _ = admin.request("PATCH", f"/api/me/favorite-categories/{cat2['id']}", body={"name": "深夜循环"})
    check("renaming to an existing name -> 409", st == 409, f"status={st}")
    st, _, _ = admin.request("PATCH", "/api/me/favorite-categories/999999", body={"name": "x"})
    check("renaming a missing category -> 404", st == 404, f"status={st}")

    # One-call favorite + categorize (what the picker does when you heart something new).
    admin.api("PUT", f"/api/albums/{album_summer}/favorite", body={"category_id": cat1["id"]}, expect=204)
    alb = admin.api("GET", f"/api/albums/{album_summer}")
    check("favoriting an album with category_id files it in one call", alb["album"]["favorite"] is True and alb["album"].get("category_id") == cat1["id"], alb["album"])
    admin.api("PUT", f"/api/tracks/{t_flac['id']}/favorite", body={"category_id": cat1["id"]}, expect=204)
    prof = admin.api("GET", "/api/me/profile")
    ptrack = next(t for t in prof["tracks"] if t["id"] == t_flac["id"])
    check("favoriting a track with category_id files it in one call", ptrack.get("category_id") == cat1["id"], ptrack.get("category_id"))
    st, _, _ = admin.request("PUT", f"/api/tracks/{t_wma['id']}/favorite", body={"category_id": 999999})
    check("favoriting with an unknown category -> 404", st == 404, f"status={st}")
    check("failed favorite with unknown category left no favorite", admin.api("GET", "/api/me/favorites/ids")["ids"] == [t_flac["id"]], admin.api("GET", "/api/me/favorites/ids"))

    admin.api("PUT", f"/api/me/favorites/track/{t_flac['id']}/category", body={"category_id": cat1["id"]}, expect=204)
    admin.api("PUT", f"/api/me/favorites/album/{album_summer}/category", body={"category_id": cat1["id"]}, expect=204)
    admin.api("PUT", f"/api/me/favorites/folder/{folder_sub}/category", body={"category_id": cat2["id"]}, expect=204)
    admin.api("PUT", f"/api/me/favorites/album/{album_fan}/category", body={"category_id": cat2["id"]}, expect=204)  # promotes collected album
    cats = admin.api("GET", "/api/me/favorite-categories")["categories"]
    c1 = next(c for c in cats if c["id"] == cat1["id"])
    c2 = next(c for c in cats if c["id"] == cat2["id"])
    check("category counts aggregate tracks, albums and folders", (c1["track_count"], c1["album_count"], c1["folder_count"], c1["item_count"]) == (1, 1, 0, 2), c1)
    check("second category counts", (c2["track_count"], c2["album_count"], c2["folder_count"], c2["item_count"]) == (0, 1, 1, 2), c2)
    prof = admin.api("GET", "/api/me/profile")
    ptrack = next(t for t in prof["tracks"] if t["id"] == t_flac["id"])
    psummer = next(a for a in prof["albums"] if a["title"] == "Summer")
    pfan = next(a for a in prof["albums"] if a["title"] == "范特西")
    psub = next(f for f in prof["folders"] if f["id"] == folder_sub)
    check("profile carries category_id on tracks, albums and folders",
          ptrack.get("category_id") == cat1["id"] and psummer.get("category_id") == cat1["id"] and pfan.get("category_id") == cat2["id"] and pfan["favorite"] is True and psub.get("category_id") == cat2["id"],
          (ptrack.get("category_id"), psummer.get("category_id"), pfan.get("category_id"), psub.get("category_id")))
    home = admin.api("GET", "/api/home")
    check("home carries favorite categories with counts", [c["name"] for c in home["favorite_categories"]] == ["默认收藏夹", "深夜循环", "上班路上"] and home["favorite_categories"][1]["item_count"] == 2 and home["favorite_categories"][0]["item_count"] == 0, home["favorite_categories"])
    home_track = next(t for t in home["favorites"] if t["id"] == t_flac["id"])
    check("home favorite track carries category_id", home_track.get("category_id") == cat1["id"], home_track.get("category_id"))

    st, _, _ = admin.request("PUT", f"/api/me/favorites/track/{t_mp3['id']}/category", body={"category_id": cat1["id"]})
    check("categorizing a non-favorited track -> 404", st == 404, f"status={st}")
    st, _, _ = admin.request("PUT", f"/api/me/favorites/folder/{folder_jay}/category", body={"category_id": cat1["id"]})
    check("categorizing a non-favorited folder -> 404", st == 404, f"status={st}")
    st, _, _ = admin.request("PUT", f"/api/me/favorites/track/{t_flac['id']}/category", body={"category_id": 999999})
    check("unknown category -> 404", st == 404, f"status={st}")
    st, _, _ = admin.request("PUT", f"/api/me/favorites/artist/1/category", body={"category_id": cat1["id"]})
    check("unsupported favorite kind -> 400", st == 400, f"status={st}")
    st, _, _ = admin.request("PUT", "/api/me/favorites/track/abc/category", body={"category_id": cat1["id"]})
    check("non-numeric favorite id -> 400", st == 400, f"status={st}")

    # Favoriting with category_id 0 (or no category) lands in the default category.
    admin.api("PUT", f"/api/folders/{folder_jay}/favorite", body={"category_id": 0}, expect=204)
    prof = admin.api("GET", "/api/me/profile")
    pjay = next(f for f in prof["folders"] if f["id"] == folder_jay)
    check("favoriting a folder with category_id 0 uses the default category", pjay["favorite"] is True and pjay.get("category_id") is None, pjay)
    cats = admin.api("GET", "/api/me/favorite-categories")["categories"]
    check("default category counts uncategorized favorites", cats[0]["name"] == "默认收藏夹" and cats[0]["folder_count"] == 1 and cats[0]["item_count"] == 1, cats[0])
    admin.api("DELETE", f"/api/folders/{folder_jay}/favorite", expect=204)

    admin.api("PUT", f"/api/me/favorites/track/{t_flac['id']}/category", body={"category_id": None}, expect=204)
    prof = admin.api("GET", "/api/me/profile")
    ptrack = next(t for t in prof["tracks"] if t["id"] == t_flac["id"])
    check("moving an item back to the default category clears category_id", ptrack.get("category_id") is None, ptrack.get("category_id"))
    admin.api("PUT", f"/api/me/favorites/folder/{folder_sub}/category", body={"category_id": 0}, expect=204)
    prof = admin.api("GET", "/api/me/profile")
    psub = next(f for f in prof["folders"] if f["id"] == folder_sub)
    check("assigning category_id 0 moves an item to the default category", psub.get("category_id") is None, psub.get("category_id"))
    admin.api("DELETE", f"/api/me/favorite-categories/{cat2['id']}", expect=204)
    prof = admin.api("GET", "/api/me/profile")
    pfan = next(a for a in prof["albums"] if a["title"] == "范特西")
    psub = next(f for f in prof["folders"] if f["id"] == folder_sub)
    check("deleting a category keeps its favorites in the default category", pfan["favorite"] is True and pfan.get("category_id") is None and psub["favorite"] is True and psub.get("category_id") is None, (pfan.get("category_id"), psub.get("category_id")))
    cats = admin.api("GET", "/api/me/favorite-categories")["categories"]
    check("deleted category's favorites count toward the default category", cats[0]["name"] == "默认收藏夹" and (cats[0]["track_count"], cats[0]["album_count"], cats[0]["folder_count"]) == (1, 1, 1), cats[0])
    st, _, _ = admin.request("DELETE", f"/api/me/favorite-categories/{cat2['id']}")
    check("deleting a missing category -> 404", st == 404, f"status={st}")

    admin.api("DELETE", f"/api/albums/{album_summer}/favorite", expect=204)
    admin.api("DELETE", f"/api/folders/{folder_sub}/favorite", expect=204)
    ids_res = admin.api("GET", "/api/me/favorites/ids")
    check("album/folder favorites removed", ids_res["album_ids"] == [album_fan] and ids_res["folder_ids"] == [], ids_res)

    admin.api("POST", "/api/me/recent", body={"track_id": t_flac["id"]}, expect=204)
    time.sleep(0.05)
    admin.api("POST", "/api/me/recent", body={"track_id": t_mp3["id"]}, expect=204)
    time.sleep(0.05)
    admin.api("POST", "/api/me/recent", body={"track_id": t_mp3["id"]}, expect=204)
    home = admin.api("GET", "/api/home")
    recent_ids = [t["id"] for t in home["recent"]]
    check("recent plays ordered most-recent-first, de-duplicated", recent_ids == [t_mp3["id"], t_flac["id"]], recent_ids)
    prof = admin.api("GET", "/api/me/profile")
    check("profile play counter aggregated", prof["stats"]["plays"] == 3, prof["stats"])

    roam = admin.api("GET", "/api/roam?limit=5")
    roam_ids = [t["id"] for t in roam["tracks"]]
    check("roam returns 5 unique tracks", len(roam_ids) == 5 and len(set(roam_ids)) == 5, roam_ids)
    check("roam avoids recently played tracks", t_mp3["id"] not in roam_ids and t_flac["id"] not in roam_ids, roam_ids)
    roam_all = admin.api("GET", "/api/roam?limit=100")
    check("roam caps at library size (10)", len(roam_all["tracks"]) == 10 and len({t["id"] for t in roam_all["tracks"]}) == 10, len(roam_all["tracks"]))

    admin.api("DELETE", f"/api/tracks/{t_flac['id']}/favorite", expect=204)
    check("favorite removed", admin.api("GET", "/api/me/favorites/ids")["ids"] == [], "not empty")
    admin.api("PUT", f"/api/tracks/{t_flac['id']}/favorite", expect=204)  # keep one for later checks

    # ------------------------------------------------------------ SSD hot cache
    section("SSD hot cache & prefetch")
    st_hot = wait_hot_files(admin, 6, timeout=20)
    check("played native tracks are copied to the SSD hot cache", st_hot["files"] >= 6 and st_hot["used_bytes"] > 0, st_hot)
    check("hot cache enabled by default with 2048 MB limit", st_hot["enabled"] is True and st_hot["limit_bytes"] == 2048 * 1024 * 1024, st_hot)
    check("transcode cache accounted separately on SSD", st_hot["transcode_files"] >= 3 and st_hot["transcode_used_bytes"] > 0, st_hot)
    if args.data_dir:
        hdir = os.path.join(args.data_dir, "hotcache")
        hfiles = sorted(os.listdir(hdir)) if os.path.isdir(hdir) else []
        check("hot cache files live in data dir (SSD) with no partial files", len(hfiles) >= 6 and not any(f.endswith(".part") for f in hfiles), hfiles)
        mp3_hot = [f for f in hfiles if f.startswith(f"{t_mp3['id']}-") and f.endswith(".mp3")]
        check("hot cache entry keyed by track id/mtime/size with exact size", len(mp3_hot) == 1 and os.path.getsize(os.path.join(hdir, mp3_hot[0])) == t_mp3["file_size"], mp3_hot)
    st, h, body = fetch_stream(t_mp3, {"Range": "bytes=0-1023"})
    check("hot-cached track still supports Range playback", st == 206 and len(body) == 1024, (st, len(body)))
    st, h, body = fetch_stream(t_mp3)
    check("hot-cached track full body matches original size", st == 200 and len(body) == t_mp3["file_size"], (st, len(body)))

    pf = admin.api("POST", "/api/cache/prefetch", body={"scope": "favorites"})
    check("prefetch favorites accepted", pf["queued"] == 1 and pf["total"] == 1, pf)
    st_pf = wait_prefetch(admin)
    check("prefetch favorites finished on SSD", st_pf["prefetch"]["total"] == 1 and st_pf["prefetch"]["done"] == 1 and st_pf["prefetch"]["failed"] == 0, st_pf["prefetch"])
    st, _, _ = admin.request("POST", "/api/cache/prefetch", body={"scope": "nope"})
    check("prefetch rejects unknown scope -> 400", st == 400, f"status={st}")
    st, _, _ = admin.request("POST", "/api/cache/prefetch", body={})
    check("prefetch without scope or ids -> 400", st == 400, f"status={st}")
    pf2 = admin.api("POST", "/api/cache/prefetch", body={"track_ids": [t_wma["id"], t_alac["id"]]})
    check("prefetch by track_ids accepted", pf2["queued"] == 2, pf2)
    st_pf2 = wait_prefetch(admin)
    check("prefetch of transcode formats finished", st_pf2["prefetch"]["done"] == 2 and st_pf2["prefetch"]["failed"] == 0, st_pf2["prefetch"])
    st, _, _ = admin.request("PUT", "/api/settings/cache", body={"enabled": True, "limit_mb": 16})
    check("cache limit below 64 MB rejected -> 400", st == 400, f"status={st}")
    c1 = admin.api("PUT", "/api/settings/cache", body={"enabled": False, "limit_mb": 512})
    check("disabling hot cache clears hot files but keeps transcode cache", c1["enabled"] is False and c1["files"] == 0 and c1["used_bytes"] == 0 and c1["transcode_files"] >= 3, c1)
    st, _, _ = admin.request("POST", "/api/cache/prefetch", body={"scope": "favorites"})
    check("prefetch while disabled -> 409", st == 409, f"status={st}")
    c2 = admin.api("PUT", "/api/settings/cache", body={"enabled": True, "limit_mb": 128})
    check("re-enabling with a 128 MB limit", c2["enabled"] is True and c2["limit_bytes"] == 128 * 1024 * 1024 and c2["files"] == 0, c2)
    fetch_stream(t_mp3)
    st_hot2 = wait_hot_files(admin, 1, timeout=10)
    check("playing after re-enable fills the hot cache again", st_hot2["files"] >= 1 and st_hot2["used_bytes"] == t_mp3["file_size"], st_hot2)
    c3 = admin.api("PUT", "/api/settings/cache", body={"limit_mb": 2048})
    check("raising the limit keeps the enabled state", c3["enabled"] is True and c3["limit_bytes"] == 2048 * 1024 * 1024, c3)

    # -------------------------------------------------------------- members
    section("Family members & permissions")
    created = admin.api("POST", "/api/users", body={"username": "lina", "password": "Lina-Password-2026!", "display_name": "莉娜", "role": "member"}, expect=201)
    member_id = created["user"]["id"]
    st, _, _ = admin.request("POST", "/api/users", body={"username": "lina", "password": "Lina-Password-2026!"})
    check("duplicate username -> 409", st == 409, f"status={st}")
    users = admin.api("GET", "/api/users")["users"]
    check("user list has 2 members and no secrets", len(users) == 2 and all("password" not in u and "password_hash" not in u for u in users), users)

    lina = Client(args.base)
    login = lina.api("POST", "/api/auth/login", body={"username": "lina", "password": "Lina-Password-2026!"})
    check("member login works", login["user"]["role"] == "member" and login["user"]["display_name"] == "莉娜", login)
    check("member cannot scan -> 403", lina.request("POST", "/api/scan", body={})[0] == 403)
    check("member cannot list users -> 403", lina.request("GET", "/api/users")[0] == 403)
    check("member cannot create users -> 403", lina.request("POST", "/api/users", body={"username": "x1", "password": "Whatever-Password-1!"})[0] == 403)
    check("member cannot read library settings -> 403", lina.request("GET", "/api/settings/library")[0] == 403)
    check("member cannot change library roots -> 403", lina.request("PUT", "/api/settings/library", body={"roots": [{"path": "/music2"}]})[0] == 403)
    check("member cannot change cache settings -> 403", lina.request("PUT", "/api/settings/cache", body={"enabled": False})[0] == 403)
    check("member can read cache status -> 200", lina.request("GET", "/api/cache/status")[0] == 200)
    st, _, _ = lina.request("POST", "/api/cache/prefetch", body={"scope": "all"})
    check("member cannot prefetch the whole library -> 403", st == 403, f"status={st}")

    lina_home = lina.api("GET", "/api/home")
    check("member favorites are isolated", lina_home["favorites"] == [] and lina.api("GET", "/api/me/favorites/ids")["ids"] == [], lina_home["favorites"])
    lina.api("PUT", f"/api/tracks/{t_mp3['id']}/favorite", expect=204)
    check("member favorite does not leak to admin", admin.api("GET", "/api/me/favorites/ids")["ids"] == [t_flac["id"]] and lina.api("GET", "/api/me/favorites/ids")["ids"] == [t_mp3["id"]])
    lina_cat = lina.api("POST", "/api/me/favorite-categories", body={"name": "深夜循环"}, expect=201)["category"]
    check("same category name allowed for different users", lina_cat["name"] == "深夜循环", lina_cat)
    check("member category does not leak to admin", [c["id"] for c in admin.api("GET", "/api/me/favorite-categories")["categories"]] == [0, cat1["id"]], admin.api("GET", "/api/me/favorite-categories")["categories"])
    check("every member has their own default category", [c["name"] for c in lina.api("GET", "/api/me/favorite-categories")["categories"]] == ["默认收藏夹", "深夜循环"], lina.api("GET", "/api/me/favorite-categories")["categories"])
    st, _, _ = lina.request("PATCH", f"/api/me/favorite-categories/{cat1['id']}", body={"name": "偷改"})
    check("member cannot rename admin's category -> 404", st == 404, f"status={st}")
    st, _, _ = lina.request("DELETE", f"/api/me/favorite-categories/{cat1['id']}")
    check("member cannot delete admin's category -> 404", st == 404, f"status={st}")
    st, _, _ = lina.request("PUT", f"/api/me/favorites/track/{t_mp3['id']}/category", body={"category_id": cat1["id"]})
    check("member cannot assign admin's category -> 404", st == 404, f"status={st}")
    st, _, _ = lina.request("PUT", f"/api/me/favorites/album/{albums['Spirited Away']['id']}/category", body={"category_id": lina_cat["id"]})
    check("member cannot categorize an unfavorited album -> 404", st == 404, f"status={st}")
    lina.api("PUT", f"/api/me/favorites/track/{t_mp3['id']}/category", body={"category_id": lina_cat["id"]}, expect=204)
    lina.api("PUT", f"/api/albums/{albums['Spirited Away']['id']}/favorite", expect=204)
    lina.api("PUT", f"/api/folders/{folder_jay}/favorite", expect=204)
    lina_ids = lina.api("GET", "/api/me/favorites/ids")
    admin_ids = admin.api("GET", "/api/me/favorites/ids")
    check("member album/folder favorites stay isolated", lina_ids["album_ids"] == [albums["Spirited Away"]["id"]] and lina_ids["folder_ids"] == [folder_jay] and admin_ids["album_ids"] == [album_fan] and admin_ids["folder_ids"] == [], (lina_ids, admin_ids))
    lina_home2 = lina.api("GET", "/api/home")
    admin_home2 = admin.api("GET", "/api/home")
    check("member favorites show on member home only",
          any(a["id"] == albums["Spirited Away"]["id"] for a in lina_home2["favorite_albums"]) and any(f["id"] == folder_jay for f in lina_home2["favorite_folders"])
          and all(a["id"] != albums["Spirited Away"]["id"] for a in admin_home2["favorite_albums"]) and all(f["id"] != folder_jay for f in admin_home2["favorite_folders"]),
          ([a["title"] for a in lina_home2["favorite_albums"]], [f["name"] for f in admin_home2["favorite_folders"]]))

    lina.api("PATCH", "/api/me", body={"display_name": "莉娜 Lina", "bio": "喜欢爵士与原声。", "avatar_hue": 218})
    lina_prof = lina.api("GET", "/api/me/profile")
    check("member profile update persisted", lina_prof["user"]["display_name"] == "莉娜 Lina" and lina_prof["user"]["bio"] == "喜欢爵士与原声。" and lina_prof["user"]["avatar_hue"] == 218, lina_prof["user"])
    st, _, _ = lina.request("PATCH", "/api/me", body={"display_name": "x", "bio": "", "avatar_hue": 400})
    check("invalid avatar hue rejected", st == 400, f"status={st}")

    admin.api("DELETE", f"/api/users/{member_id}", expect=204)
    check("deleted member's session is revoked -> 401", lina.request("GET", "/api/home")[0] == 401)
    check("cannot delete own account", admin.request("DELETE", f"/api/users/{created['user']['id']}")[0] in (400, 404))

    # ------------------------------------------------------- password change
    section("Password change & login throttling")
    st, _, _ = admin.request("POST", "/api/auth/change-password", body={"current_password": "wrong-password", "new_password": "Lyra-Admin-2026-New!"})
    check("wrong current password -> 401", st == 401, f"status={st}")
    st, _, _ = admin.request("POST", "/api/auth/change-password", body={"current_password": "Lyra-Admin-2026!", "new_password": "short"})
    check("weak new password -> 400", st == 400, f"status={st}")
    admin.api("POST", "/api/auth/change-password", body={"current_password": "Lyra-Admin-2026!", "new_password": "Lyra-Admin-2026-New!"}, expect=204)
    check("current session survives password change", admin.request("GET", "/api/home")[0] == 200)
    old = Client(args.base)
    check("old password rejected", old.request("POST", "/api/auth/login", body={"username": "admin", "password": "Lyra-Admin-2026!"})[0] == 401)
    new = Client(args.base)
    check("new password accepted", new.request("POST", "/api/auth/login", body={"username": "admin", "password": "Lyra-Admin-2026-New!"})[0] == 200)

    ghost = Client(args.base)
    codes = []
    for _ in range(9):
        codes.append(ghost.request("POST", "/api/auth/login", body={"username": "ghost", "password": "Definitely-Wrong-123"})[0])
    st, h, _ = ghost.request("POST", "/api/auth/login", body={"username": "ghost", "password": "Definitely-Wrong-123"})
    check("login attempts 1-8 -> 401, 9th -> 429", codes[:8] == [401] * 8 and codes[8] == 429, codes)
    check("429 includes Retry-After", st == 429 and int(h.get("retry-after", "0")) > 0, h.get("retry-after"))

    # --------------------------------------------- removal rescan & cleanup
    section("Rescan after deleting a file")
    if args.music_dir:
        victim = os.path.join(args.music_dir, "Loose Tracks", "01 无标签.mp3")
        if os.path.exists(victim):
            os.remove(victim)
        else:
            print(f"        (fixture {victim} already removed)")
        admin.api("POST", "/api/scan", body={}, expect=202)
        fin = wait_scan(admin)
        check("rescan detects removal", fin["phase"] == "done" and fin["removed"] == 1 and fin["updated"] == 9 and fin["total"] == 9, fin)
        tracks_after = admin.api("GET", "/api/tracks?all=1")["tracks"]
        check("track count drops to 9", len(tracks_after) == 9, len(tracks_after))
        s_after = admin.api("GET", "/api/search?q=" + urllib.parse.quote("无标签"))
        check("removed track gone from search", s_after["tracks"] == [], s_after["tracks"])
        albums_after = {a["title"] for a in admin.api("GET", "/api/albums?limit=500")["albums"]}
        genres_after = {g["name"] for g in admin.api("GET", "/api/genres")["genres"]}
        artists_after = {a["name"] for a in admin.api("GET", "/api/artists?limit=500")["artists"]}
        check("empty album removed", "Loose Tracks" not in albums_after, sorted(albums_after))
        check("orphan genre removed", "未分类" not in genres_after, sorted(genres_after))
        check("orphan artist removed", "未知歌手" not in artists_after, sorted(artists_after))
        root_after = admin.api("GET", "/api/folders/root")
        check("folder counts refreshed to 9", root_after["folder"]["total_count"] == 9, root_after["folder"])
        admin.api("POST", "/api/scan", body={}, expect=202)
        fin2 = wait_scan(admin)
        check("rescan after cleanup: added 0, updated 9", fin2["added"] == 0 and fin2["updated"] == 9 and fin2["removed"] == 0, fin2)
    else:
        print("        (skipped: --music-dir not provided)")

    # ------------------------------------------------------- library location
    section("Music library locations (multi-root)")
    ls = admin.api("GET", "/api/settings/library")
    check("default settings: single /music root with 9 tracks",
          len(ls["roots"]) == 1 and ls["roots"][0]["path"] == "/music" and ls["roots"][0]["exists"] is True
          and ls["roots"][0]["tracks"] == 9 and ls["multi"] is False and ls["needs_rescan"] is False, ls)
    cand = {c["path"]: c for c in ls["candidates"]}
    check("candidates list /music (in use) and the mounted /music2",
          "/music" in cand and cand["/music"]["in_use"] is True
          and "/music2" in cand and cand["/music2"]["mounted"] is True and cand["/music2"]["in_use"] is False, sorted(cand))
    check("data directory /data is never offered as a music root candidate", "/data" not in cand, sorted(cand))
    for bad, label in [
        ([], "empty"),
        ([{"path": "music2"}], "relative"),
        ([{"path": "/"}], "root filesystem"),
        ([{"path": "/proc"}], "reserved path"),
        ([{"path": "/data"}], "data directory"),
        ([{"path": "/no/such/dir"}], "missing directory"),
        ([{"path": "/music"}, {"path": "/music/Loose Tracks"}], "nested roots"),
    ]:
        st, _, _ = admin.request("PUT", "/api/settings/library", body={"roots": bad})
        check(f"PUT library roots rejects {label} -> 400", st == 400, f"status={st}")
    check("rejected changes do not alter the active roots", admin.api("GET", "/api/settings/library")["roots"][0]["path"] == "/music")

    ls2 = admin.api("PUT", "/api/settings/library", body={"roots": [{"path": "/music"}, {"path": "/music2", "name": "音乐二"}]})
    check("saving two roots switches to multi mode and flags needs_rescan",
          ls2["multi"] is True and len(ls2["roots"]) == 2 and ls2["roots"][1]["path"] == "/music2"
          and ls2["roots"][1]["prefix"] == "音乐二" and ls2["roots"][1]["tracks"] == 0 and ls2["needs_rescan"] is True, ls2)

    admin.api("POST", "/api/scan", body={}, expect=202)
    st, _, _ = admin.request("PUT", "/api/settings/library", body={"roots": [{"path": "/music"}]})
    check("PUT library roots while a scan is running -> 409", st == 409, f"status={st}")
    fin = wait_scan(admin)
    # Switching single -> multi re-keys the primary root under its folder name, so the 9
    # existing rows are replaced (removed 9, added 11) and /music2 contributes 2 new tracks.
    check("multi-root scan indexes 11 tracks (9 re-keyed + 2 from /music2)",
          fin["phase"] == "done" and fin["total"] == 11 and fin["added"] == 11 and fin["updated"] == 0 and fin["removed"] == 9 and fin["failed"] == 0, fin)
    ls3 = admin.api("GET", "/api/settings/library")
    check("after the scan needs_rescan clears and per-root counts update",
          ls3["needs_rescan"] is False and [r["tracks"] for r in ls3["roots"]] == [9, 2], [(r["path"], r["tracks"]) for r in ls3["roots"]])

    root2 = admin.api("GET", "/api/folders/root")
    child2 = {c["name"]: c for c in root2["children"]}
    check("multi-root: each root becomes a top-level folder",
          root2["folder"]["total_count"] == 11 and set(child2) == {"music", "音乐二"}, (root2["folder"]["total_count"], sorted(child2)))
    music2 = child2["音乐二"]
    check("second-root folder aggregates its 2 tracks and 2 subfolders", music2["total_count"] == 2 and music2["child_count"] == 2, music2)
    m2_detail = admin.api("GET", f"/api/folders/{music2['id']}")
    m2_children = {c["name"]: c for c in m2_detail["children"]}
    check("second-root subfolders discovered with folder cover from cover.jpg",
          set(m2_children) == {"Beyond - 海阔天空", "陈奕迅 - U87"} and m2_children["Beyond - 海阔天空"]["cover_url"].startswith("/api/covers/"), sorted(m2_children))
    m2_tracks = admin.api("GET", f"/api/folders/{music2['id']}/tracks")
    check("second-root recursive listing returns 2 tracks", m2_tracks["total"] == 2, m2_tracks.get("total"))

    all11 = admin.api("GET", "/api/tracks?all=1")["tracks"]
    by_title2 = {t["title"]: t for t in all11}
    check("tracks total 11 after multi-root scan", len(all11) == 11, len(all11))
    t_hk = by_title2.get("海阔天空")
    check("second-root track metadata parsed", t_hk is not None and t_hk["artist"] == "Beyond" and t_hk["album"] == "海阔天空" and t_hk["genre"] == "摇滚", t_hk)
    if t_hk:
        check("second-root track path is namespaced under its root",
              t_hk["file_path"] == "音乐二/Beyond - 海阔天空/01 海阔天空.flac" and t_hk["folder_path"] == "音乐二/Beyond - 海阔天空", (t_hk["file_path"], t_hk["folder_path"]))
        d_hk = admin.api("GET", f"/api/tracks/{t_hk['id']}")
        check("absolute path of second-root track points at /music2", d_hk["absolute_path"] == "/music2/Beyond - 海阔天空/01 海阔天空.flac", d_hk["absolute_path"])
        st, h, body = admin.request("GET", f"/api/tracks/{t_hk['id']}/stream", headers={"Range": "bytes=0-1023"})
        check("second-root track streams with Range", st == 206 and len(body) == 1024 and h.get("content-type") == "audio/flac", (st, h.get("content-type"), len(body)))
        st, h, body = admin.request("GET", f"/api/tracks/{t_hk['id']}/stream")
        check("second-root track full body is the original FLAC", st == 200 and body[:4] == b"fLaC" and len(body) == t_hk["file_size"], (st, body[:4], len(body)))
    s_hk = admin.api("GET", "/api/search?q=" + urllib.parse.quote("浮夸"))
    check("search reaches the second root", any(t["title"] == "浮夸" and t["artist"] == "陈奕迅" for t in s_hk["tracks"]), [t["title"] for t in s_hk["tracks"]])
    root_tracks2 = admin.api("GET", f"/api/folders/{root2['folder']['id']}/tracks")
    check("playing the library root covers both roots (11 tracks)", root_tracks2["total"] == 11, root_tracks2.get("total"))

    ls4 = admin.api("PUT", "/api/settings/library", body={"roots": [{"path": "/music"}]})
    check("reverting to a single root flags needs_rescan", ls4["multi"] is False and len(ls4["roots"]) == 1 and ls4["needs_rescan"] is True, ls4)
    admin.api("POST", "/api/scan", body={}, expect=202)
    fin3 = wait_scan(admin)
    # Back to a single root: the namespace prefix is dropped again, so the 11 rows are
    # replaced by the 9 primary-root tracks.
    check("single-root rescan removes the 2 extra tracks",
          fin3["phase"] == "done" and fin3["total"] == 9 and fin3["removed"] == 11 and fin3["added"] == 9 and fin3["updated"] == 0, fin3)
    root3 = admin.api("GET", "/api/folders/root")
    check("root returns to the 3 original folders",
          set(c["name"] for c in root3["children"]) == {"周杰伦 - 范特西", "久石让 - 原声精选", "Loose Tracks"} and root3["folder"]["total_count"] == 9,
          [c["name"] for c in root3["children"]])
    s_gone = admin.api("GET", "/api/search?q=" + urllib.parse.quote("海阔天空"))
    check("tracks from the removed root are gone", s_gone["tracks"] == [], [t["title"] for t in s_gone["tracks"]])
    ls5 = admin.api("GET", "/api/settings/library")
    check("needs_rescan cleared and /music2 is no longer in use", ls5["needs_rescan"] is False and {c["path"]: c["in_use"] for c in ls5["candidates"]}.get("/music2") is False, ls5["needs_rescan"])
    back = {t["title"]: t for t in admin.api("GET", "/api/tracks?all=1")["tracks"]}
    if "简单爱" in back:
        d_back = admin.api("GET", f"/api/tracks/{back['简单爱']['id']}")
        check("primary-root absolute path restored to /music/...", d_back["absolute_path"] == "/music/周杰伦 - 范特西/02 简单爱.flac", d_back["absolute_path"])

    # ------------------------------------------------------------ static SPA
    section("SPA delivery")
    st, h, body = anon.request("GET", "/")
    html = body.decode("utf-8", "ignore")
    check("GET / serves the SPA shell", st == 200 and "text/html" in h.get("content-type", "") and '<div id="root">' in html and "Lyra" in html, (st, h.get("content-type")))
    check("index.html is not cached hard", h.get("cache-control") == "no-cache", h.get("cache-control"))
    m = re.search(r"/assets/[A-Za-z0-9_.-]+\.js", html)
    check("hashed JS bundle referenced", m is not None, html[:200])
    if m:
        st, h, body = anon.request("GET", m.group(0))
        check("hashed asset served with immutable cache", st == 200 and "immutable" in h.get("cache-control", "") and "javascript" in h.get("content-type", ""), (st, h.get("cache-control"), h.get("content-type")))
    st, h, body = anon.request("GET", "/theme-init.js")
    check("theme-init.js served", st == 200 and "javascript" in h.get("content-type", ""), (st, h.get("content-type")))
    st, h, body = anon.request("GET", "/albums/123")
    check("deep link falls back to index.html", st == 200 and "text/html" in h.get("content-type", "") and '<div id="root">' in body.decode("utf-8", "ignore"), (st, h.get("content-type")))
    st, h, body = anon.request("GET", "/api/does-not-exist")
    check("unknown API path -> 404 JSON", st == 404 and "application/json" in h.get("content-type", ""), (st, h.get("content-type")))
    st, _, _ = anon.request("PUT", f"/api/tracks/{t_mp3['id']}/favorite", body={}, csrf=False)
    check("state-changing call without CSRF header -> 403", st == 403, f"status={st}")

    # --------------------------------------------------------------- logout
    section("Logout")
    admin.api("POST", "/api/auth/logout", body={}, expect=204)
    check("session invalid after logout -> 401", admin.request("GET", "/api/home")[0] == 401)
    status = admin.api("GET", "/api/auth/status")
    check("auth status reports logged out", status["authenticated"] is False and status["setup_required"] is False, status)

    # -------------------------------------------------------------- summary
    print(f"\n===== {PASSED} passed, {len(FAILED)} failed =====")
    if FAILED:
        for f in FAILED:
            print(f"  FAILED: {f}")
        sys.exit(1)


if __name__ == "__main__":
    main()
