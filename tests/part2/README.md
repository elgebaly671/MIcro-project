# Part 2 · Reservation stations and register renaming

`ReservationStations` implements the shared dispatcher for FP add/subtract, FP multiply/divide, and integer operations. Branches use the integer stations and return their taken/fall-through result to the caller. `RegisterFiles` owns 32 integer registers and 32 floating-point registers and implements the interface used by the load/store unit. R0 always reads as zero.

## Cycle rules

- At issue, each source captures its value in Vj/Vk or its producer's tag in Qj/Qk. Then the station renames the destination by setting Qi. This ordering handles instructions such as `ADDI R1, R1, #1`.
- A station starts after issue and after both operands are ready. The cycle that starts execution also consumes the first latency cycle. A captured CDB result is usable on the following cycle.
- Finished arithmetic holds its station until the shared clock grants a CDB request. A result wakes every matching consumer, even if a younger writer now owns the destination's Qi. A late older result cannot replace a younger published value.
- Each register tracks pending writers in issue order. Dropping wrong-path tags restores the newest surviving tag or completed value. The branch coordinator decides what to flush and prevents wrong-path instructions from publishing.

Default latencies are two cycles for FP add/subtract, four for multiply, eight for divide, and one for integer operations and branches. The station constructor accepts capacities and per-opcode latency overrides. The Part 2 preview uses three add, two multiply, and two integer stations with F2 = 12, F4 = 3, and F6 = 2.

## Demo

Launch the JavaFX app, select **Tomasulo**, and load `renaming_demo.txt`. Use **Next Cycle** to see changing Vj/Vk, Qj/Qk, the execution countdown, and Qi. Select **Floating point** in the register card for the FP results. Use **Step Back** once during execution and advance again to replay the same cycle.

The demo finishes in 19 cycles with R1 = 0, F2 = 1, F8 = 5, F10 = 6, and F12 = 11. The ADD writing F10 waits for the older divide even though the younger ADD can publish F8 first. The integer loop also tests taken and fall-through branches.

## Team integration

- Use `hasFreeSlot` and `dispatch` for issue. The shared clock calls `executeStep`, collects `getCdbRequests`, and grants one winner. A station grant updates the register file, wakes its local consumers, and frees the winning station. The clock forwards that request to the load/store unit. For a load grant, the clock calls both `RegisterFiles.receiveBroadcast` and `ReservationStations.receiveBroadcast`.
- `CdbRequest` and `RegisterFileAccess` match the versions already used by the load/store branch. The shared `double` interface can lose precision for integer values beyond 2⁵³. Integer arithmetic and local station-to-station broadcasts retain 64-bit values inside Part 2.
- Branches are reported from `executeStep`. The predictor can call `setExecutionPermit`, `flushYoungerThan`, and `discardProducers` for any corresponding load-buffer tags. The preview waits for a branch and redirects based on the resolved outcome. It contains a temporary oldest-ready CDB grant so the Part 2 tests and panels work while the shared clock is being integrated.
- Construct the register snapshot first and pass it to the station snapshot constructor. The shared clock can use these copies for Step Back. The JavaFX preview already uses this pattern.

## Run the checks

From the repository root in PowerShell with JDK 17 or newer:

```powershell
$out = Join-Path $env:TEMP 'part2-checks'
javac --release 17 -encoding UTF-8 -sourcepath Tomasulo/src -d $out tests/part2/Part2Checks.java
java -cp $out application.Part2Checks
```
