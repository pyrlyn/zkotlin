# --memory=arc vs --gc=rc vs --gc=epoch

- Machine: Darwin 27.0.0 arm64 (macOS 27.0.1); Apple M3 Max, 64 GiB
- Compiler: `bin/zkotlinc` at e67d0ec9, default flags (`-O3 -flto`, mimalloc), Zig 0.17.1
- Command: `RUNS=9 COLD=1 bench/arc/run.sh`; every number is the median of 9 runs of one binary, run one after another

## Build time (bench/arc/latency.kt, milliseconds)

| mode | cold | repeat (median of 5) |
| --- | ---: | ---: |
| arc | 3739 | 840 |
| rc | 3636 | 846 |
| epoch | 3950 | 775 |

## Binary size (bytes)

| case | arc | arc stripped | rc | rc stripped | epoch | epoch stripped | 
| --- | ---: | ---: | ---: | ---: | ---: | ---: | 
| latency | 82536 | 69872 | 79032 | 69440 | 133792 | 120208 | 
| alloc | 81880 | 69840 | 78360 | 69408 | 116632 | 103664 | 
| trees | 81960 | 69856 | 78424 | 69424 | 133208 | 120176 | 
| free | 82312 | 69856 | 78808 | 69424 | 117048 | 103680 | 
| refpass | 82072 | 69856 | 78536 | 69424 | 116816 | 103664 | 
| closures | 81744 | 69840 | 78216 | 69408 | 116496 | 103648 | 
| dispatch | 82464 | 69856 | 78952 | 69424 | 117200 | 103680 | 
| hashmap | 81736 | 69840 | 78200 | 69408 | 116480 | 103648 | 
| sort | 81768 | 69840 | 78232 | 69408 | 116520 | 103664 | 
| strings | 81736 | 69840 | 78216 | 69408 | 116496 | 103648 | 
| bigheap | 82456 | 69872 | 79016 | 69440 | 133712 | 120192 | 
| lru | 82280 | 69856 | 78840 | 69440 | 133528 | 120176 | 
| cycles | 82088 | 69856 | 78616 | 69424 | 116832 | 103664 | 

## Run time and peak memory

Time is the program's own measurement of its work (ms). RSS is the peak resident set size (MiB).

| case | arc ms | arc MiB | rc ms | rc MiB | epoch ms | epoch MiB | same checksum |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| latency | 149.2 | 60.0 | 150.0 | 67.2 | 153.8 | 67.3 | yes |
| alloc | 81.5 | 11.6 | 80.3 | 11.6 | 80.7 | 11.7 | yes |
| trees | 119.7 | 10.2 | 122.3 | 10.2 | 119.3 | 10.3 | yes |
| free | 53.9 | 13.6 | 52.7 | 13.6 | 54.0 | 13.7 | yes |
| refpass | 131.5 | 2.3 | 142.3 | 2.3 | 141.3 | 2.5 | yes |
| closures | 110.6 | 44.8 | 108.6 | 44.8 | 110.7 | 44.9 | yes |
| dispatch | 108.7 | 2.3 | 108.9 | 2.3 | 106.8 | 2.5 | yes |
| hashmap | 111.9 | 54.4 | 107.9 | 54.4 | 111.1 | 54.5 | yes |
| sort | 62.8 | 9.8 | 62.5 | 9.8 | 62.2 | 9.9 | yes |
| strings | 39.1 | 35.0 | 39.2 | 35.0 | 40.2 | 35.1 | yes |
| bigheap | 39.9 | 187.1 | 35.5 | 186.6 | 71.0 | 263.0 | yes |
| lru (cyclic: arc and rc leak) | 65.3 | 9.8 | 74.6 | 10.0 | 313.9 | 17.9 | yes |
| cycles (cyclic: arc and rc leak) | 27.1 | 155.9 | 26.9 | 140.2 | 95.1 | 29.6 | yes |

## Latency per operation and release time (bench/arc/latency.kt)

400,000 timed operations; each builds a small object graph and replaces an older one. Release time is the
assignment that drops the last reference to a 2^20-node tree and to a 1,000,000-node list.

| metric | arc | rc | epoch | 
| --- | ---: | ---: | ---: | 
| ops_per_sec | 2680891 | 2666904 | 2601178 | 
| p50_ns | 334 | 334 | 375 | 
| p95_ns | 542 | 542 | 542 | 
| p99_ns | 667 | 709 | 750 | 
| p999_ns | 1875 | 2666 | 4542 | 
| max_ns | 20208 | 23875 | 32917 | 
| tree_drop_ns | 3726250 | 3760166 | 3897583 | 
| list_drop_ns | 9671875 | 9967416 | 9250209 | 

## Notes

- `arc` and `rc` run the same counting code in the program; they differ in the runtime behind it. Differences of
  a few percent between them are run-to-run noise (the machine was not idle), not an effect of the mode.
- `p999_ns` and `max_ns` are the median over the runs of each run's own 99.9th percentile and maximum.
- `lru` and `cycles` build reference cycles. `arc` and `rc` never free them, so their peak RSS there includes the
  leak (`cycles`); `epoch` collects them and pays for it in time.
- The cold build removes the memory manager's local Zig output and cache; the global Zig cache was warm.
