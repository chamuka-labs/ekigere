# /// script
# requires-python = ">=3.10"
# dependencies = ["rasterio", "numpy", "pillow", "requests"]
# ///
"""Build an offline image pack (dry, wet, greenness, slope) for one farm window.

Run: uv run tools/landpack/build.py --center LAT,LON --half-km 3 --out landpack-out
Offline check: uv run tools/landpack/build.py --self-test
"""
from concurrent.futures import ThreadPoolExecutor
import argparse
import datetime as dt
import json
import math
import shutil
import sys
import tempfile
import time
from pathlib import Path

import numpy as np
import rasterio
import requests
from PIL import Image
from rasterio.transform import from_bounds
from rasterio.warp import Resampling, reproject, transform as warp_transform

STAC_URL = "https://earth-search.aws.element84.com/v1/search"
COLLECTION = "sentinel-2-l2a"
DEM_URL = "https://copernicus-dem-30m.s3.amazonaws.com/{n}/{n}.tif"
S3_SENTINEL = "s3://sentinel-cogs/"
HTTP_SENTINEL = "https://sentinel-cogs.s3.us-west-2.amazonaws.com/"

EARTH_RADIUS = 6378137.0
SOURCE_RES_M = 10.0
UPSAMPLE = 4
LOOKBACK_DAYS = 730
READ_WORKERS = 10
MAX_CANDIDATES = 30
MAX_COMPOSITE = 8
CLEAN_BAD_FRACTION = 0.01
COMPOSITE_MAX_BAD = 0.6
RETRIES = 4
RETRY_DELAY_S = 2.0
JPEG_QUALITY = 90
SELF_TEST_TOLERANCE_M = 5.0

DRY_MONTHS = {12, 1, 2, 6, 7, 8}
WET_MONTHS = {3, 4, 5, 9, 10, 11}
# SCL classes: no data, saturated, cast shadow, cloud medium, cloud high, cirrus, snow.
BAD_SCL = (0, 1, 3, 8, 9, 10, 11)

# One fixed reflectance stretch for every true colour image, so dry and wet compare fairly.
RGB_LOW = 0.02
RGB_HIGH = 0.30
RGB_GAMMA = 1.0 / 1.35
NDVI_PERCENTILES = (2, 98)
SLOPE_FULL_DEG = 25.0
SUN_AZIMUTH_DEG = 315.0
SUN_ALTITUDE_DEG = 45.0
HILLSHADE_WEIGHT = 0.65

CREDIT_S2 = "Contains modified Copernicus Sentinel data {year}"
CREDIT_DEM = (
    "Contains modified Copernicus GLO-30 DEM data. "
    "Produced using Copernicus data and information funded by the European Union - EU-DEM layers."
)


class PackError(Exception):
    pass


class Grid:
    """A square EPSG:3857 window and the native-resolution pixel grid that covers it."""

    def __init__(self, lat, lon, half_km):
        cx, cy = lonlat_to_merc(lon, lat)
        # Mercator metres stretch by 1/cos(lat), so widen the window to keep half_km on the ground.
        self.scale = math.cos(math.radians(lat))
        half = half_km * 1000.0 / self.scale
        self.minx, self.maxx = cx - half, cx + half
        self.miny, self.maxy = cy - half, cy + half
        self.size = max(2, int(math.ceil(2 * half_km * 1000.0 / SOURCE_RES_M)))
        self.lat, self.lon = lat, lon

    def transform(self, factor=1):
        n = self.size * factor
        return from_bounds(self.minx, self.miny, self.maxx, self.maxy, n, n)

    def pixel_m(self, factor=1):
        return (self.maxx - self.minx) / (self.size * factor) * self.scale

    def corners(self):
        pts = [(self.minx, self.maxy), (self.maxx, self.maxy), (self.maxx, self.miny), (self.minx, self.miny)]
        return [list(merc_to_lonlat(x, y)) for x, y in pts]

    def lonlat_bbox(self):
        c = self.corners()
        lons = [p[0] for p in c]
        lats = [p[1] for p in c]
        return [min(lons), min(lats), max(lons), max(lats)]


