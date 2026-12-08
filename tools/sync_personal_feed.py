#!/usr/bin/env python3
"""Sync IMDb watchlist to TMDB v4 list and build docs/data/personal-feed.json for FreshAir-TV."""

from __future__ import annotations

import csv
import datetime as dt
import io
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT_FILE = ROOT / "docs" / "data" / "personal-feed.json"
USER_AGENT = "FreshAirTV-FeedBot/1.0 (https://github.com/santoshgs/FreshAir-TV)"

DEFAULT_REGIONS = ["CA", "US", "GB", "IN", "AU", "DE", "FR", "JP"]
DEFAULT_YT_CHANNELS = [
    "UCsBjURrPoezykLs9EqgamOA",  # Fireship
    "UCHnyfMqiRRG1u-2MsSQLbXA",  # Veritasium
    "UCBJycsmduvYEL83R_U4JriQ",  # MKBHD
]
DEFAULT_MEME_SUBS = ["memes", "ProgrammerHumor", "movies"]


def http_get(url: str, headers: dict[str, str] | None = None, timeout: int = 15) -> bytes:
    req_headers = {"User-Agent": USER_AGENT, "Accept": "*/*"}
    if headers:
        req_headers.update(headers)
    req = urllib.request.Request(url, headers=req_headers)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def http_json(url: str, headers: dict[str, str] | None = None, method: str = "GET", body: dict | None = None) -> dict:
    req_headers = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    if headers:
        req_headers.update(headers)
    data = None
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        req_headers["Content-Type"] = "application/json;charset=utf-8"
    req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def parse_imdb_ids_from_csv(raw_csv: str) -> list[str]:
    ids: list[str] = []
    seen: set[str] = set()
    reader = csv.DictReader(io.StringIO(raw_csv))
    for row in reader:
        val = (row.get("Const") or row.get("const") or row.get("IMDb ID") or "").strip()
        if re.fullmatch(r"tt\d+", val) and val not in seen:
            seen.add(val)
            ids.append(val)
    if not ids:
        for match in re.findall(r"\btt\d{6,10}\b", raw_csv):
            if match not in seen:
                seen.add(match)
                ids.append(match)
    return ids


def load_imdb_ids(list_id: str, csv_input: str) -> list[str]:
    val = csv_input.strip()
    if val:
        if "\n" not in val and "\r" not in val and "\t" not in val and len(val) < 256:
            p = Path(val)
            raw = p.read_text(encoding="utf-8", errors="ignore") if p.is_file() else val
        else:
            raw = val
        return parse_imdb_ids_from_csv(raw)
    if not list_id.strip():
        return []
    lid = list_id.strip()
    for url in (
        f"https://www.imdb.com/list/{lid}/export",
        f"https://www.imdb.com/list/{lid}/",
        f"https://www.imdb.com/user/{lid}/watchlist",
    ):
        try:
            raw = http_get(url).decode("utf-8", errors="ignore")
            ids = parse_imdb_ids_from_csv(raw) if "Const" in raw else []
            if not ids:
                seen: set[str] = set()
                for m in re.findall(r"/title/(tt\d{6,10})", raw):
                    if m not in seen:
                        seen.add(m)
                        ids.append(m)
            if ids:
                return ids
        except Exception as exc:
            print(f"[imdb] fetch failed for {url}: {exc}", file=sys.stderr)
    return []


def clean_tmdb_list_id(raw: str) -> str:
    m = re.search(r"(\d+)", raw or "")
    return m.group(1) if m else ""


def is_v3_api_key(token: str) -> bool:
    t = token.strip()
    return bool(t) and "." not in t and len(t) <= 40


def tmdb_get(path: str, token: str) -> dict:
    t = token.strip()
    if is_v3_api_key(t):
        sep = "&" if "?" in path else "?"
        return http_json(f"https://api.themoviedb.org{path}{sep}api_key={urllib.parse.quote(t)}")
    return http_json(f"https://api.themoviedb.org{path}", headers={"Authorization": f"Bearer {t}"})


def tmdb_headers(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token.strip()}"}


