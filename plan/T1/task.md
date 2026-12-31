---
status: in progress
priority: P1
complexity: 5
readiness: 65%
agent: Codex / GPT-6
---

# T1. Synchronize official Kotlin tests

Start at 9301c3724d89fd3421afcead6beb35d21ffe1e04. Compare the pinned and current
official inventories, preserve bytes and publish only complete classifications.
Run the same fixtures with each target and memory configuration, isolate compiler
fixes with regression tests and verify the CUE daily check and PR update path.
Record host limits and remaining failures before review.

## Verification

Follow [the compatibility record](../../docs/upstream-compatibility.md) for the
inventory, compiler revisions, actual runner coverage and outstanding failures.
The daily workflow and its publisher are tested locally. Keep this task open
until the remaining full mode runs, host checks and regression gates have results.