def lonlat_to_merc(lon, lat):
    x = EARTH_RADIUS * math.radians(lon)
    y = EARTH_RADIUS * math.log(math.tan(math.pi / 4 + math.radians(lat) / 2))
    return x, y


def merc_to_lonlat(x, y):
    lon = math.degrees(x / EARTH_RADIUS)
    lat = math.degrees(math.atan(math.sinh(y / EARTH_RADIUS)))
    return lon, lat


def haversine_m(lon1, lat1, lon2, lat2):
    p1, p2 = math.radians(lat1), math.radians(lat2)
    a = math.sin((p2 - p1) / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(math.radians(lon2 - lon1) / 2) ** 2
    return 2 * EARTH_RADIUS * math.asin(math.sqrt(a))


def log(msg):
    print(msg, file=sys.stderr, flush=True)


def retry(fn, what):
    last = None
    for attempt in range(1, RETRIES + 1):
        try:
            return fn()
        except Exception as exc:  # network and GDAL errors share no base class
            last = exc
            log(f"  {what} failed (try {attempt} of {RETRIES}): {exc}")
            if attempt < RETRIES:
                time.sleep(RETRY_DELAY_S * attempt)
    raise PackError(f"{what} failed after {RETRIES} tries: {last}")


def gdal_env():
    return rasterio.Env(
        GDAL_DISABLE_READDIR_ON_OPEN="EMPTY_DIR",
        CPL_VSIL_CURL_ALLOWED_EXTENSIONS=".tif,.tiff",
        GDAL_HTTP_MAX_RETRY="4",
        GDAL_HTTP_RETRY_DELAY="2",
        GDAL_HTTP_TIMEOUT="60",
        AWS_NO_SIGN_REQUEST="YES",
    )


def warp_to_grid(path, grid, factor=1, resampling=Resampling.bilinear, band=1):
    """Read one band of a raster, resampled onto the grid. Cloud-optimised files only fetch the window."""

    def run():
        out = np.full((grid.size * factor,) * 2, np.nan, dtype=np.float32)
        with rasterio.open(path) as src:
            nodata = src.nodata
            reproject(
                source=rasterio.band(src, band),
                destination=out,
                dst_transform=grid.transform(factor),
                dst_crs="EPSG:3857",
                src_nodata=nodata,
                dst_nodata=np.nan,
                resampling=resampling,
            )
        return out

    return run() if not str(path).startswith("http") else retry(run, f"read {Path(str(path)).name}")


def upsample(arr, factor=UPSAMPLE):
    filled = np.where(np.isnan(arr), np.nanmean(arr) if np.isfinite(arr).any() else 0.0, arr).astype(np.float32)
    img = Image.fromarray(filled, mode="F")
    size = (arr.shape[1] * factor, arr.shape[0] * factor)
    return np.asarray(img.resize(size, Image.LANCZOS), dtype=np.float32)


def stretch(arr, low, high, gamma=1.0):
    return np.clip((arr - low) / (high - low), 0.0, 1.0) ** gamma


def save_jpeg(rgb_float, path):
    arr = np.clip(np.round(rgb_float * 255.0), 0, 255).astype(np.uint8)
    Image.fromarray(arr).save(path, "JPEG", quality=JPEG_QUALITY, subsampling=0)


def stac_search(grid, start, end):
    body = {
        "collections": [COLLECTION],
        "bbox": grid.lonlat_bbox(),
        "datetime": f"{start}T00:00:00Z/{end}T23:59:59Z",
        "limit": 500,
        "query": {"eo:cloud_cover": {"lt": 90}},
    }

    def run():
        r = requests.post(STAC_URL, json=body, timeout=60)
        r.raise_for_status()
        return r.json().get("features", [])

    return retry(run, "STAC search")


def asset_href(item, key):
    href = item["assets"][key]["href"]
    return href.replace(S3_SENTINEL, HTTP_SENTINEL) if href.startswith(S3_SENTINEL) else href


def reflectance_params(item, key):
    bands = item["assets"][key].get("raster:bands") or [{}]
    scale = bands[0].get("scale", 1e-4)
    # The pixels already hold the corrected value then, even though raster:bands still lists the offset.
    if item["properties"].get("earthsearch:boa_offset_applied"):
        return scale, 0.0
    offset = bands[0].get("offset")
    if offset is None:
        baseline = str(item["properties"].get("s2:processing_baseline", "00.00"))
        offset = -0.1 if baseline >= "04.00" else 0.0
    return scale, offset


def item_date(item):
    return dt.date.fromisoformat(item["properties"]["datetime"][:10])


def season_items(items, months):
    return [i for i in items if item_date(i).month in months]


def bad_fraction(scl):
    return float(np.isin(scl, BAD_SCL).mean())


def load_scl(item, grid):
    scl = warp_to_grid(asset_href(item, "scl"), grid, resampling=Resampling.nearest)
    return np.nan_to_num(scl, nan=0).astype(np.uint8)


def load_bands(item, grid, keys=("red", "green", "blue", "nir")):
    def load(key):
        scale, offset = reflectance_params(item, key)
        return warp_to_grid(asset_href(item, key), grid) * scale + offset

    with ThreadPoolExecutor(len(keys)) as pool:
        return dict(zip(keys, pool.map(load, keys)))


def rank_candidates(items, grid):
    ranked = sorted(items, key=lambda i: i["properties"].get("eo:cloud_cover", 100))[:MAX_CANDIDATES]

    def score(item):
        try:
            scl = load_scl(item, grid)
        except PackError as exc:
            log(f"  skipping {item['id']}: {exc}")
            return None
        return bad_fraction(scl), item, scl

    with ThreadPoolExecutor(READ_WORKERS) as pool:
        return [s for s in pool.map(score, ranked) if s]


def pick_scene(scored):
    """Most recent clean scene, else None. Cleanliness is judged inside the window only."""
    clean = [s for s in scored if s[0] <= CLEAN_BAD_FRACTION]
    return max(clean, key=lambda s: item_date(s[1])) if clean else None


def composite(scored, grid):
    usable = sorted((s for s in scored if s[0] <= COMPOSITE_MAX_BAD), key=lambda s: s[0])[:MAX_COMPOSITE]
    if not usable:
        raise PackError("no usable Sentinel-2 scene in this season, every scene is cloudy over the window")
    stacks = {k: [] for k in ("red", "green", "blue", "nir")}
    for _, item, scl in usable:
        bad = np.isin(scl, BAD_SCL)
        for key, arr in load_bands(item, grid).items():
            stacks[key].append(np.where(bad, np.nan, arr))
    merged = {k: np.nanmedian(np.stack(v), axis=0) for k, v in stacks.items()}
    left = float(np.isnan(merged["red"]).mean())
    dates = sorted(item_date(s[1]) for s in usable)
    return merged, dates, left


def season_scene(items, months, grid, name):
    pool = season_items(items, months)
    if not pool:
        raise PackError(f"no Sentinel-2 scenes found for the {name} season in the last two years")
    log(f"{name} season: {len(pool)} scenes, checking the clearest {min(len(pool), MAX_CANDIDATES)}")
    scored = rank_candidates(pool, grid)
    best = pick_scene(scored)
    if best:
        _, item, _ = best
        date = item_date(item)
        return load_bands(item, grid), date.isoformat(), f"{name.capitalize()} season, {date.isoformat()}"
    bands, dates, left = composite(scored, grid)
    span = f"{dates[0].isoformat()} to {dates[-1].isoformat()}"
    note = f"{name.capitalize()} season, median of {len(dates)} scenes {span}"
    if left > 0:
        note += f", {left * 100:.1f}% of pixels still cloudy"
    return bands, dates[-1].isoformat(), note


def rgb_image(bands):
    chans = [stretch(upsample(bands[k]), RGB_LOW, RGB_HIGH, RGB_GAMMA) for k in ("red", "green", "blue")]
    return np.stack(chans, axis=-1)


def ndvi_image(bands):
    red, nir = bands["red"], bands["nir"]
    ndvi = (nir - red) / np.maximum(nir + red, 1e-6)
    # Judged on the greener half, or the town uses up the range and all pasture looks the same.
    low, high = np.nanpercentile(ndvi[ndvi >= np.nanmedian(ndvi)], NDVI_PERCENTILES)
    grey = stretch(upsample(ndvi), low, high)
    return np.stack([grey] * 3, axis=-1)


def dem_tile_names(grid):
    west, south, east, north = grid.lonlat_bbox()
    names = []
    for la in range(math.floor(south), math.floor(north) + 1):
        for lo in range(math.floor(west), math.floor(east) + 1):
            ns = "N" if la >= 0 else "S"
            ew = "E" if lo >= 0 else "W"
            names.append(f"Copernicus_DSM_COG_10_{ns}{abs(la):02d}_00_{ew}{abs(lo):03d}_00_DEM")
    return names


def load_dem(grid):
    dem = np.full((grid.size * UPSAMPLE,) * 2, np.nan, dtype=np.float32)
    found = 0
    for name in dem_tile_names(grid):
        try:
            tile = warp_to_grid(DEM_URL.format(n=name), grid, UPSAMPLE, Resampling.cubic)
        except PackError as exc:
            log(f"  DEM tile {name} unavailable: {exc}")
            continue
        dem = np.where(np.isnan(dem), tile, dem)
        found += 1
    if not found:
        raise PackError("could not read any Copernicus GLO-30 tile for this window")
    return dem


def slope_image(dem, pixel_m):
    dem = np.where(np.isnan(dem), np.nanmean(dem), dem)
    dy, dx = np.gradient(dem, pixel_m)
    slope = np.arctan(np.hypot(dx, dy))
    aspect = np.arctan2(dy, -dx)
    az = math.radians(360.0 - SUN_AZIMUTH_DEG + 90.0)
    zen = math.radians(90.0 - SUN_ALTITUDE_DEG)
    shade = np.cos(zen) * np.cos(slope) + np.sin(zen) * np.sin(slope) * np.cos(az - aspect)
    shade = np.clip(shade, 0.0, 1.0)
    steep = np.clip(np.degrees(slope) / SLOPE_FULL_DEG, 0.0, 1.0)
    mix = HILLSHADE_WEIGHT * shade + (1.0 - HILLSHADE_WEIGHT) * (1.0 - steep)
    low, high = np.percentile(mix, [1, 99])
    grey = stretch(mix, low, max(high, low + 1e-6))
    return np.stack([grey] * 3, axis=-1)


def copy_geojson(src, dest_dir, fixed_name):
    src = Path(src)
    try:
        json.loads(src.read_text())
    except (OSError, ValueError) as exc:
        raise PackError(f"{src} is not readable GeoJSON: {exc}")
    shutil.copyfile(src, dest_dir / fixed_name)
    return fixed_name


def image_entry(img_id, label, file, corners, date, credit):
    return {"id": img_id, "label": label, "file": file, "corners": corners, "date": date, "credit": credit}


def build_pack(args, tmp):
    lat, lon = parse_center(args.center)
    grid = Grid(lat, lon, args.half_km)
    corners = grid.corners()
    end = dt.date.today()
    start = end - dt.timedelta(days=LOOKBACK_DAYS)
    with gdal_env():
        items = stac_search(grid, start, end)
        log(f"{len(items)} Sentinel-2 scenes in the last two years")
        dry, dry_date, dry_label = season_scene(items, DRY_MONTHS, grid, "dry")
        wet, wet_date, wet_label = season_scene(items, WET_MONTHS, grid, "wet")
        save_jpeg(rgb_image(dry), tmp / "dry.jpg")
        save_jpeg(rgb_image(wet), tmp / "wet.jpg")
        save_jpeg(ndvi_image(dry), tmp / "greenness.jpg")
        save_jpeg(slope_image(load_dem(grid), grid.pixel_m(UPSAMPLE)), tmp / "slope.jpg")
    s2 = CREDIT_S2.format(year=max(dry_date, wet_date)[:4])
    images = [
        image_entry("dry", dry_label, "dry.jpg", corners, dry_date, s2),
        image_entry("wet", wet_label, "wet.jpg", corners, wet_date, s2),
        image_entry("greenness", f"Greenness (NDVI, lighter is greener), {dry_label.lower()}", "greenness.jpg", corners, dry_date, s2),
        image_entry("slope", "Slope and hillshade, darker is steeper", "slope.jpg", corners, "", CREDIT_DEM),
    ]
    outline = None
    if args.outline:
        outline = {"file": copy_geojson(args.outline, tmp, "outline.geojson"), "label": args.outline_label}
    points = copy_geojson(args.points, tmp, "points.geojson") if args.points else None
    manifest = {"name": args.name, "center": [lon, lat], "images": images, "outline": outline, "points": points}
    (tmp / "landpack.json").write_text(json.dumps(manifest, indent=2))


def parse_center(text):
    try:
        lat, lon = (float(p) for p in text.split(","))
    except ValueError:
        raise PackError("--center must look like LAT,LON, for example 0.5,30.5")
    if not (-85.0 <= lat <= 85.0 and -180.0 <= lon <= 180.0):
        raise PackError("--center is outside the valid range")
    return lat, lon


def run_build(args):
    out = Path(args.out).resolve()
    if out.exists() and any(out.iterdir()):
        raise PackError(f"{out} already exists and is not empty, choose another --out")
    out.parent.mkdir(parents=True, exist_ok=True)
    tmp = Path(tempfile.mkdtemp(prefix=".landpack-", dir=out.parent))
    try:
        build_pack(args, tmp)
        if out.exists():
            out.rmdir()
        tmp.rename(out)
    except BaseException:
        shutil.rmtree(tmp, ignore_errors=True)
        raise
    log(f"Pack written to {out}")


def centroid(arr):
    ys, xs = np.indices(arr.shape)
    w = np.clip(arr - np.median(arr), 0, None)
    total = w.sum()
    return (xs * w).sum() / total, (ys * w).sum() / total


def self_test_warp_path():
    lat, lon = 0.5, 0.7
    grid = Grid(lat, lon, 3.0)
    spot_lon, spot_lat = lon + 0.0123, lat - 0.0087
    with tempfile.TemporaryDirectory() as d:
        path = Path(d) / "synthetic.tif"
        # A UTM zone 31N raster with a 3x3 bright spot centred on a pixel centre at a known place.
        sx, sy = warp_transform("EPSG:4326", "EPSG:32631", [spot_lon], [spot_lat])
        res = 10.0
        x0 = math.floor(sx[0] / res) * res - 8000 + res / 2
        y0 = math.floor(sy[0] / res) * res + 8000 + res / 2
        n = 1600
        data = np.full((n, n), 100.0, dtype=np.float32)
        col = int(round((sx[0] - x0) / res))
        row = int(round((y0 - sy[0]) / res))
        data[row - 1 : row + 2, col - 1 : col + 2] = 4000.0
        tx = x0 + col * res
        ty = y0 - row * res
        true_lon, true_lat = warp_transform("EPSG:32631", "EPSG:4326", [tx], [ty])
        true_lon, true_lat = true_lon[0], true_lat[0]
        profile = dict(driver="GTiff", height=n, width=n, count=1, dtype="float32", crs="EPSG:32631",
                       transform=rasterio.Affine(res, 0, x0 - res / 2, 0, -res, y0 + res / 2))
        with rasterio.open(path, "w", **profile) as dst:
            dst.write(data, 1)
        warped = warp_to_grid(path, grid)
        big = upsample(warped)
    cx, cy = centroid(big)
    step = (grid.maxx - grid.minx) / big.shape[1]
    got_lon, got_lat = merc_to_lonlat(grid.minx + (cx + 0.5) * step, grid.maxy - (cy + 0.5) * step)
    return haversine_m(got_lon, got_lat, true_lon, true_lat), big.shape


def check(cond, msg, failures):
    log(("ok    " if cond else "FAIL  ") + msg)
    if not cond:
        failures.append(msg)


def self_test():
    failures = []
    err, shape = self_test_warp_path()
    check(err <= SELF_TEST_TOLERANCE_M, f"synthetic pixel lands {err:.2f} m from truth (limit {SELF_TEST_TOLERANCE_M} m)", failures)
    check(shape == (2400, 2400), f"output size {shape} is 4x the 600 px native window", failures)

    grid = Grid(0.5, 30.5, 3.0)
    tl, tr, br, bl = grid.corners()
    width = haversine_m(*tl, *tr)
    height = haversine_m(*tl, *bl)
    check(abs(width - 6000) < 5 and abs(height - 6000) < 5, f"window is {width:.1f} x {height:.1f} m on the ground", failures)
    check(tl[1] > bl[1] and tl[0] < tr[0] and tr[1] == tl[1] and br[0] == tr[0], "corner order is TL, TR, BR, BL", failures)
    mid_lon, mid_lat = merc_to_lonlat((grid.minx + grid.maxx) / 2, (grid.miny + grid.maxy) / 2)
    check(haversine_m(mid_lon, mid_lat, 30.5, 0.5) < 0.5, "window is centred on the requested point", failures)

    rt = merc_to_lonlat(*lonlat_to_merc(30.5, 0.5))
    check(abs(rt[0] - 30.5) < 1e-9 and abs(rt[1] - 0.5) < 1e-9, "mercator round trip", failures)
    check(dem_tile_names(grid) == ["Copernicus_DSM_COG_10_N00_00_E030_00_DEM"], "DEM tile name for 0.5,30.5", failures)
    south = Grid(-0.5, -30.5, 1.0)
    check(dem_tile_names(south) == ["Copernicus_DSM_COG_10_S01_00_W031_00_DEM"], "DEM tile name in the south-west", failures)
    check(bad_fraction(np.array([[4, 5], [9, 3]], dtype=np.uint8)) == 0.5, "cloud and shadow fraction", failures)
    wet_item = {"properties": {"datetime": "2026-04-02T08:00:00Z"}}
    check(item_date(wet_item).month in WET_MONTHS and DRY_MONTHS.isdisjoint(WET_MONTHS), "season months", failures)
    applied = {"assets": {"red": {"raster:bands": [{"scale": 1e-4, "offset": -0.1}]}}, "properties": {"earthsearch:boa_offset_applied": True}}
    check(reflectance_params(applied, "red") == (1e-4, 0.0), "offset not applied twice", failures)
    check(reflectance_params({"assets": {"red": {}}, "properties": {"s2:processing_baseline": "05.11"}}, "red") == (1e-4, -0.1), "baseline offset", failures)
    slope = slope_image(np.fromfunction(lambda y, x: x * 1.0, (50, 50)).astype(np.float32), 10.0)
    check(slope.shape == (50, 50, 3) and 0.0 <= slope.min() and slope.max() <= 1.0, "slope image range", failures)
    if failures:
        log(f"{len(failures)} self-test check(s) failed")
        return 1
    log("self-test passed")
    return 0


def main():
    p = argparse.ArgumentParser(description="Build an offline Sentinel-2 and GLO-30 image pack.")
    p.add_argument("--center", help="LAT,LON of the window centre")
    p.add_argument("--half-km", type=float, default=3.0, help="half the window width in km (default 3)")
    p.add_argument("--out", help="output folder, must not already hold files")
    p.add_argument("--name", default="Land pack", help="name shown in the app")
    p.add_argument("--outline", help="outline GeoJSON to include")
    p.add_argument("--outline-label", default="Outline, not a survey", help="how the app names the outline")
    p.add_argument("--points", help="points GeoJSON to include")
    p.add_argument("--self-test", action="store_true", help="run the offline checks and exit")
    args = p.parse_args()
    if args.self_test:
        return self_test()
    if not args.center or not args.out:
        p.error("--center and --out are required")
    if not 0.2 <= args.half_km <= 20:
        p.error("--half-km must be between 0.2 and 20")
    try:
        run_build(args)
    except PackError as exc:
        log(f"Error: {exc}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
