#!/usr/bin/env python3
"""Import the events and link every issue to its exact page on readcomicsonline.ru or xoxocomic.com.

Usage: python3 tools/import_data.py PATH_TO_COMIC_EVENTS_FINDER

Reads events.json, read-links.json, comic_catalog.sql and xoxo_catalog.sql (when present) from that
repository and writes assets/events.json, where the 7th field of an issue is its "series-slug/chapter"
on readcomicsonline.ru, or "xoxo:series-slug/issue-chapter" on xoxocomic.com, when it is on either.
When both sites carry an issue, readcomicsonline.ru wins: the app reads it without switching sites.

tools/site_names.json holds what the rules below cannot work out, checked by hand:
  titles        our title -> title on the site
  volumes       "series|volume" -> year in which the run on the site started
  same_numbers  series -> slug of an edition that keeps the numbers of the original
  chapters      "series", "series|volume" or "series|volume|number" -> exact chapter
  collections   "event|year" -> slugs of editions that collect the event, added at the end of its reading order
"""
import html
import json
import re
import sqlite3
import sys
from collections import defaultdict
from pathlib import Path

ASSETS = Path(__file__).resolve().parent.parent / "app/src/main/assets"
COLLECTION = 4  # entry type of a collected edition
SITE = "https://readcomicsonline.ru/comic/"
XOXO = "https://xoxocomic.com/comic/"
XOXO_PREFIX = "xoxo:"
MAX_VOLUME_GAP = 4
YEAR = re.compile(r"(?:19|20)\d\d")
TITLE_YEARS = re.compile(r"\s*\(((?:19|20)\d\d)\s*(?:-\s*((?:19|20)\d\d)?)?\s*\).*")


def normalize(title):
    title = title.lower().replace("&", " and ").replace("'", "").replace("’", "")
    return re.sub(r"[^a-z0-9]+", " ", title).strip().removeprefix("the ")


def loose(title):
    """"Batman/The Shadow" and "Batman/Shadow" are the same title."""
    return " ".join(word for word in normalize(title).split() if word not in ("the", "and"))


def chapter_key(label):
    """"Annual 01", "annual-1" and "Annual1" are the same chapter; "23.1" and "23" are not."""
    key = re.sub(r"[^a-z0-9.½-]", "", label.lower().replace("%20", "")).strip(".").replace("annual-", "annual")
    return re.sub(r"^(annual)?0+(?=\d)", r"\1", key)


class Run:
    """One series on the site, e.g. Batman (2016-)."""

    def __init__(self, title, start, rank=0):
        title = html.unescape(title)
        # Finished series keep the years in the title, e.g. "Action Comics (2011-2016) (New 52)".
        years = TITLE_YEARS.search(title)
        self.title = TITLE_YEARS.sub("", title)
        self.start = start or (int(years[1]) if years else None)
        self.end = int(years[2]) if years and years[2] else None
        self.rank = rank  # 0 = readcomicsonline.ru, 1 = xoxocomic.com; ties go to the lower rank
        self.chapters, self.numbers = {}, []

    def add(self, label, url):
        key = chapter_key(label)
        link = url.removeprefix(SITE)
        if link.startswith(XOXO):
            link = XOXO_PREFIX + link.removeprefix(XOXO)
        self.chapters.setdefault(key, link)
        if re.fullmatch(r"\d+", key):
            self.numbers.append(int(key))

    def chapter(self, number):
        key = chapter_key(number or "1")
        # The site adds ".1" to an issue that was uploaded again, e.g. Batman #138 is at "138.1".
        link = self.chapters.get(key) or (self.chapters.get(key + ".1") if key.isdigit() else None)
        if link is None and not number and len(self.chapters) == 1:
            link = next(iter(self.chapters.values()))
        return link

    def published(self, number):
        """Earliest and latest year in which an issue can have come out."""
        issue = float(number) if re.fullmatch(r"\d+(\.\d+)?", number) else 1
        # Relaunches may jump to the legacy number (e.g. #29 is followed by #789), so count issues instead.
        position = sum(n < issue for n in self.numbers)
        latest = self.start + issue / 6 + 2
        return self.start + position / 26 - 1, min(latest, self.end + 1) if self.end else latest