def sync_imdb_to_tmdb(token: str, list_id: str, imdb_ids: list[str], watched_ids: set[str]) -> list[dict]:
    if not token or not imdb_ids:
        return []
    unwatched = [i for i in imdb_ids if i not in watched_ids]
    if not unwatched:
        return []

    existing: set[tuple[str, int]] = set()
    if list_id and not is_v3_api_key(token):
        page = 1
        while True:
            try:
                res = tmdb_get(f"/4/list/{list_id}?page={page}", token)
                for item in res.get("results", []):
                    mtype = item.get("media_type") or ("movie" if item.get("title") else "tv")
                    mid = item.get("id")
                    if mid:
                        existing.add((mtype, int(mid)))
                if page >= int(res.get("total_pages", 1)):
                    break
                page += 1
            except Exception as exc:
                print(f"[tmdb] read list page {page} failed: {exc}", file=sys.stderr)
                break

    resolved_unwatched: list[dict] = []
    to_add: list[dict] = []
    for imdb_id in unwatched:
        try:
            found = tmdb_get(f"/3/find/{imdb_id}?external_source=imdb_id", token)
            movie_res = found.get("movie_results") or []
            tv_res = found.get("tv_results") or []
            if movie_res:
                raw = dict(movie_res[0])
                raw["media_type"] = "movie"
                resolved_unwatched.append(raw)
                mid = int(raw["id"])
                if ("movie", mid) not in existing:
                    to_add.append({"media_type": "movie", "media_id": mid})
                    existing.add(("movie", mid))
            elif tv_res:
                raw = dict(tv_res[0])
                raw["media_type"] = "tv"
                resolved_unwatched.append(raw)
                tid = int(raw["id"])
                if ("tv", tid) not in existing:
                    to_add.append({"media_type": "tv", "media_id": tid})
                    existing.add(("tv", tid))
        except Exception as exc:
            print(f"[tmdb] find {imdb_id} failed: {exc}", file=sys.stderr)

    if to_add and list_id and not is_v3_api_key(token):
        synced = 0
        for i in range(0, len(to_add), 50):
            batch = to_add[i : i + 50]
            try:
                http_json(
                    f"https://api.themoviedb.org/4/list/{list_id}/items",
                    headers=tmdb_headers(token),
                    method="POST",
                    body={"items": batch},
                )
                synced += len(batch)
            except Exception as exc:
                print(f"[tmdb] write to list {list_id} skipped (read-only token?): {exc}", file=sys.stderr)
                break
        if synced:
            print(f"[tmdb] synced {synced} unwatched items to list {list_id}")

    return resolved_unwatched


def fetch_details(token: str, media_type: str, tmdb_id: int) -> tuple[str, str, list[dict]]:
    runtime_str = ""
    genres_str = ""
    cast_list: list[dict] = []
    try:
        res = tmdb_get(f"/3/{media_type}/{tmdb_id}?append_to_response=credits", token)
        mins = res.get("runtime")
        if not mins and isinstance(res.get("episode_run_time"), list) and res["episode_run_time"]:
            mins = res["episode_run_time"][0]
        if mins and int(mins) > 0:
            m = int(mins)
            h, rem = divmod(m, 60)
            runtime_str = f"{h}h {rem}m" if h > 0 else f"{rem}m"
        genres = [g.get("name", "").strip() for g in (res.get("genres") or []) if g.get("name")]
        if genres:
            genres_str = ", ".join(genres[:3])
        for c in ((res.get("credits") or {}).get("cast") or [])[:4]:
            name = (c.get("name") or "").strip()
            if not name:
                continue
            prof = c.get("profile_path") or ""
            cast_list.append({
                "name": name,
                "photo": f"https://image.tmdb.org/t/p/w185{prof}" if prof else "",
            })
    except Exception:
        pass
    return runtime_str, genres_str, cast_list


