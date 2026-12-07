# Part 3 · Write-back, CDB and the clock

Part 3 drives the whole Tomasulo simulation one clock cycle at a time. It owns the Common Data Bus (CDB) and the main cycle loop. It also provides Step Back, the configuration screen and the timing table.

## Files

| File | What it does |
|---|---|
| `TomasuloSimulator.java` | The clock. `step()` runs one cycle: issue, execute, write result, fetch. |
| `CommonDataBus.java` | Writes one result per cycle, picks the winner when several are ready, and broadcasts to every unit. |
| `SimulationSession.java` | The run the user steps through: forward, Step Back, reset, run to end. |
| `SimulationConfig.java` | Every user input: latencies, station/buffer sizes, cache, CDB rule, starting register values. |
| `MemoryUnit.java` | What the clock needs from the load/store buffers (Part 4). |
| `ConfigDialog.java` | The Config screen. Rejects invalid values with a clear message. |
| `TimingTablePanel.java` | The Issue / Execute / Write table and the CDB log. |

## The cycle (same rules as the lectures and Practice Assignment 7)

1. **Issue.** The head of the queue goes to a free station or buffer. If none is free, it is a structural stall and the head stays in the queue.
2. **Execute.** Every station whose operands are ready runs one cycle. An instruction issued in cycle *t* starts in *t+1* at the earliest. A value received on the CDB in cycle *w* is usable in *w+1*, which is the 1-cycle CDB latency (Lecture 11/12, slide 26).
3. **Write result.** The CDB writes one finished result. An instruction that finished executing in cycle *e* writes in *e+1* at the earliest. The station it frees is used by an issue in the next cycle at the earliest (PA7: A2 writes in 9, the stalled ADD issues in 10).
4. **Fetch.** One instruction enters the queue if there is room.

The broadcast goes to every station, every load/store buffer and the register file. Only entries waiting for that tag take the value. A register is updated only if its Qi still names that tag, so a younger writer is never overwritten (Lecture 13: "L2 overrides L1").

## When two results want the bus in the same cycle

Only one result can use the bus each cycle. The winner is chosen in this order (from the Practice Assignment 7 solution):

1. **The result that lets the most waiting instructions start.** For each candidate we count the stations that would have *all* their operands once it is broadcast. PA7 cycle 8: publishing M1 lets A1 start, while publishing A2 lets nobody start, because M2 still needs A3. So M1 wins.
2. **Tie: the result that has been ready the longest.** PA7 cycle 9: A2 and A3 both let nobody start. A2 has been waiting since cycle 8, so it goes first.
3. **Still tied: the older instruction in program order.**

The loser keeps its result in its station and asks again next cycle. Config can switch to plain **oldest first**, which uses only rules 2 and 3. The CDB log in the app shows each decision and its reason.

## Step Back

Step Back works by replay. The simulation is deterministic, so to show cycle *c − 1* we rebuild the run from the program and the config and run it *c − 1* cycles. This is always exact, and it does not depend on every unit having a correct deep copy. Course programs run for at most a few hundred cycles, so the replay is instant.

## Branches (until Part 6 is integrated)

After a branch is fetched, fetching stops until the branch resolves in its integer station. Fetching then continues at the target if the branch is taken, or at the next instruction if not. Nothing is fetched down a wrong path, so nothing needs flushing. Part 6 replaces this with the 2-bit predictor and flush.

## Integration

- **Part 4 (load/store): connected.** `LoadStoreMemoryUnit` extends Mariam Galal's `LoadStoreUnit` and declares `MemoryUnit`. Her code is unchanged. The clock calls it every cycle in the order her class documents, and her loads publish on the shared CDB. Buffer counts come from the config.
- **Part 5 (cache): pending.** For now the load/store unit uses Part 4's `MockDataCache` with the user's block size, hit latency and miss penalty. That cache never evicts, so the cache size setting is not used yet. Swap in the real cache inside `LoadStoreMemoryUnit` when Part 5 is merged.

## Run the checks

From the repository root, with JDK 17 or newer:

```powershell
$out = Join-Path $env:TEMP 'part3-checks'
javac --release 17 -encoding UTF-8 -sourcepath Tomasulo/src -d $out tests/part3/Part3Checks.java
java -cp $out application.Part3Checks
```

The checks cover:

- **Practice Assignment 7 (b).** Every Issue, Execute and Write cycle matches the official solution: 22 cycles, M1 wins the bus in cycle 8 and A2 in cycle 9. File: `pa7_tomasulo.txt`, using MUL.D/ADD.D because our ALU instructions are the FP ones.
- **CDB rules.** Unblock-first and oldest-first choose different winners on the same program.
- **Step Back.** Stepping back gives exactly the same tables as running one cycle less.
- **Loop with a branch.** The branch is taken once and then falls through, giving the correct final values.
- **Missing Part 4.** A load stops the run with a clear message instead of looping forever.
- **Config.** Validation catches a non-power-of-2 block and a cache that isn't a whole number of blocks. Register input is parsed correctly.
