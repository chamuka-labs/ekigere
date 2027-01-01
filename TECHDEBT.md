| Item | Reason skipped | Date | File:line |
|---|---|---|---|
| Tiled base map | One image per season covers a few kilometres; tiles matter when a land pack is wider than about 10 km | 2026-12-31 | app/src/main/java/io/github/chamukalabs/ekigere/ui/map/LandPack.kt:1 |
| Photo tags on ARM | The int8 photo model gives other results on ARM than on a laptop (0.947 agreement, 0.98 needed), so tags turn themselves off there. Try a float16 or differently quantised model | 2027-01-01 | app/src/main/java/io/github/chamukalabs/ekigere/reads/Models.kt:71 |
