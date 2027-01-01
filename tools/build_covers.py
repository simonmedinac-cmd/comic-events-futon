#!/usr/bin/env python3
"""Build covers.json ({event id: cover URL}) from the fan wikis, one real issue cover per event.

Usage: python3 tools/build_covers.py
"""
import json
import re
import time
import urllib.parse
import urllib.request
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ASSETS = Path(__file__).resolve().parent.parent / "app/src/main/assets"
MAIN = 1
CANDIDATES = 4  # issues tried per event, in order
BATCH = 50  # MediaWiki limit of titles per query


def candidates(event):
    """Prefer the series the event is named after, then any main-story issue, then the rest."""
    linked = [e for e in event["o"] if len(e) > 4 and e[4]]
    linked.sort(key=lambda e: (e[0] != MAIN or e[1].lower() not in event["n"].lower(), e[0] != MAIN))
    titles = [e[5] if len(e) > 5 else f"{e[1]} Vol {e[2] or 1} {e[3] or 1}" for e in linked]
    return list(dict.fromkeys(titles))[:CANDIDATES]


def query(wiki, titles):
    params = urllib.parse.urlencode({
        "action": "query", "format": "json", "redirects": 1,
        "prop": "pageimages", "piprop": "thumbnail", "pithumbsize": 600, "pilimit": BATCH,
        "titles": "|".join(titles),
    })
    request = urllib.request.Request(
        f"https://{wiki}.fandom.com/api.php?{params}", headers={"User-Agent": "comic-events-futon/1.0"})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                data = json.load(response)["query"]
            break
        except (OSError, KeyError) as error:
            if attempt == 2 or "403" in str(error) or "404" in str(error):
                print(f"{wiki}: {error}")
                return wiki, {}
            time.sleep(2)
    images = {p["title"]: p["thumbnail"]["source"] for p in data["pages"].values() if "thumbnail" in p}
    renames = {r["from"]: r["to"] for key in ("normalized", "redirects") for r in data.get(key, [])}
    found = {}
    for title in titles:
        final = renames.get(title, title)
        final = renames.get(final, final)
        if final in images:
            found[title] = images[final]
    return wiki, found


def main():
    events = json.loads((ASSETS / "events.json").read_text("utf-8"))
    wanted = {e["id"]: (e.get("wk") or e["p"].lower(), candidates(e)) for e in events}
    per_wiki = defaultdict(dict)
    for wiki, titles in wanted.values():
        if re.fullmatch(r"[a-z0-9-]+", wiki):  # publishers such as "dark horse" have no wiki
            per_wiki[wiki].update(dict.fromkeys(titles))
    jobs = [(w, list(t)[i:i + BATCH]) for w, t in per_wiki.items() for i in range(0, len(t), BATCH)]
    images = defaultdict(dict)
    with ThreadPoolExecutor(4) as pool:
        for wiki, found in pool.map(lambda job: query(*job), jobs):
            images[wiki].update(found)

    path = ASSETS / "covers.json"
    covers = json.loads(path.read_text("utf-8")) if path.exists() else {}
    for event_id, (wiki, titles) in wanted.items():
        url = next((images[wiki][t] for t in titles if t in images[wiki]), None)
        if url:
            covers[str(event_id)] = url
    path.write_text(json.dumps(covers, separators=(",", ":"), sort_keys=True) + "\n", "utf-8")
    missing = [e["n"] for e in events if str(e["id"]) not in covers]
    print(f"{len(events) - len(missing)} of {len(events)} events have a cover. Missing: {missing[:10]}")


if __name__ == "__main__":
    main()