def fetch_providers(
    token: str, media_type: str, tmdb_id: int, regions: list[str]
) -> tuple[dict[str, list[str]], dict[str, list[str]], dict[str, list[str]], dict[str, list[str]]]:
    stream_out: dict[str, list[str]] = {}
    stream_logos: dict[str, list[str]] = {}
    rent_out: dict[str, list[str]] = {}
    rent_logos: dict[str, list[str]] = {}
    try:
        res = tmdb_get(f"/3/{media_type}/{tmdb_id}/watch/providers", token)
        results = res.get("results") or {}
        for region in regions:
            rdata = results.get(region) or {}
            names: list[str] = []
            logos: list[str] = []
            for bucket in ("flatrate", "free", "ads"):
                for p in rdata.get(bucket) or []:
                    pname = (p.get("provider_name") or "").strip()
                    if pname and pname not in names:
                        names.append(pname)
                        lp = p.get("logo_path") or ""
                        logos.append(f"https://image.tmdb.org/t/p/w92{lp}" if lp else "")
            if names:
                stream_out[region] = names[:3]
                if any(logos[:3]):
                    stream_logos[region] = [u for u in logos[:3] if u]
            else:
                rnames: list[str] = []
                rlogos: list[str] = []
                for bucket in ("rent", "buy"):
                    for p in rdata.get(bucket) or []:
                        pname = (p.get("provider_name") or "").strip()
                        if pname and pname not in rnames:
                            rnames.append(pname)
                            lp = p.get("logo_path") or ""
                            rlogos.append(f"https://image.tmdb.org/t/p/w92{lp}" if lp else "")
                if rnames:
                    rent_out[region] = rnames[:3]
                    if any(rlogos[:3]):
                        rent_logos[region] = [u for u in rlogos[:3] if u]
    except Exception:
        pass
    return stream_out, stream_logos, rent_out, rent_logos


def fetch_movies(token: str, list_id: str, regions: list[str], fallback_watchlist: list[dict] | None = None) -> tuple[list[dict], dict]:
    if not token:
        return [], {"watchlistCount": 0, "trendingOverlapCount": 0}
    watchlist_items: list[dict] = []
    trending_items: list[dict] = []

    if list_id:
        try:
            if is_v3_api_key(token):
                res = tmdb_get(f"/3/list/{list_id}", token)
                watchlist_items = res.get("items") or []
            else:
                res = tmdb_get(f"/4/list/{list_id}?page=1", token)
                watchlist_items = res.get("results") or []
        except Exception as exc:
            print(f"[tmdb] watchlist fetch failed: {exc}", file=sys.stderr)

    if fallback_watchlist:
        seen_wl = {((i.get("media_type") or ("movie" if i.get("title") else "tv")), int(i["id"])) for i in watchlist_items if i.get("id")}
        for item in fallback_watchlist:
            key = (item.get("media_type", "movie"), int(item["id"]))
            if key not in seen_wl:
                watchlist_items.append(item)
                seen_wl.add(key)

    try:
        res = tmdb_get("/3/trending/movie/day", token)
        trending_items = res.get("results") or []
    except Exception as exc:
        print(f"[tmdb] trending fetch failed: {exc}", file=sys.stderr)

    trending_keys = {("movie", int(i["id"])) for i in trending_items if i.get("id")}
    watchlist_keys = {
        ((i.get("media_type") or ("movie" if i.get("title") else "tv")), int(i["id"]))
        for i in watchlist_items
        if i.get("id")
    }
    overlap_count = len(trending_keys & watchlist_keys)

    def normalize(raw: dict, from_watchlist: bool) -> dict | None:
        mid = raw.get("id")
        if not mid:
            return None
        mtype = raw.get("media_type") or ("movie" if raw.get("title") else "tv")
        title = (raw.get("title") or raw.get("name") or "").strip()
        if not title:
            return None
        date_str = (raw.get("release_date") or raw.get("first_air_date") or "").strip()
        year = date_str[:4] if len(date_str) >= 4 else ""
        poster = raw.get("poster_path") or ""
        backdrop = raw.get("backdrop_path") or ""
        overview = re.sub(r"\s+", " ", (raw.get("overview") or "").strip())
        if len(overview) > 260:
            overview = overview[:257].rstrip() + "..."
        key = (mtype, int(mid))
        runtime_str, genres_str, cast_list = fetch_details(token, mtype, int(mid))
        stream_prov, stream_logos, rent_prov, rent_logos = fetch_providers(token, mtype, int(mid), regions)
        return {
            "id": int(mid),
            "mediaType": mtype,
            "title": title,
            "year": year,
            "rating": round(float(raw.get("vote_average") or 0.0), 1),
            "runtime": runtime_str,
            "genres": genres_str,
            "overview": overview,
            "poster": f"https://image.tmdb.org/t/p/w342{poster}" if poster else "",
            "backdrop": f"https://image.tmdb.org/t/p/w780{backdrop}" if backdrop else "",
            "onWatchlist": from_watchlist or (key in watchlist_keys),
            "trendingOverlap": key in (trending_keys & watchlist_keys),
            "providers": stream_prov,
            "providerLogos": stream_logos,
            "rentProviders": rent_prov,
            "rentProviderLogos": rent_logos,
            "cast": cast_list,
        }

    # Interleave watchlist + trending picks, deduplicated, max 18 items
    seen: set[tuple[str, int]] = set()
    blended: list[dict] = []
    wi, ti = 0, 0
    while len(blended) < 18 and (wi < len(watchlist_items) or ti < len(trending_items)):
        for source, idx, is_wl in ((watchlist_items, wi, True), (trending_items, ti, False)):
            if len(blended) >= 18:
                break
            if idx < len(source):
                raw = source[idx]
                mtype = raw.get("media_type") or ("movie" if raw.get("title") else "tv")
                mid = int(raw.get("id") or 0)
                if mid and (mtype, mid) not in seen:
                    item = normalize(raw, is_wl)
                    if item:
                        seen.add((mtype, mid))
                        blended.append(item)
        wi += 1
        ti += 1

    return blended, {
        "watchlistCount": len(watchlist_keys),
        "trendingOverlapCount": overlap_count,
    }


