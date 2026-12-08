# Part 5 · Data cache and regular pipeline

Part 5 has two engines, the data cache and the regular pipeline, plus the panels that show them. The same cache class is used by both architectures, and the user switches between them with the **Tomasulo / In-Order** toggle. Only one architecture runs at a time.

## Files

| File | What it does |
|---|---|
| `LruDataCache.java` | Fully associative data cache with LRU replacement. Implements Part 4's `DataCache` interface. |
| `LoadStoreMemoryUnit.java` | Plugs the real cache into the Tomasulo load/store buffers. Replaces the earlier `MockDataCache`. |
| `RegularPipeline.java` | The in-order pipeline: IF, ID, EX, MEM, WB with forwarding, cycle by cycle. |
| `PipelineSession.java` | Step forward, Step Back, reset and run to end for In-Order mode. |
| `PipelineView.java` | In-Order screen: timing table, current stages, registers, memory, cache and log. |
| `CachePanel.java` | Cache contents and hit/miss counts. Used in both modes. |

## Data cache

**Organisation.** The cache is fully associative: any block can go in any line. Number of lines = cache size ÷ block size. All four values come from Config (cache size, block size, hit latency, miss penalty). Block size must be a power of 2, and cache size must be a whole number of blocks. Every run starts with an empty cache, and only data accesses use it. Instruction fetches never do.

**Addressing.** Memory is byte-addressed. A word is 4 bytes and a double is 8.

- `offset = address mod blockSize` gives the byte inside the block.
- `tag = address ÷ blockSize` gives the block number. A fully associative cache has no index bits, so the tag is compared with every valid line.
- Example with 16-byte blocks: address 40 is in block 2, offset 8, and that block covers bytes 32–47.
- An access whose bytes fall in two blocks counts as one access. It is a hit only if both blocks are present, and on a miss both are brought in.

**Timing.** A hit takes the hit latency. A miss takes the hit latency plus the miss penalty, as the clarification sheet requires.

**Replacement: LRU.** Each access marks the lines it uses with an increasing counter. On a miss with no free line, the line with the oldest mark is evicted. The panel shows each line's LRU rank, where 1 means most recently used.

**Write policy: write-through + write-allocate.**

- **Write hit:** the cache line stays, and memory is written at the same time (write-through). The evaluation checks the 8 memory bytes right after a store. With write-through they are correct immediately, not only after an eviction as with write-back.
- **Write miss:** the block is brought in first, then written (write-allocate). A later load from the same block then hits. This helps the assignment loop, where `S.D` writes the block that `L.D` just read.
- Because of write-through, a cached block always equals memory. Lines therefore keep only valid, tag and LRU, and the panel reads a block's bytes from memory.

**In Tomasulo mode** each load or store calls the cache once, when its memory access starts (Part 4's buffers decide when that is, including address clashes). Its execute time is the latency the cache returns.

## Regular pipeline

These rules reproduce Practice Assignment 7 (a) exactly: 26 cycles, with every cell matching the official table.

1. **IF and ID hold one instruction each.** An instruction moves forward only when the stage ahead is free. Otherwise it stalls where it is, shown as `-` in the table.
2. **Forwarding.** An instruction leaves ID once its source registers are available. A result can be used in the cycle after the producer's last EX cycle. In PA7, `MUL` ends EX in cycle 8 and the dependent `ADD` starts EX in cycle 9. A load's value is available after its last MEM cycle (load-use stall).
3. **EX is fully pipelined, DIV.D included** (clarification sheet). A new operation can start every cycle, so EX has no structural stall. Latencies come from Config. Loads and stores spend 1 EX cycle computing base + offset.
4. **MEM is one stage, used in program order.** Loads and stores stay there for the cache time: `M1`…`Mn` on a miss. Other instructions pass through in 1 cycle. An instruction that has finished EX waits if MEM is busy or an older instruction has not reached MEM yet.
   - Finishing in order means a short `ADD` can never overwrite a register before an older `DIV` that writes the same register (no WAW).
   - It also means only one instruction writes back per cycle.
   - This is the hazard-detection hardware the clarification sheet lets us assume.
5. **Branches.** After a branch is fetched, fetching stops until the branch resolves at the end of its EX. The next instruction is fetched in the following cycle. Nothing is fetched down a wrong path, so nothing needs flushing in this mode.

Hover over a `-` cell to see why it stalled, for example "RAW: waits for F0", "ID is busy" or "finished EX, MEM is busy". The Log tab lists every stall, cache hit or miss, and branch outcome by cycle.

**Step Back** rebuilds the run and replays it to the previous cycle, the same approach as Part 3's Tomasulo session. Registers, memory, cache lines, LRU order and counts are always exact.

## Demo

1. Open **Config**, set `F4 = 2` and `F6 = 1`, and keep the defaults (256-byte cache, 16-byte blocks, hit 1, miss penalty 7).
2. Load `tests/part5/assignment_loop.txt`.
3. **Tomasulo:** the **Cache** tab next to the load/store buffers shows the lines filling and the hit/miss counts.
4. **In-Order:** the timing table fills cycle by cycle. The first `L.D` shows `M1`…`M8` (a miss: 1 + 7). The `L.D` from byte 8 hits in 1 cycle because it is in the same 16-byte block.
5. For PA7 (a), load `tests/part5/pa7_pipeline.txt` with FP add latency 4 and FP multiply latency 6. It finishes in cycle 26.

Memory starts as Part 4's `Memory` makes it. Once Part 4 preloads the clarification sheet's values (4, 2, 3, 6, 5, 10, 7, 8, 9, 9 at bytes 0–79), both modes get them automatically.

## Run the checks

From the repository root in PowerShell, with JDK 17 or newer:

```powershell
$out = Join-Path $env:TEMP 'part5-checks'
javac --release 17 -encoding UTF-8 -sourcepath Tomasulo/src -d $out tests/part5/Part5Checks.java
java -cp $out application.Part5Checks
```

The 36 checks cover:

- **Cache:** addressing, empty start, hit and miss latency, LRU eviction order, an access spanning two blocks, and write-allocate.
- **PA7 (a):** all six rows of the official table, cell by cell, and the 26-cycle total.
- **Pipeline:** two `DIV.D` instructions start EX in consecutive cycles (pipelined), the load-use stall after a cache miss, and the assignment loop's results (9, 5, 7, 13, R1 = 32, 2 misses and 6 hits).
- **Step Back:** going back one cycle gives exactly the same state.
- **Tomasulo with the real cache:** the same loop gives the same results and counts, and a 1-line cache really evicts.
