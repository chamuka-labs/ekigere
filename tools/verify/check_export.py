#!/usr/bin/env python3
"""Checks one Ekigere export and lists what is in it, without the app.

    python3 tools/verify/check_export.py <export folder or .zip> [--json]

Standard library only, no network, and nothing is written. It prints no positions, so the report can be shared
more freely than the export. Names and notes you typed are still in it.

Exit status: 0 whole, 1 something is damaged or absent, 2 the export cannot be read at all.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import os
import statistics
import sys
import zipfile
from datetime import datetime, timezone

MANIFEST = "media/manifest.csv"
NEEDED = ("events.jsonl", "track.csv", MANIFEST)


class Unreadable(Exception):
    pass


class Folder:
    def __init__(self, path):
        self.root = os.path.realpath(path)

    def read(self, name):
        path = os.path.realpath(os.path.join(self.root, *name.split("/")))
        if not path.startswith(self.root + os.sep) or not os.path.isfile(path):
            return None
        with open(path, "rb") as handle:
            return handle.read()


class Zip:
    def __init__(self, path):
        try:
            self.zip = zipfile.ZipFile(path)
        except (zipfile.BadZipFile, OSError) as error:
            raise Unreadable("The archive is cut short or damaged.") from error
        names = self.zip.namelist()
        tops = sorted((n[: -len("events.jsonl")] for n in names if n.endswith("events.jsonl")), key=len)
        if not tops:
            raise Unreadable("The archive holds no events.jsonl.")
        self.prefix = tops[0]
        self.names = set(names)

    def read(self, name):
        full = self.prefix + name
        if full not in self.names:
            return None
        try:
            return self.zip.read(full)
        except Exception:  # a damaged member reads as damaged, not as a crash
            return b""


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def when(ms):
    return datetime.fromtimestamp(ms / 1000, tz=timezone.utc).strftime("%Y-%m-%d %H:%M UTC")


def safe(name):
    return bool(name) and name not in (".", "..") and all(c.isascii() and (c.isalnum() or c in "._-") for c in name)


def rows(data):
    return list(csv.DictReader(io.StringIO(data.decode("utf-8", "replace"), newline="")))


def check_index(source, problems):
    raw = source.read("export.json")
    if raw is None:
        return None
    try:
        index = json.loads(raw)
        assert index["format"] == "ekigere.export"
        if index["version"] != 1:
            problems.append("This export was made by a newer Ekigere than this checker knows.")
            return None
        for entry in index["files"]:
            path = entry["path"]
            assert all(safe(part) for part in path.split("/"))
            data = source.read(path)
            if data is None:
                problems.append(f"{path} is not there.")
            elif len(data) != entry["size"] or sha256(data) != entry["sha256"]:
                problems.append(f"{path} is damaged, cut short or changed.")
        return index
    except (ValueError, KeyError, TypeError, AssertionError):
        problems.append("export.json cannot be read. The copy may be cut short.")
        return None


def read_events(source, problems):
    raw = source.read("events.jsonl")
    if raw is None:
        problems.append("events.jsonl is not there.")
        return []
    events = []
    for number, line in enumerate(raw.decode("utf-8", "replace").split("\n"), 1):
        if not line:
            continue
        try:
            record = json.loads(line)
            events.append((record["at_ms"], record["event"]))
            record["event"]["type"]
        except (ValueError, KeyError, TypeError):
            problems.append(f"events.jsonl cannot be read from line {number}. The copy may be cut short.")
            break
    return events


def fold(events):
    """The current walks, items, areas and measurements, from the records in order."""
    state = {"walks": {}, "items": {}, "areas": {}, "suggestions": {}, "measurements": {}, "moves": []}
    for at, e in events:
        kind = e["type"]
        if kind == "walk_started":
            state["walks"][e["walkId"]] = {"id": e["walkId"], "device": e["device"], "started_ms": at, "ended_ms": None}
        elif kind == "walk_ended":
            walk = state["walks"].get(e["walkId"])
            if walk and walk["ended_ms"] is None:
                walk["ended_ms"] = at
        elif kind == "observed":
            state["items"][e["id"]] = {
                "id": e["id"], "walk": e.get("walkId"), "kind": e["kind"], "marker": e.get("marker"), "name": e.get("name"),
                "file": e.get("file"), "accuracy_m": (e.get("position") or {}).get("accuracyM"), "made_ms": at, "note": "",
            }
        elif kind == "annotated" and e["observationId"] in state["items"]:
            state["items"][e["observationId"]]["note"] = e["note"]
        elif kind == "observation_removed":
            state["items"].pop(e["observationId"], None)
        elif kind == "paddock_outlined":
            area = state["areas"].setdefault(e["paddockId"], {"id": e["paddockId"], "name": f"Area {len(state['areas']) + 1}", "outlines": []})
            area["outlines"].append({"method": e["method"], "accuracy_m": e.get("accuracyM"), "made_ms": at})
        elif kind == "paddock_described" and e["paddockId"] in state["areas"]:
            state["areas"][e["paddockId"]]["name"] = e["name"]
        elif kind == "paddock_removed":
            state["areas"].pop(e["paddockId"], None)
        elif kind == "area_chosen":
            state["moves"].append({"item": e["observationId"], "to": e.get("areaId"), "made_ms": at})
        elif kind == "measured":
            state["measurements"][e["id"]] = {
                "what": e["what"], "value": e["metres"], "unit": "m", "method": e["method"], "observer": e.get("observer"),
                "uncertainty_m": e.get("uncertaintyM"), "made_ms": at,
            }
        elif kind == "measurement_removed":
            state["measurements"].pop(e["measurementId"], None)
        elif kind == "suggested":
            state["suggestions"][e["id"]] = {"source": e["source"], "evidence": e["evidence"], "verdict": None}
        elif kind == "decided" and e["suggestionId"] in state["suggestions"]:
            state["suggestions"][e["suggestionId"]]["verdict"] = e["verdict"]
    return state


def transcript_state(state, item):
    found = [s for s in state["suggestions"].values() if s["source"] == "transcript" and item in s["evidence"]]
    if not found:
        return "no transcript"
    return found[-1]["verdict"] or "not reviewed"


def read_media(source, events, problems):
    raw = source.read(MANIFEST)
    if raw is None:
        problems.append(f"{MANIFEST} is not there.")
        return {}
    media = {}
    try:
        for row in rows(raw):
            path, status, digest = row["path"], row["status"], row["sha256"]
            name = path.removeprefix("media/")
            if not safe(name):
                raise ValueError(path)
            if status == "ok":
                data = source.read(path)
                if data is None:
                    status = "not in this copy"
                elif len(data) != int(row["size_bytes"]) or sha256(data) != digest:
                    status = "damaged"
            elif status not in ("missing", "withheld"):
                raise ValueError(status)
            media[name] = {"status": status, "sha256": digest or None, "size": int(row["size_bytes"] or 0)}
    except (ValueError, KeyError, TypeError, csv.Error):
        problems.append(f"{MANIFEST} cannot be read. The copy may be cut short.")
    unlisted = {e["file"] for _, e in events if e["type"] == "observed" and e.get("file")} - set(media)
    if unlisted:
        problems.append(f"{len(unlisted)} photos or voice notes in the records are not in {MANIFEST}.")
    broken = sum(1 for m in media.values() if m["status"] in ("damaged", "not in this copy"))
    if broken:
        problems.append(f"{broken} photos or voice notes are damaged or not in this copy.")
    return media


def check(path):
    if not os.path.exists(path):
        raise Unreadable("There is nothing at that path.")
    source = Folder(path) if os.path.isdir(path) else Zip(path)
    problems, notes = [], []
    index = check_index(source, problems)
    events = read_events(source, problems)
    track_raw = source.read("track.csv")
    if track_raw is None:
        problems.append("track.csv is not there.")
    try:
        track = rows(track_raw or b"")
        accuracy = {}
        for point in track:
            accuracy.setdefault(point["walk_id"], []).append(float(point["accuracy_m"]))
    except (ValueError, KeyError, TypeError, csv.Error):
        problems.append("track.csv cannot be read. The copy may be cut short.")
        track, accuracy = [], {}
    if index:
        for key, found in (("events", len(events)), ("track_points", len(track))):
            if index["counts"].get(key) != found:
                problems.append(f"The export says it holds {index['counts'].get(key)} {key} and {found} can be read.")
    elif source.read("export.json") is None:
        readme = (source.read("README.txt") or b"").decode("utf-8", "replace")
        counts = dict(line.split(": ", 1) for line in readme.splitlines() if line.startswith(("Events: ", "Track points: ")))
        if counts.get("Events") != str(len(events)) or counts.get("Track points") != str(len(track)):
            problems.append("There is no export.json, and the counts in README.txt are absent or do not match.")
        else:
            notes.append("There is no export.json, so only the counts in README.txt could be checked.")

    try:
        state = fold(events)
    except (KeyError, TypeError, AttributeError):
        problems.append("events.jsonl holds a record this checker does not understand.")
        state = fold([])
    media = read_media(source, events, problems)
    areas_of = {}
    for row in rows(source.read("observations.csv") or b""):
        areas_of[row.get("id")] = (row.get("area") or None, row.get("area_reason") or None)
    absent = [i for i in state["items"] if i not in areas_of]
    if absent:
        problems.append(f"{len(absent)} items in the records are not in observations.csv.")
    for item in state["items"].values():
        item["area"], item["area_reason"] = areas_of.get(item["id"], (None, None))
        if item["file"]:
            item["media"] = media.get(item["file"], {}).get("status", "not listed")
            item["sha256"] = media.get(item["file"], {}).get("sha256")
        if item["kind"] == "voice":
            item["transcript"] = transcript_state(state, item["id"])

    walks = []
    for walk in state["walks"].values():
        points = accuracy.get(walk["id"], [])
        walks.append({
            **walk,
            "track_points": len(points),
            "accuracy_median_m": round(statistics.median(points), 1) if points else None,
            "accuracy_worst_m": round(max(points), 1) if points else None,
            "items": [i for i in state["items"].values() if i["walk"] == walk["id"]],
        })
    statuses = [m["status"] for m in media.values()]
    return {
        "whole": not problems,
        "problems": problems,
        "notes": notes,
        "app_version": (index or {}).get("app_version"),
        "made_ms": (index or {}).get("made_at_ms"),
        "records": len(events),
        "walks": walks,
        "outside_walks": [i for i in state["items"].values() if i["walk"] not in state["walks"]],
        "areas": list(state["areas"].values()),
        "moves": state["moves"],
        "measurements": list(state["measurements"].values()),
        "media": {s: statuses.count(s) for s in sorted(set(statuses))},
        "media_files": media,
    }


def clean(text):
    return "".join(c if c.isprintable() else " " for c in str(text))


def item_line(item):
    label = item["name"] or item.get("marker") or ""
    parts = [" ".join(filter(None, [item["kind"], clean(label), f"[{item['id']}]"]))]
    parts.append(f"in {clean(item['area'])} ({item['area_reason']})" if item["area"] else "in no area")
    parts.append("no position" if item["accuracy_m"] is None else f"within {item['accuracy_m']:.0f} m")
    if item["file"]:
        parts.append(f"file {item['media']} {(item['sha256'] or '')[:12]}".rstrip())
    if item["kind"] == "voice":
        parts.append(f"transcript: {item['transcript']}")
    return "    " + ", ".join(parts)


def text_report(report):
    out = ["WHOLE: every record and file checks out." if report["whole"] else "NOT WHOLE:"]
    out += [f"  {p}" for p in report["problems"]]
    out += [f"Note: {n}" for n in report["notes"]]
    if report["made_ms"]:
        out.append(f"Made {when(report['made_ms'])} by Ekigere {clean(report['app_version'])}.")
    out.append(f"Records: {report['records']}. Walks: {len(report['walks'])}. Areas: {len(report['areas'])}.")
    out.append("Photos and voice notes: " + (", ".join(f"{n} {s}" for s, n in report["media"].items()) or "none") + ".")
    for walk in report["walks"]:
        ended = when(walk["ended_ms"]) if walk["ended_ms"] else "still open when exported"
        gps = f"GPS median {walk['accuracy_median_m']} m, worst {walk['accuracy_worst_m']} m" if walk["track_points"] else "no track"
        out.append(f"\nWalk {walk['id']}: {when(walk['started_ms'])} to {ended}, {walk['track_points']} points, {gps}")
        out += [item_line(i) for i in walk["items"]]
    if report["outside_walks"]:
        out.append("\nNot in a walk:")
        out += [item_line(i) for i in report["outside_walks"]]
    if report["areas"]:
        out.append("\nAreas (none of these is a legal boundary):")
        for area in report["areas"]:
            last = area["outlines"][-1]
            how = {"drawn": "a sketch drawn by hand, not verified", "walked": "walked, not surveyed"}.get(last["method"], last["method"])
            gps = f", GPS within {last['accuracy_m']:.0f} m" if last["accuracy_m"] is not None else ""
            out.append(f"    {clean(area['name'])}: {how}{gps}, {len(area['outlines'])} version(s)")
    if report["moves"]:
        names = {a["id"]: a["name"] for a in report["areas"]}
        out.append("\nMoved by hand:")
        out += [f"    {m['item']} to {clean(names.get(m['to'], 'no area'))} on {when(m['made_ms'])}" for m in report["moves"]]
    if report["measurements"]:
        out.append("\nMeasurements:")
        for m in report["measurements"]:
            give = f"give or take {m['uncertainty_m']} m" if m["uncertainty_m"] is not None else "uncertainty not recorded"
            who = f"by {clean(m['observer'])}" if m["observer"] else "observer not recorded"
            out.append(f"    {clean(m['what'])}: {m['value']} {m['unit']}, {m['method']}, {give}, {who}, {when(m['made_ms'])}")
    return "\n".join(out)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("export", help="an export folder, or a .zip of one")
    parser.add_argument("--json", action="store_true", help="print the whole report as JSON")
    args = parser.parse_args(argv)
    try:
        report = check(args.export)
    except Unreadable as error:
        print(f"CANNOT READ: {error}", file=sys.stderr)
        return 2
    print(json.dumps(report, indent=2) if args.json else text_report(report))
    return 0 if report["whole"] else 1


if __name__ == "__main__":
    sys.exit(main())
