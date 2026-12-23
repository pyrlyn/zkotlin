| case, ms | default | incremental | epoch | boehm |
|---|---|---|---|---|
| alloc_throughput | 121.883 | 121.457 | **120.078** | 254.919 |
| big_live_churn | 2903.28 | 3074.17 | **1108.67** | 1877.85 |
| cyclic_garbage | 59.053 | **58.677** | 186.086 | 367.098 |
| huge_live_churn | 17963.3 | 18389.5 | **1277.43** | 2854.38 |
| live_heap_churn | 578.237 | 509.397 | **459.053** | 1336.58 |
| short_lived | **77.046** | 77.915 | 77.654 | 137.487 |
| wide_graph_churn | 99741.5 | 192062 | **4196.66** | 8026.97 |

| case, peak RSS MiB | default | incremental | epoch | boehm |
|---|---|---|---|---|
| alloc_throughput | **2.2** | **2.2** | **2.2** | 3.1 |
| big_live_churn | **144.6** | **144.6** | 172.7 | 485.4 |
| cyclic_garbage | 4.5 | 4.1 | 3.7 | **3.5** |
| huge_live_churn | 650.1 | **647.2** | 734.3 | 1867.6 |
| live_heap_churn | **24** | 33.9 | 29.5 | 40.5 |
| short_lived | **2.2** | **2.2** | **2.2** | 3.1 |
| wide_graph_churn | **725.4** | **725.4** | 842.2 | 2097.3 |

| case, total GC pause ms | default | incremental | epoch | boehm |
|---|---|---|---|---|
| alloc_throughput | **0** | **0** | **0** | 0.104 |
| big_live_churn | 2991.33 | 3070.41 | **586.311** | 1543.07 |
| cyclic_garbage | 47.817 | **47.255** | 112.638 | 262.239 |
| huge_live_churn | 17859.2 | 18798.9 | **816.613** | 2612.53 |
| live_heap_churn | 539.933 | 482.821 | **399.256** | 1172.24 |
| short_lived | **0** | **0** | **0** | 0.106 |
| wide_graph_churn | 93386.5 | 182253 | **2566.11** | 6286.85 |

| case, p50 GC pause ms | default | incremental | epoch | boehm |
|---|---|---|---|---|
| alloc_throughput | **0** | **0** | **0** | 0.104 |
| big_live_churn | 55.736 | 55.63 | **0.022** | 8.624 |
| cyclic_garbage | 0.115 | 0.12 | **0.005** | 0.051 |
| huge_live_churn | 186.102 | 191.448 | **0.004** | 7.712 |
| live_heap_churn | 4.175 | 4.519 | **0.028** | 10.772 |
| short_lived | **0** | **0** | **0** | 0.106 |
| wide_graph_churn | 1022.55 | 2054.42 | **0.001** | 10.613 |

| case, p99 GC pause ms | default | incremental | epoch | boehm |
|---|---|---|---|---|
| alloc_throughput | **0** | **0** | **0** | 0.104 |
| big_live_churn | 317.651 | 324.873 | **0.169** | 270.918 |
| cyclic_garbage | 0.545 | 0.482 | **0.04** | 0.076 |
| huge_live_churn | 620.577 | 585.657 | **0.102** | 976.22 |
| live_heap_churn | 6.194 | 10.983 | **0.116** | 12.907 |
| short_lived | **0** | **0** | **0** | 0.106 |
| wide_graph_churn | 1625.43 | 2209.6 | **0.369** | 2232.46 |

| case, max GC pause ms | default | incremental | epoch | boehm |
|---|---|---|---|---|
| alloc_throughput | **0** | **0** | **0** | 0.104 |
| big_live_churn | 317.651 | 324.873 | **10.632** | 270.918 |
| cyclic_garbage | 0.591 | 0.493 | 0.167 | **0.146** |
| huge_live_churn | 620.577 | 585.657 | **48.483** | 976.22 |
| live_heap_churn | 6.349 | 10.983 | **1.851** | 15.587 |
| short_lived | **0** | **0** | **0** | 0.106 |
| wide_graph_churn | 1625.43 | 2209.6 | **132.869** | 2232.46 |

| case, collections | default | incremental | epoch | boehm |
|---|---|---|---|---|
| alloc_throughput | **0** | **0** | **0** | 2 |
| big_live_churn | 36 | 36 | 8426 | **27** |
| cyclic_garbage | **250** | **250** | 4879 | 5232 |
| huge_live_churn | 92 | 92 | 17609 | **27** |
| live_heap_churn | 130 | **97** | 8387 | 119 |
| short_lived | **0** | **0** | **0** | 2 |
| wide_graph_churn | 97 | 97 | 4887 | **28** |

