| Item | Reason skipped | Date | File:line |
|---|---|---|---|
| Tiled base map | One image per season covers a few kilometres; tiles matter when a land pack is wider than about 10 km | 2026-12-31 | app/src/main/java/io/github/chamukalabs/ekigere/ui/map/LandPack.kt:1 |
| Photo tags on ARM | The int8 photo model gives other results on ARM than on a laptop (0.947 agreement, 0.98 needed), so tags turn themselves off there. Try a float16 or differently quantised model | 2027-01-01 | app/src/main/java/io/github/chamukalabs/ekigere/reads/Models.kt:71 |
| Ekifo batch over 8 MiB | One batch holds about 2,500 photos; Ekifo refuses a larger one. The export says so. Split by area when a project gets near it | 2027-01-01 | app/src/main/java/io/github/chamukalabs/ekigere/export/EkifoWriter.kt:1 |
| Restore only fills an empty device | Merging two histories needs a rule for who wins; today the comparison only reports. Records restored from an export without media cannot take the files later | 2027-01-02 | app/src/main/java/io/github/chamukalabs/ekigere/restore/Restore.kt:1 |
| SQLite insert and folder picking of a restore are untested | Unit tests have no Android. Restore a synthetic walk onto a spare device before relying on it | 2027-01-02 | app/src/main/java/io/github/chamukalabs/ekigere/data/Store.kt:1 |
| Restored track points are rounded | track.csv keeps 7 decimals of position and 2 of accuracy and speed, about a centimetre | 2027-01-02 | app/src/main/java/io/github/chamukalabs/ekigere/restore/ReadExport.kt:1 |
| Ekifo has no agreed form for shapes | Outlines go in as `geo.outline`, a GeoJSON polygon. Change it when Ekifo decides, and raise `WRITER_REVISION` | 2027-01-01 | app/src/main/java/io/github/chamukalabs/ekigere/export/EkifoWriter.kt:1 |