def fetch_youtube(channel_ids: list[str]) -> list[dict]:
    ns = {
        "atom": "http://www.w3.org/2005/Atom",
        "yt": "http://www.youtube.com/xml/schemas/2015",
        "media": "http://search.yahoo.com/mrss/",
    }
    videos: list[dict] = []
    for cid in channel_ids[:6]:
        cid = cid.strip()
        if not cid:
            continue
        try:
            raw = http_get(f"https://www.youtube.com/feeds/videos.xml?channel_id={cid}")
            root = ET.fromstring(raw)
            channel_name = (root.findtext("atom:title", default="", namespaces=ns) or "").strip()
            for entry in root.findall("atom:entry", ns)[:3]:
                vid = (entry.findtext("yt:videoId", default="", namespaces=ns) or "").strip()
                title = (entry.findtext("atom:title", default="", namespaces=ns) or "").strip()
                published = (entry.findtext("atom:published", default="", namespaces=ns) or "")[:10]
                if not vid or not title:
                    continue
                videos.append({
                    "videoId": vid,
                    "title": title,
                    "channel": channel_name,
                    "published": published,
                    "thumbnail": f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg",
                    "url": f"https://www.youtube.com/watch?v={vid}",
                })
        except Exception as exc:
            print(f"[youtube] feed {cid} failed: {exc}", file=sys.stderr)
    videos.sort(key=lambda v: v.get("published", ""), reverse=True)
    return videos[:8]


def fetch_memes(subreddits: list[str]) -> list[dict]:
    posts: list[dict] = []
    image_re = re.compile(r"https?://[^\s\"'<>]+\.(?:jpg|jpeg|png|webp)(?:\?[^\s\"'<>]*)?", re.IGNORECASE)
    atom_ns = {"atom": "http://www.w3.org/2005/Atom"}
    for sub in subreddits[:4]:
        sub = sub.strip()
        if not sub:
            continue
        added_from_json = False
        try:
            data = http_json(f"https://www.reddit.com/r/{sub}/top.json?t=day&limit=10")
            for child in (data.get("data") or {}).get("children") or []:
                d = child.get("data") or {}
                if d.get("over_18") or d.get("stickied"):
                    continue
                img = (d.get("url_overridden_by_dest") or d.get("url") or "").strip()
                if not image_re.fullmatch(img):
                    continue
                title = (d.get("title") or "").strip()
                if not title:
                    continue
                posts.append({
                    "title": title[:120],
                    "subreddit": f"r/{sub}",
                    "imageUrl": img,
                    "permalink": f"https://www.reddit.com{d.get('permalink', '')}",
                })
                added_from_json = True
                if len(posts) >= 5:
                    return posts
        except Exception as exc:
            print(f"[memes] json r/{sub} failed: {exc}", file=sys.stderr)

        if not added_from_json:
            try:
                raw = http_get(f"https://www.reddit.com/r/{sub}/top/.rss?t=day")
                root = ET.fromstring(raw)
                for entry in root.findall("atom:entry", atom_ns)[:8]:
                    title = (entry.findtext("atom:title", default="", namespaces=atom_ns) or "").strip()
                    content = entry.findtext("atom:content", default="", namespaces=atom_ns) or ""
                    link_el = entry.find("atom:link", atom_ns)
                    href = link_el.attrib.get("href", "") if link_el is not None else ""
                    m = image_re.search(content)
                    if not m or not title:
                        continue
                    posts.append({
                        "title": title[:120],
                        "subreddit": f"r/{sub}",
                        "imageUrl": m.group(0).replace("&amp;", "&"),
                        "permalink": href,
                    })
                    if len(posts) >= 5:
                        return posts
            except Exception as exc:
                print(f"[memes] rss r/{sub} failed: {exc}", file=sys.stderr)
    return posts[:5]