BARE_YEAR = re.compile(r"\s+((?:19|20)\d\d)$")


def site_title(title, start):
    """Slug-derived titles carry the start year bare at the end, e.g. "The Amazing Spider Man 1963".
    Only that year is dropped: titles like "2000 AD" or "Spider-Man 2099" have no start to match."""
    match = BARE_YEAR.search(title)
    if match and start and int(match[1]) == start:
        return title[: match.start()]
    return title


def load_catalog(path, rank=0):
    db = sqlite3.connect(":memory:")
    db.executescript(path.read_text("utf-8"))
    runs = {i: Run(site_title(title, start), start, rank)
            for i, title, start in db.execute("SELECT id, title, start_year FROM series")}
    for series_id, label, url in db.execute("SELECT series_id, issue_number, url FROM issues"):
        runs[series_id].add(label, url)
    return [run for run in runs.values() if run.chapters]


def event_years(event):
    years = [int(y) for y in YEAR.findall(event["w"])] or [event["y"]]
    return event["y"], 9999 if "present" in event["w"].lower() else max(years)


class Linker:
    def __init__(self, runs, events, names):
        self.names = names
        self.by_title, self.by_loose, self.by_link = defaultdict(list), defaultdict(list), {}
        self.by_slug = {next(iter(run.chapters.values())).split("/")[0]: run for run in runs}
        for run in runs:
            self.by_title[normalize(run.title)].append(run)
            self.by_loose[loose(run.title)].append(run)
            self.by_link.update(dict.fromkeys(run.chapters.values(), run))
        volumes = defaultdict(dict)  # first year each volume shows up, per series
        self.dated = set()  # volumes seen in a short event, whose year is reliable
        for event in events:
            first, last = event_years(event)
            for _, series, volume, *_ in event["o"]:
                if volume:
                    # Entries that span many years list several volumes, so they only set a limit.
                    short = last - first <= 2
                    year = first if short or volume == "1" else last
                    if short:
                        self.dated.add((series, volume))
                    volumes[series][volume] = min(volumes[series].get(volume, year), year)
        self.volume_of = {}
        for series, years in volumes.items():
            self.assign_volumes(series, years)

    def assign_volumes(self, series, years):
        """Runs are told apart by year on the site, so pair each start year with the volume that matches
        best. Keyed by year, not by run: both sites carry the same run and must agree on its volume."""
        pairs = []
        for start in {run.start for run in self.by_title[normalize(series)] if run.start is not None}:
            for volume, year in years.items():
                gap = year - start
                if -1 <= gap <= MAX_VOLUME_GAP:
                    cost = 1.5 if gap < 0 else max(gap, 1)
                    pairs.append((cost, -start, -int(volume), volume, start))
        taken = set()
        for *_, volume, start in sorted(pairs, key=lambda pair: pair[:3]):
            if volume not in taken and (start, series) not in self.volume_of:
                taken.add(volume)
                self.volume_of[start, series] = volume

    def is_volume(self, run, series, volume, hinted):
        if self.names["volumes"].get(f"{series}|{volume}") == run.start:
            return True
        known = self.volume_of.get((run.start, series)) if run.start is not None else None
        return known == volume or (hinted and known is None and (series, volume) not in self.dated)

    def distinct_starts(self, title):
        """Dated start years under a title. The same run listed on both sites still counts once, and an
        undated listing does not make a title ambiguous: the app's pickComic treats it as a fallback too."""
        return {run.start for run in self.by_title[normalize(title)]} - {None}

    def fits(self, run, entry, years, hinted=False):
        _, series, volume, number = entry[:4]
        first, last = years
        if run.start is None:  # runs without a year: only a title with at most one dated run will do
            return volume in ("", "1") and len(self.distinct_starts(run.title)) <= 1
        earliest, latest = run.published(number)
        if volume and normalize(run.title) == normalize(series):
            if not self.is_volume(run, series, volume, hinted):
                return False
            return run.start <= last and earliest <= last and latest >= first
        # Without a volume only the dates can tell. A title that exists once may also be a late addition.
        last += 2 if len(self.distinct_starts(run.title)) == 1 else 0
        return run.start <= last and earliest <= last and latest >= first

    def runs(self, series):
        title = self.names["titles"].get(series, series)
        return self.by_title.get(normalize(title)) or self.by_loose.get(loose(title), [])

    def find(self, entry, years, hint):
        _, series, volume, number = entry[:4]
        for key in (f"{series}|{volume}|{number}", f"{series}|{volume}", series):
            if key in self.names["chapters"]:
                return self.names["chapters"][key]
        runs = [r for r in self.runs(series) if r.chapter(number) and self.fits(r, entry, years)]
        if runs:
            first, last = years
            if last - first <= 2:
                return max(runs, key=lambda r: (r.start or 0, -r.rank)).chapter(number)
            return min(runs, key=lambda r: (abs((r.start or first) - first), r.rank)).chapter(number)
        if series in self.names["same_numbers"]:
            return self.by_slug[self.names["same_numbers"][series]].chapter(number)
        # The hint knows about series that the site files under another title, but not always the right run.
        run = self.by_link.get(hint)
        if run and run.chapter(number) == hint and self.fits(run, entry, years, hinted=True):
            return hint
        return self.find_annual(series, number, *years)

    def find_annual(self, series, number, first, last):
        """The site files most annuals under the main series."""
        main = re.sub(r"(\s+(19|20)\d\d)?\s+annual$", "", series, flags=re.I)
        if main == series or not number.isdigit():
            return None
        for run in sorted(self.by_title[normalize(main)], key=lambda r: (-(r.start or 0), r.rank)):
            # Recent annuals are numbered by year, e.g. "Annual 2024".
            for key, link in run.chapters.items():
                year = re.match(r"annual(20\d\d)", key)
                if number == "1" and year and first <= int(year[1]) <= last:
                    return link
            link = run.chapters.get("annual" + chapter_key(number))
            # Roughly one a year, so annual N comes out in year N or N + 1 of the run.
            if link and run.start and run.start <= last and first - 2 <= run.start + int(number) - 1 <= last:
                return link
        return None

    def collections(self, event):
        """Entries for the editions that collect the event, in reading order."""
        entries = []
        for slug in self.names["collections"].get(f"{event['n']}|{event['y']}", []):
            run = self.by_slug[slug]
            links = [(re.search(r"(\d*)([a-z]?)$", link), link) for link in run.chapters.values()]
            links.sort(key=lambda pair: (int(pair[0][1] or 0), pair[0][2]))
            for part, link in links:
                entries.append([COLLECTION, run.title, "", part[0] if part[1] else "", 0, "", link])
        return entries


