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
CANDIDATES = 6  # issues tried per event, in order
BATCH = 50  # MediaWiki limit of titles per query
IGNORED_WORDS = {"the", "and", "vol"}


def plausible(title, url):
    """Whether the image the wiki picked belongs to the issue asked for. "pageimages" answers with the
    first image of the page, which on a reprint gallery can be another comic altogether, so the file name
    has to carry the most distinctive word of the title. Only the file name counts: the rest of the URL
    names the wiki, and "marveldatabase" would vouch for every Marvel title there is."""
    words = [w for w in re.findall(r"[a-z0-9]+", title.lower()) if len(w) > 3 and w not in IGNORED_WORDS]
    filename = urllib.parse.unquote(url).split("/revision")[0].rsplit("/", 1)[-1].lower()
    return not words or words[0] in filename


def readable(event):
    """Whether any part of the event opens in the app. A cover must not promise a comic it cannot show."""
    return any(len(entry) > 6 and entry[6] for entry in event["o"])


def candidates(event):
    """Issues to take the cover from, best first. The series the event is named after wins whatever its
    type, so "Fire from Heaven" #1 represents its event even when filed as a prelude; then main-story
    issues; and between equals the one the reader can open. Whether the event deserves a cover at all is
    readable()'s call, so an event readable only through its tie-ins still shows its own first issue."""
    linked = [e for e in event["o"] if len(e) > 4 and e[4]]
    linked.sort(key=lambda e: (e[1].lower() not in event["n"].lower(), e[0] != MAIN,
                               not (len(e) > 6 and e[6])))
    # An issue keeps its wiki title only when it differs from the series; otherwise e[5] is empty and the
    # title has to be rebuilt. Reading it blindly asked the wiki for "", which never matched anything.
    titles = [e[5] if len(e) > 5 and e[5] else f"{e[1]} Vol {e[2] or 1} {e[3] or 1}" for e in linked]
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
        if final in images and plausible(title, images[final]):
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
    stored = json.loads(path.read_text("utf-8")) if path.exists() else {}
    # Rebuilt from events.json every run, so covers of events that went away or became unreadable go too.
    # A wiki that could not be reached keeps the cover it had, as long as the event is still readable.
    covers, dropped = {}, []
    for event in events:
        key = str(event["id"])
        if not readable(event):
            if key in stored:
                dropped.append(event["n"])
            continue
        wiki, titles = wanted[event["id"]]
        url = next((images[wiki][t] for t in titles if t in images[wiki]), None)
        if url or key in stored:
            covers[key] = url or stored[key]
    path.write_text(json.dumps(covers, separators=(",", ":"), sort_keys=True) + "\n", "utf-8")
    missing = [e["n"] for e in events if str(e["id"]) not in covers]
    print(f"{len(covers)} of {len(events)} events have a cover. Missing: {missing[:10]}")
    print(f"Dropped {len(dropped)} covers of events with nothing to read: {dropped[:10]}")


if __name__ == "__main__":
    main()
