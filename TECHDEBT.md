| Item | Reason skipped | Date | File:line |
|---|---|---|---|
| Tiled base map | One image per season covers a few kilometres; tiles matter when a land pack is wider than about 10 km | 2026-12-31 | app/src/main/java/io/github/chamukalabs/ekigere/ui/map/LandPack.kt:1 |
| Photo tags on ARM | The int8 photo model gives other results on ARM than on a laptop (0.947 agreement, 0.98 needed), so tags turn themselves off there. Try a float16 or differently quantised model | 2027-01-01 | app/src/main/java/io/github/chamukalabs/ekigere/reads/Models.kt:71 |
| Ekifo batch over 8 MiB | One batch holds about 2,500 photos; Ekifo refuses a larger one. Split by area when a project gets near it | 2027-01-01 | app/src/main/java/io/github/chamukalabs/ekigere/export/EkifoWriter.kt:1 |
| Ekifo has no agreed form for shapes | Outlines go in as `geo.outline`, a GeoJSON polygon. Change it when Ekifo decides, and raise `WRITER_REVISION` | 2027-01-01 | app/src/main/java/io/github/chamukalabs/ekigere/export/EkifoWriter.kt:1 |
| Overlap is checked on the preview | The newest preview frame is up to half a second old at the press. Grab a frame at the press if stored values prove stale | 2027-01-01 | app/src/main/java/io/github/chamukalabs/ekigere/ui/capture/SetGuide.kt:1 |
