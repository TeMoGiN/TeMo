#!/usr/bin/env python3
"""Generate the source table behind «فيديوهات مشابهة».

The list is not written by hand. It is read out of the download engine the app
ships: every extractor class the engine carries, which of them advertise a
search, and a live probe of each of those searches so the table records what
actually answers today rather than what the engine claims it can do.

Run from the repository root, with the same engine version the app bundles:

    python3 tools/gen_similar_sources.py

Writes app/src/main/assets/similar_sources.json.
"""
import json
import subprocess
import sys
import time
import urllib.parse
import urllib.request

QUERY = "NASA Artemis launch"
PROBE_ROWS = 5
TIMEOUT_SEC = 25

# Extractor keys whose searches are audio rather than video, by the engine's own
# naming: SoundCloud is music, PRX is spoken-word radio.
MUSIC_KEYS = {"SoundcloudSearch"}
AUDIO_KEYS = {"PRXSeriesSearch", "PRXStoriesSearch"}

# Adult sites the engine ships extractors for. This is the one predicate in the
# file that is a judgement rather than a reading of the engine, so it is kept in
# one place and its result is written into the generated table.
ADULT_MARKERS = (
    "pornhub", "xvideos", "xnxx", "redtube", "youporn", "xhamster", "spankbang",
    "eporner", "tnaflix", "beeg", "brazzers", "tube8", "porntrex", "hclips",
    "txxx", "drtuber", "sunporno", "motherless", "empflix", "sexu", "hotmovs",
    "onlyfans", "manyvids", "chaturbate", "noodlemagazine", "pornflip", "porntop",
    "porntube", "pornerbros", "pornovoisines", "pornoxo", "pornotube", "pornbox",
    "lovehomeporn", "hellporno", "nubilesporn", "zenporn", "alphaporno",
)

HTTP_SOURCES = [
    {
        "id": "deezer", "label": "Deezer", "category": "MUSIC", "kind": "http",
        "playable": True,
        "probe": "https://api.deezer.com/search?q={q}&limit=5",
        "count_path": ("data",),
    },
    {
        "id": "itunes", "label": "iTunes", "category": "MUSIC", "kind": "http",
        "playable": True,
        "probe": "https://itunes.apple.com/search?term={q}&media=music&limit=5",
        "count_path": ("results",),
    },
    {
        "id": "imdb", "label": "IMDb", "category": "FILM", "kind": "http",
        "playable": False,
        "probe": "https://v3.sg.media-imdb.com/suggestion/x/{q}.json",
        "count_path": ("d",),
    },
    {
        "id": "dailymotion", "label": "Dailymotion", "category": "VIDEO", "kind": "http",
        "playable": True,
        "probe": "https://api.dailymotion.com/videos?search={q}&fields=id,title,url,duration,thumbnail_120_url&limit=5",
        "count_path": ("list",),
    },
    {
        "id": "archive", "label": "Internet Archive", "category": "VIDEO", "kind": "http",
        "playable": True,
        "probe": "https://archive.org/advancedsearch.php?q={q}+AND+mediatype:movies"
                 "&fl%5B%5D=identifier&fl%5B%5D=title&rows=5&output=json",
        "count_path": ("response", "docs"),
    },
    {
        "id": "peertube", "label": "PeerTube", "category": "VIDEO", "kind": "http",
        "playable": True,
        "probe": "https://sepiasearch.org/api/v1/search/videos?search={q}&count=5",
        "count_path": ("data",),
    },
    {
        # Eporner's own public API, no key, and its titles carry the performer.
        "id": "eporner", "label": "Eporner", "category": "ADULT", "kind": "http",
        "playable": True,
        "probe": "https://www.eporner.com/api/v2/video/search/?query={q}&per_page=5"
                 "&page=1&thumbsize=medium&order=latest&format=json",
        "count_path": ("videos",),
    },
    {
        # The TXXX network's own JSON, the same call its pages make: one endpoint
        # serves every host in the family, so another host is a row, not code.
        "id": "txxx", "label": "TXXX", "category": "ADULT", "kind": "http",
        "playable": True,
        "probe": "https://txxx.com/api/videos2.php?params=86400/str/relevance/5"
                 "/search..1.all..&s={q}",
        "count_path": ("videos",),
    },
    {
        "id": "hclips", "label": "HClips", "category": "ADULT", "kind": "http",
        "playable": True,
        "probe": "https://hclips.com/api/videos2.php?params=86400/str/relevance/5"
                 "/search..1.all..&s={q}",
        "count_path": ("videos",),
    },
    {
        "id": "pornhub", "label": "PornHub", "category": "ADULT", "kind": "http",
        "playable": True,
        "probe": "https://www.pornhub.com/webmasters/search?search={q}&thumbsize=medium",
        "count_path": ("videos",),
    },
    {
        "id": "redtube", "label": "RedTube", "category": "ADULT", "kind": "http",
        "playable": True,
        "probe": "https://api.redtube.com/?data=redtube.Videos.searchVideos&output=json&search={q}",
        "count_path": ("videos",),
    },
    {
        "id": "odysee", "label": "Odysee", "category": "VIDEO", "kind": "http",
        "playable": True,
        "probe": "https://api.na-backend.odysee.com/api/v1/proxy?m=claim_search",
        "count_path": ("result", "items"),
        "post": {"jsonrpc": "2.0", "method": "claim_search",
                 "params": {"text": "{q}", "page": 1, "page_size": 5,
                            "claim_type": ["stream"], "stream_types": ["video"]}},
    },
]


def engine_classes():
    import yt_dlp  # noqa: F401  (imported for its version)
    from yt_dlp.extractor import gen_extractor_classes
    return yt_dlp.version.__version__, list(gen_extractor_classes())


