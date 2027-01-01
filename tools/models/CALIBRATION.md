# Photo tag calibration

These numbers come from 238 openly licensed Wikimedia Commons photos found by category (mostly not pasture: elephants, floods, lantana flowers, indoor rooms and so on). Treat them as a weak sanity check, not a measurement of how the tags behave on your land.

## Method
`fetch_calibration_photos.py` downloads photos into `calib-out/` (outside git, with `sources.json` listing every page and licence). Labels in `calib-out/labels.json` start from the category and were corrected by looking at contact sheets. 121 photos carry at least one tag, 117 carry none (unrelated scenes, close-ups, people, rooms, sky, vehicles). The set was split in half by source page id. `calibrate.py` picks, for each tag, the lowest softmax threshold that gives precision 0.85 on one half (at least 4 predictions), then measures it on the other half. The two halves are swapped and a tag is kept only if both directions reach precision 0.7.

Scoring on the tablet (`TagScoring.kt`): best prompt logit per class, softmax over the nine tags plus "other", a tag is suggested when its share reaches its own threshold. A tag without a threshold is never suggested.

## Result (prompts D, held-out half, precision and recall)
| Tag | Photos with tag | Kept | Threshold | Held-out precision | Held-out recall |
|---|---|---|---|---|---|
| standing_water | 24 | yes | 0.55 | 6 of 6 (second direction 16 of 22) | 6 of 8 (second direction 16 of 16) |
| fence | 17 | no | none | 5 of 7 in one direction only | 5 of 6 |
| track | 25 | no | none | 7 of 12 | 7 of 8 |
| good_grass | 16 | no | none | 3 of 6 | 3 of 8 |
| structure | 15 | no | none | 1 of 2 | 1 of 5 |
| erosion | 13 | no | none | 1 of 2 | 1 of 5 |
| bare_soil | 13 | no | none | no threshold reached 0.85 | |
| bush | 12 | no | none | no threshold reached 0.85 | |
| thin_grass | 1 | no | none | too few examples | |

Only Standing water is suggested. The other eight are disabled until more labelled photos (ideally from your own land) show they reach 0.7. Fence and Track came close and are the first candidates to re-test; with 6 to 25 photos per tag one or two photos move a number by 10 points or more.

The old rule (sigmoid at 0.05) suggested nothing useful on any photo, which is what prompted this work.

## Redo
`uv run tools/models/fetch_calibration_photos.py`, check labels, `uv run tools/models/calibrate.py`, copy the kept thresholds into `THRESHOLDS` in `prepare.py`, then `uv run tools/models/prepare.py --siglip` and copy `models-out/` to the tablet.
