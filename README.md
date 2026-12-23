# Mini Search Engine

A search engine written from scratch in Java 21. No Lucene, no libraries.
It searches 31,719 passages from 40 public-domain books (Project Gutenberg, 38 MB of text).

## What it does
| Feature | How |
|---|---|
| Fast lookup | **Inverted index**: for each word, a list of the passages that hold it |
| Ranking | **BM25** (the scoring method used by Lucene and Elasticsearch) |
| Small index | Gaps between numbers stored as **variable-length numbers** (1 byte for small values) |
| Phrases | `"white whale"` matches only words side by side (word positions are stored) |
| Exclude | `ghost -christmas` |
| AND / OR | `mode=and` needs every word. Default is OR, best matches first |
| Typos | `frankensten` gives "Did you mean: frankenstein" (edit distance) |
| Autocomplete | Sorted word list, so a prefix is one binary search |
| Save and load | Index saved to one file, loads in about 60 ms |
| Web page + API | `/`, `/search`, `/suggest`, `/stats` |

## Run
Needs Java 17+ (tested on 21).
```bash
bash ./build.sh                                   # compile + 18 tests
bash ./scripts/fetch-corpus.sh                    # downloads the books (needs internet)
java -jar out/search-engine.jar index corpus out/books.idx
java -jar out/search-engine.jar search out/books.idx '"white whale"'
java -jar out/search-engine.jar serve out/books.idx      # http://127.0.0.1:8095
java -jar out/search-engine.jar bench out/books.idx
```
Query examples: `whale`, `"white whale"`, `ghost -christmas`, `frankensten`.
`/search?q=...&k=10&mode=and`. The server listens on 127.0.0.1 unless `BIND_ADDRESS` is set.

## Measured results
MacBook (Apple M4 Pro, 14 cores), one machine, 31,719 passages, 52,980 words.

| Test | Result |
|---|---|
| Build index | 1.4 s, about 22,000 passages per second |
| Posting lists | 11.7 MB for 38 MB of text |
| Load saved index | 61 ms |
| Random queries, 1 thread | 14,460 per second. p50 0.05 ms, p95 0.10 ms, p99 0.48 ms |
| Random queries, 14 threads | 152,274 per second |
| Common words, e.g. `white whale` | about 13 ms, first call (2,169 matches) |

The random queries pick words from the whole word list, so most are rare words and fast.
Common words match thousands of passages and take longer.

## Limits
Whole index lives in memory. Search scores every passage that matches a word, with no early stop.
The stemmer is simple (`whaling` becomes `whal`). English only. No updates: rebuild the index to add books.