def probe_search(prefix):
    """Run the engine's own search and record what came back."""
    url = "%s%d:%s" % (prefix, PROBE_ROWS, QUERY)
    cmd = [sys.executable, "-m", "yt_dlp", "--flat-playlist", "--dump-json",
           "--skip-download", "--no-warnings", url]
    started = time.time()
    try:
        done = subprocess.run(cmd, capture_output=True, text=True, timeout=TIMEOUT_SEC)
    except subprocess.TimeoutExpired:
        return 0, "timed out after %ds" % TIMEOUT_SEC, TIMEOUT_SEC
    rows = sum(1 for line in done.stdout.splitlines() if line.strip().startswith("{"))
    error = ""
    if rows == 0:
        lines = [l.strip() for l in done.stderr.splitlines() if l.strip()]
        lines = [l for l in lines if not l.startswith("WARNING") and "Deprecated" not in l]
        error = lines[-1][:200] if lines else "no rows, no message"
    return rows, error, round(time.time() - started, 1)


def probe_http(source):
    """A JSON endpoint is reachable when it answers 200 with JSON, not when it happens
    to return rows for this particular query: a music catalogue can honestly have
    nothing for a rocket launch and still be a source that works."""
    url = source["probe"].format(q=urllib.parse.quote(QUERY))
    try:
        payload = None
        if source.get("post"):
            payload = json.dumps(source["post"]).replace("{q}", QUERY).encode()
        req = urllib.request.Request(url, data=payload, headers={
            "User-Agent": "Mozilla/5.0 (Linux; Android 16) Temo/1.1",
            "Accept": "application/json",
            "Content-Type": "application/json",
        })
        with urllib.request.urlopen(req, timeout=15) as resp:
            if resp.getcode() != 200:
                return False, 0, "http %d" % resp.getcode()
            data = json.load(resp)
        node = data
        for key in source["count_path"]:
            node = (node or {}).get(key) or []
        return True, len(node), ""
    except Exception as exc:  # noqa: BLE001 - the reason is the record
        return False, 0, str(exc)[:200]


def category_for(ie_key):
    if ie_key in MUSIC_KEYS:
        return "MUSIC"
    if ie_key in AUDIO_KEYS:
        return "AUDIO"
    return "VIDEO"


def main():
    version, classes = engine_classes()
    searchable = []
    for cls in classes:
        prefix = getattr(cls, "_SEARCH_KEY", None)
        if not prefix:
            continue
        ie_key = cls.ie_key()
        rows, error, seconds = probe_search(prefix)
        searchable.append({
            "id": "%s-search" % ie_key.lower(),
            "label": getattr(cls, "IE_NAME", ie_key).replace("Search", "").strip() or ie_key,
            "category": category_for(ie_key),
            "kind": "engine",
            "prefix": prefix,
            "ie_key": ie_key,
            "searchable": True,
            "playable": True,
            "reachable": rows > 0,
            "probe_rows": rows,
            "probe_error": error,
            "probe_seconds": seconds,
        })
        print("engine %-12s rows=%d %s" % (prefix, rows, error[:60]))

    http_ids = {source["id"] for source in HTTP_SOURCES}
    adult = []
    for cls in classes:
        ie_key = cls.ie_key()
        if ie_key.lower() in http_ids:
            # An http source with this id already answers a search; the extractor
            # row would only repeat it, with no way to search.
            continue
        valid = getattr(cls, "_VALID_URL", "") or ""
        if isinstance(valid, (list, tuple)):
            valid = " ".join(str(v) for v in valid)
        # The site's own name only. Matching the URL as well put innocent sites in the
        # adult branch - any extractor whose test link happened to contain a marker -
        # and the generic markers matched names like AdultSwim. A row is adult when the
        # engine's name for it says so.
        name = ie_key.lower()
        if any(marker in name for marker in ADULT_MARKERS):
            adult.append({
                "id": ie_key.lower(),
                "label": getattr(cls, "IE_NAME", ie_key),
                "ie_key": ie_key,
                "category": "ADULT",
                "kind": "engine",
                "prefix": getattr(cls, "_SEARCH_KEY", None),
                "searchable": bool(getattr(cls, "_SEARCH_KEY", None)),
                "playable": True,
                "reachable": bool(getattr(cls, "_SEARCH_KEY", None)),
                "probe_rows": 0,
                "probe_error": "" if getattr(cls, "_SEARCH_KEY", None)
                else "no search in the engine: only a link can be resolved",
                "probe_seconds": 0,
            })

    http = []
    for source in HTTP_SOURCES:
        answered, rows, error = probe_http(source)
        row = {k: source[k] for k in ("id", "label", "category", "kind", "playable")}
        row.update({
            "searchable": True,
            "reachable": answered,
            "probe_rows": rows,
            "probe_error": error,
            "probe_seconds": 0,
            "prefix": None,
            "ie_key": None,
        })
        http.append(row)
        print("http   %-12s rows=%d %s" % (source["id"], rows, error[:60]))

    table = {
        "engine_version": version,
        "generated_at": time.strftime("%Y-%m-%dT%H:%M:%S"),
        "probe_query": QUERY,
        "extractor_count": len(classes),
        "searchable_count": len(searchable),
        "adult_extractor_count": len(adult),
        "sources": searchable + http + adult,
    }
    path = "app/src/main/assets/similar_sources.json"
    with open(path, "w") as out:
        json.dump(table, out, ensure_ascii=False, indent=1)
    print("wrote %s: %d extractors, %d with a search, %d adult, %d http" % (
        path, len(classes), len(searchable), len(adult), len(http)))


main()
