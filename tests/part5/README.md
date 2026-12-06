# Part 5 · Cache and regular pipeline

## Data cache

`DataCache` accepts a backing store through its byte read/write interface. A new cache starts empty. Its configuration contains total size in bytes, block size in bytes, hit latency, and miss penalty. Each aligned block begins at `address - address % blockSize`, and any block can occupy any free line. When all lines are occupied, the cache evicts the least recently used block. Loads and stores assemble or split raw bits in big-endian address order.

The caller uses `probe(address, width)` when an access starts, waits the returned number of cycles, then calls `load(access)` or `store(access, bits)` once. Completion updates the line contents, recency, and hit/miss counts. A hit costs the hit latency. A miss costs the hit latency plus the miss penalty. An access that spans blocks counts as one operation and misses if any of its blocks is absent at the probe. The cache handles data accesses only.

Stores use write-through with write allocation. Every completed store updates backing memory, and a miss fills the block before the store writes its bytes. This keeps the memory view current, lets a later access hit the stored block, and makes eviction independent of dirty write-back timing. The write is included in the configured access time.

The Tomasulo load/store buffers can pass already checked effective byte addresses to this cache. Address conflicts, active-operation limits, and the scheduling of simultaneous accesses to different blocks belong to those buffers. The cache can quote independent requests before either completes. `lines()` exposes block contents in LRU order and `hits()` and `misses()` expose totals for the shared UI.

## Regular pipeline

`RegularPipeline` uses the existing parsed instruction format and provides IF, ID, EX, MEM, and WB timing for each dynamic instruction through `timingRows()`. Each instruction enters EX in program order. Floating-point units can start independent operations in consecutive cycles, including divisions. Results enter the shared MEM and WB stages in order. The trace marks data dependencies, a busy EX unit, and completed EX work waiting for an older instruction or for MEM.

Decode looks for the youngest older writer of each source. It forwards a ready result from EX, MEM, or WB. A dependent instruction waits for a load to finish MEM before taking the value. A branch waits for its source operands, resolves in EX, and restarts fetch at the target or the fall-through PC. The standalone pipeline marks each blocked fetch cycle on the branch's timing row. The team's two-bit predictor is a Part 6 integration dependency.

The constructor accepts per-opcode EX latency overrides and initial integer and FP register values. Defaults are two cycles for FP add/subtract, four for FP multiply, eight for FP divide, and one for the other EX operations. Data accesses use the configured cache latency in MEM. The pipeline has 1,024 byte-addressed bytes of demo memory. Aligned doubles in bytes 0–511 and aligned integer words in bytes 512–1023 start at seeded random values from 1 through 10. Reusing the seed makes repeated runs and comparisons reproducible.

`step()` advances one cycle and `stepBack()` restores the previous cycle, including cache contents, LRU order and counts, registers, and memory. In the JavaFX app, **In-Order** connects these operations to the existing toolbar. The existing workspace slots show the timing trace, current stages, registers, cache, and memory. The **Tomasulo** mode still uses the team's existing mock dispatcher pending integration.

## Demo in JavaFX

Select **In-Order**, open **Config**, and set the initial FP registers to `F4=2.0, F6=1.0`. Leave the cache at 64 bytes with 16-byte blocks, a one-cycle hit, and a six-cycle miss penalty. Load `assignment_loop.txt` and use **Next Cycle** or **Run**. The trace follows the latest cycle, with **Earlier** and **Later** available for review. The default-latency run finishes at cycle 68 with 6 hits, 2 misses, and updated doubles at byte addresses 0, 8, 16, and 24.

## Run the Part 5 checks

From the repository root in PowerShell, with JDK 17 or newer:

```powershell
$part5Out = Join-Path $env:TEMP 'part5-checks'
javac --release 17 -encoding UTF-8 -sourcepath Tomasulo/src -d $part5Out tests/part5/Part5Checks.java
java -cp $part5Out application.Part5Checks
```

- `assignment_loop.txt` runs the project brief's loop with F4 = 2.0 and F6 = 1.0. It checks four updated doubles, six hits, and two misses.
- `pipeline_hazards.txt` checks store-to-load behavior, the load-use stall, two divisions entering EX on consecutive cycles, and Step Back across a store.
- The Java checks also cover LRU eviction, write allocation, cross-block access, outstanding requests to distinct blocks, custom latencies, ordered write-back, forwarding from the youngest writer, branch stalls, and recovery from an invalid memory address.