def main() -> int:
    regions = [r.strip().upper() for r in os.environ.get("WATCH_REGIONS", ",".join(DEFAULT_REGIONS)).split(",") if r.strip()]
    if not regions:
        regions = list(DEFAULT_REGIONS)

    tmdb_token = os.environ.get("TMDB_ACCESS_TOKEN", "").strip()
    tmdb_list_id = clean_tmdb_list_id(os.environ.get("TMDB_LIST_ID", ""))
    imdb_list_id = os.environ.get("IMDB_WATCHLIST_ID", "").strip()
    imdb_csv = os.environ.get("IMDB_WATCHLIST_CSV", "").strip()
    imdb_ratings_csv = os.environ.get("IMDB_RATINGS_CSV", "").strip()
    imdb_user_id = os.environ.get("IMDB_USER_ID", "").strip()

    imdb_ids = load_imdb_ids(imdb_list_id or imdb_user_id, imdb_csv)
    watched_ids: set[str] = set()
    if imdb_ratings_csv:
        watched_ids.update(parse_imdb_ids_from_csv(imdb_ratings_csv))
    for local_watched in (ROOT / "docs" / "data" / "imdb_ratings.csv", ROOT / "docs" / "data" / "imdb_watched_ids.txt"):
        if local_watched.is_file():
            watched_ids.update(parse_imdb_ids_from_csv(local_watched.read_text(encoding="utf-8", errors="ignore")))
    if imdb_user_id:
        for url in (
            f"https://www.imdb.com/user/{imdb_user_id}/ratings/export",
            f"https://www.imdb.com/user/{imdb_user_id}/ratings",
        ):
            try:
                raw = http_get(url).decode("utf-8", errors="ignore")
                ids = parse_imdb_ids_from_csv(raw)
                if ids:
                    watched_ids.update(ids)
                    break
            except Exception as exc:
                print(f"[imdb] ratings fetch failed for {url}: {exc}", file=sys.stderr)
    fallback_wl = sync_imdb_to_tmdb(tmdb_token, tmdb_list_id, imdb_ids, watched_ids)

    movies, stats = fetch_movies(tmdb_token, tmdb_list_id, regions, fallback_wl)
    yt_channels = [c.strip() for c in os.environ.get("YOUTUBE_CHANNEL_IDS", ",".join(DEFAULT_YT_CHANNELS)).split(",") if c.strip()]
    meme_subs = [s.strip() for s in os.environ.get("MEME_SUBREDDITS", ",".join(DEFAULT_MEME_SUBS)).split(",") if s.strip()]

    payload = {
        "updatedAt": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "regions": regions,
        "stats": stats,
        "movies": movies,
        "youtube": fetch_youtube(yt_channels),
        "memes": fetch_memes(meme_subs),
    }

    OUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    OUT_FILE.write_text(json.dumps(payload, separators=(",", ":"), ensure_ascii=False) + "\n", encoding="utf-8")
    size_kb = OUT_FILE.stat().st_size / 1024.0
    print(f"Wrote {OUT_FILE} ({size_kb:.1f} KB)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
