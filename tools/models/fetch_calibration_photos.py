# /// script
# requires-python = ">=3.11"
# dependencies = ["requests>=2.32"]
# ///
"""Downloads openly licensed Wikimedia Commons photos into calib-out/photos for tools/models/calibrate.py.

Labels start as the Commons category the photo came from and are then checked by eye in calib-out/labels.json.
The script is resumable: photos already on disk are kept, and it slows down when Commons answers with a throttle.
"""

import json
import random
import re
import time
from pathlib import Path

import requests

OUT = Path(__file__).resolve().parents[2] / "calib-out"
PHOTOS = OUT / "photos"
SOURCES = OUT / "sources.json"
API = "https://commons.wikimedia.org/w/api.php"
HEADERS = {"User-Agent": "pasture-photo-calibration/0.1 (offline research script)"}
PER_CATEGORY = 10
THUMB_WIDTH = 330
PAUSE_S = 1
BACKOFF_S = 8
ATTEMPTS = 6
OPEN = re.compile(r"^(CC BY|CC0|Public domain|PD)", re.I)
SEED = 7

CATEGORIES = {
    "good_grass": ["Savanna in Kenya", "Pastures in Uganda", "Pastures in Kenya", "Grasslands of Africa", "Pastures in Tanzania"],
    "thin_grass": ["Overgrazing", "Degraded land", "Rangelands"],
    "bare_soil": ["Bare soil", "Desertification", "Dry fields"],
    "bush": ["Bush encroachment", "Lantana camara", "Acacia", "Chromolaena odorata"],
    "standing_water": ["Puddles", "Floods in Africa", "Flooded fields"],
    "erosion": ["Gully erosion", "Soil erosion in Africa", "Soil erosion"],
    "fence": ["Barbed wire fences", "Wire fences", "Fences in Africa"],
    "track": ["Dirt roads in Uganda", "Dirt roads in Kenya", "Dirt roads in Africa", "Dirt roads"],
    "structure": ["Cattle crushes", "Water tanks", "Cattle kraals", "Barns in Africa", "Farm buildings in Africa"],
    "other": ["Portrait photographs of men", "Portrait photographs of women", "Interior views of houses", "Cumulus clouds", "Cars in Kampala", "Living rooms", "Kitchens", "Bus stations"],
}


def get(url: str, **kwargs) -> requests.Response | None:
    for attempt in range(ATTEMPTS):
        response = requests.get(url, headers=HEADERS, timeout=60, **kwargs)
        if response.status_code == 200:
            return response
        time.sleep(BACKOFF_S * (attempt + 1))
    return None


def members(category: str) -> list[dict]:
    params = {
        "action": "query", "format": "json", "generator": "categorymembers", "gcmtitle": f"Category:{category}",
        "gcmtype": "file", "gcmlimit": 60, "prop": "imageinfo", "iiprop": "url|extmetadata|mime", "iiurlwidth": THUMB_WIDTH,
    }
    response = get(API, params=params)
    if response is None:
        return []
    try:
        return list(response.json().get("query", {}).get("pages", {}).values())
    except ValueError:
        return []


def usable(page: dict) -> dict | None:
    info = (page.get("imageinfo") or [{}])[0]
    licence = info.get("extmetadata", {}).get("LicenseShortName", {}).get("value", "")
    if info.get("mime") != "image/jpeg" or not OPEN.match(licence) or "thumburl" not in info:
        return None
    return {"info": info, "licence": licence}


def main() -> None:
    PHOTOS.mkdir(parents=True, exist_ok=True)
    rows = json.loads(SOURCES.read_text()) if SOURCES.exists() else []
    done = {(r["category"]) for r in rows}
    seen = {r["pageid"] for r in rows}
    rng = random.Random(SEED)
    for tag, categories in CATEGORIES.items():
        for category in categories:
            if category in done:
                continue
            pages = members(category)
            rng.shuffle(pages)
            taken = 0
            for page in pages:
                found = usable(page)
                if taken >= PER_CATEGORY or found is None or page["pageid"] in seen:
                    continue
                name = f"{len(rows):03d}.jpg"
                data = get(found["info"]["thumburl"])
                if data is None:
                    continue
                (PHOTOS / name).write_bytes(data.content)
                seen.add(page["pageid"])
                rows.append({"file": name, "tag": tag, "category": category, "page": page["title"], "pageid": page["pageid"],
                             "licence": found["licence"], "url": found["info"]["descriptionurl"]})
                taken += 1
                time.sleep(PAUSE_S)
            if taken == 0:
                rows.append({"file": None, "tag": tag, "category": category, "pageid": None})
            SOURCES.write_text(json.dumps(rows, indent=1))
            print(tag, category, taken, flush=True)
            time.sleep(PAUSE_S)
    print(sum(1 for r in rows if r["file"]), "photos")


if __name__ == "__main__":
    main()