def main():
    finder = Path(sys.argv[1])
    events = json.loads((finder / "events.json").read_text("utf-8"))
    hints = json.loads((finder / "read-links.json").read_text("utf-8"))
    names = json.loads(Path(__file__).with_name("site_names.json").read_text("utf-8"))
    runs = load_catalog(finder / "comic_catalog.sql")
    xoxo = finder / "xoxo_catalog.sql"
    if xoxo.exists():
        runs += load_catalog(xoxo, rank=1)
    linker = Linker(runs, events, names)
    linked = total = parts = 0
    for event in events:
        years = event_years(event)
        for entry in event["o"]:
            hint = entry[6].removeprefix(SITE) if len(entry) > 6 and entry[6] else hints.get("|".join(entry[1:4]))
            link = linker.find(entry, years, hint)
            del entry[6:]
            total += 1
            if link:
                linked += 1
                entry += [""] * (6 - len(entry)) + [link]
            elif len(entry) > 5 and not entry[5]:
                del entry[5:]
        collected = linker.collections(event)
        parts += len(collected)
        event["o"] += collected
    text = json.dumps(events, ensure_ascii=False, separators=(",", ":"))
    (ASSETS / "events.json").write_text(text + "\n", "utf-8")
    print(f"{linked} of {total} issues are on the site, plus {parts} parts of collected editions")


if __name__ == "__main__":
    main()
