# Part 6: 2-Bit Branch Prediction, Flush, and Register Rollback

## 1. Design Approach

### 2-Bit Saturating Counter Predictor (`TwoBitBranchPredictor`)
* Implements `BranchController` (`getNextPC(int currentPC, Instruction fetchedInst)`).
* Each branch instruction PC maintains an independent 2-bit saturating counter with four states:
  * `00` (`STRONGLY_NOT_TAKEN`) → predicts Not Taken
  * `01` (`WEAKLY_NOT_TAKEN`) → predicts Not Taken
  * `10` (`WEAKLY_TAKEN`) → predicts Taken
  * `11` (`STRONGLY_TAKEN`, initial state per CMS clarification notes & Lecture 10) → predicts Taken
* On fetch, if the instruction is an integer branch (`BEQ`, `BNE`, `BEQZ`, `BNEZ`), the predictor returns the target PC (if Taken) or `currentPC + 1` (if Not Taken) and records the prediction keyed by that dynamic instruction's `id`.
* When the branch finishes executing in its reservation station, `resolve(branchInst, actualTaken)` compares the actual outcome against the prediction, updates hit/misprediction counters, and transitions the 2-bit counter (`+1` saturating at `11` if Taken, `-1` saturating at `00` if Not Taken).

### Non-Speculative Execution Gating (No ROB Required)
* Younger instructions fetched along the predicted path continue entering the instruction queue and issuing into reservation stations and load/store buffers (updating `Qi` renaming).
* `TomasuloSimulator` installs an execution permit (`mayExecute`) on both `ReservationStations` and `MemoryUnit` (`LoadStoreUnit`): an instruction may only execute if its dynamic `id <= oldestUnresolvedBranch.id`. Both units execute before branch resolution is applied in a cycle, so after a correctly predicted branch resolves in cycle `c`, both ALU stations and Load/Store buffers unblock uniformly in cycle `c + 1`.
* If a wrong-path load/store behind an unresolved branch computes an out-of-bounds effective address at issue time (e.g., pointer overshoot on the exit iteration at the end of memory), `dispatcher.issueStallReason` holds it safely in the queue until the branch resolves/flushes rather than throwing an out-of-bounds error.
* **Why:** This guarantees zero speculative writes or accesses to register values, the LRU data cache, or main memory while still allowing wrong-path instructions to issue into stations/buffers and be visibly flushed on misprediction.

### Misprediction Flush & Register Status Rollback
When `resolveBranch` detects a misprediction (`actualTaken != predictedTaken`):
1. **Queue Flush & PC Redirect:** All instructions still sitting in `InstructionQueueManager` are recorded as `Flushed (Queued)`, the queue is cleared, and `PC` is redirected to the true target (`targetPC` if Taken, `fallThroughPC` if Not Taken) via `queue.flushAndRedirect(correctPC)`.
2. **Station & Buffer Flush:** `stations.flushYoungerThan(branch.id)` and `memoryUnit.flushYoungerThan(branch.id)` remove all in-flight wrong-path instructions (`inst.id > branch.id`) and collect their freed tags. Any younger pending branch predictions are also discarded.
3. **Register Status (`Qi`) Rollback:** `RegisterFiles.discardProducers(tags)` removes the flushed tags from each register's producer list, automatically restoring `Qi` to the last surviving pre-branch writer (or `null` if none).
4. **GUI Visibility:** `TomasuloApp` pairs `TimingTablePanel` (`Timing & CDB` tab, highlighting `Flushed` rows with rose background and bold red text) alongside `BranchPredictorPanel` (`Branch Predictor` tab, showing the live 2-bit counter table, accuracy metrics, and `FLUSHED INSTRUCTIONS` log), mirroring the `Load/Store & Memory` / `Cache` tab layout.

## 2. Verification
* `tests/part6/BranchAndFlushTests.java` (7 suites) verifies:
  1. All 4 states and saturation transitions of `TwoBitBranchPredictor`.
  2. The PDF example `LOOP` program (`11`→`11`→`11`→`10`, 3 hits / 1 misprediction on exit, exact memory results `[21, 41, 61, 81]`).
  3. Misprediction flush of wrong-path ALU/FP/Store instructions with clean `Qi` rollback and preloaded memory untouched.
  4. Wrong-path `L.D` and `S.D` already issued into Load/Store Buffers (`L1`, `S1`): verifies `Qi` renaming while gated, **0 cache accesses**, untouched memory, and clean buffer flush + `Qi` rollback.
  5. `BEQZ` / `BNEZ` and nested multi-branch loops (two branches in flight, younger branch discarded on older misprediction).
  6. Wrong-path out-of-bounds effective address safety at the end of 1024-byte memory.
  7. Deterministic `SimulationSession.stepBack()` replay across branch flushes.
