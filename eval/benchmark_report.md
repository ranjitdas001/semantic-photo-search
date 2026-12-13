# Photo search benchmark

**Gallery coverage.** The 13 in-domain queries used 5,000 photos. The five OOD queries were rerun on December 13 with 5,032 photos. Each OOD query returned at least one relevant image in both modes, with 18 of 25 results relevant per mode (72%). The sweep’s OOD column measures acceptance of these queries. A false-positive rate requires a separate set of confirmed no-match queries.

2026-12-08T16:55:10.315265+00:00 · openai/clip-vit-base-patch32 · cpu · 5000 photos

One warmed search per query and mode. Latency includes text encoding and ranking. Loading and thumbnail generation are excluded. P95 uses linear interpolation.

| Mode | Queries | Median ms | P95 ms | OOD queries accepted |
| --- | ---: | ---: | ---: | ---: |
| raw | 18 | 43.3 | 68.4 | 100% |
| rewritten | 18 | 47.2 | 65.2 | 100% |

## Top-1 cosine scores

| Category | Mode | Min | Median | Max |
| --- | --- | ---: | ---: | ---: |
| object | raw | 0.274 | 0.324 | 0.349 |
| object | rewritten | 0.269 | 0.325 | 0.349 |
| scene | raw | 0.306 | 0.331 | 0.352 |
| scene | rewritten | 0.306 | 0.331 | 0.352 |
| abstract | raw | 0.253 | 0.281 | 0.308 |
| abstract | rewritten | 0.253 | 0.290 | 0.308 |
| ood | raw | 0.304 | 0.339 | 0.351 |
| ood | rewritten | 0.304 | 0.329 | 0.358 |

Rewriting changed the first result for 6/18 queries. Mean paired change in top-1 cosine score was +0.001.

## Threshold sweep

Retention and OOD false-positive rate count queries with a confident result, using the expected domain as provisional ground truth. The floor controls acceptance. Drop-off affects how many of the UI’s first ten candidates remain.

| Mode | Floor | Drop-off | In-domain retained | OOD false-positive rate | Mean photos passing |
| --- | ---: | ---: | ---: | ---: | ---: |
| raw | 0.20 | 0.02 | 100% | 100% | 5.94 |
| raw | 0.20 | 0.03 | 100% | 100% | 7.67 |
| raw | 0.20 | 0.04 | 100% | 100% | 8.11 |
| raw | 0.22 | 0.02 | 100% | 100% | 5.94 |
| raw | 0.22 | 0.03 | 100% | 100% | 7.67 |
| raw | 0.22 | 0.04 | 100% | 100% | 8.11 |
| raw | 0.24 | 0.02 | 100% | 100% | 5.94 |
| raw | 0.24 | 0.03 | 100% | 100% | 7.67 |
| raw | 0.24 | 0.04 | 100% | 100% | 8.11 |
| raw | 0.25 | 0.02 | 100% | 100% | 5.44 |
| raw | 0.25 | 0.03 | 100% | 100% | 7.17 |
| raw | 0.25 | 0.04 | 100% | 100% | 7.61 |
| rewritten | 0.20 | 0.02 | 100% | 100% | 6.17 |
| rewritten | 0.20 | 0.03 | 100% | 100% | 7.67 |
| rewritten | 0.20 | 0.04 | 100% | 100% | 8.11 |
| rewritten | 0.22 | 0.02 | 100% | 100% | 6.17 |
| rewritten | 0.22 | 0.03 | 100% | 100% | 7.67 |
| rewritten | 0.22 | 0.04 | 100% | 100% | 8.11 |
| rewritten | 0.24 | 0.02 | 100% | 100% | 6.17 |
| rewritten | 0.24 | 0.03 | 100% | 100% | 7.67 |
| rewritten | 0.24 | 0.04 | 100% | 100% | 8.11 |
| rewritten | 0.25 | 0.02 | 100% | 100% | 5.67 |
| rewritten | 0.25 | 0.03 | 100% | 100% | 7.17 |
| rewritten | 0.25 | 0.04 | 100% | 100% | 7.61 |

## Manual relevance grades

Precision@5 and Hit@5 average over in-domain queries. Missing ranks count as misses. Graded OOD FPR counts a confident response among OOD queries with zero relevant photos in the reviewed five. The denominator is shown for each mode.

| Mode | Precision@5 | Hit@5 | Graded OOD FPR |
| --- | ---: | ---: | ---: |
| raw | 89.2% | 100.0% | N/A (0 reviewed negatives) |
| rewritten | 87.7% | 100.0% | N/A (0 reviewed negatives) |
