# Part 6: Branches & Flush Tests

Run the Part 6 test suite (pure Java, no JavaFX required):

```bash
mkdir -p /tmp/tomasulo_part6
javac -d /tmp/tomasulo_part6 \
  Tomasulo/src/application/Opcode.java \
  Tomasulo/src/application/StationType.java \
  Tomasulo/src/application/Instruction.java \
  Tomasulo/src/application/ParsedProgram.java \
  Tomasulo/src/application/ParseException.java \
  Tomasulo/src/application/AssemblyParser.java \
  Tomasulo/src/application/BranchController.java \
  Tomasulo/src/application/TwoBitBranchPredictor.java \
  Tomasulo/src/application/ExecutionUnitDispatcher.java \
  Tomasulo/src/application/IssueResult.java \
  Tomasulo/src/application/InstructionQueueManager.java \
  Tomasulo/src/application/CdbRequest.java \
  Tomasulo/src/application/CommonDataBus.java \
  Tomasulo/src/application/RegisterFileAccess.java \
  Tomasulo/src/application/RegisterFiles.java \
  Tomasulo/src/application/ReservationStations.java \
  Tomasulo/src/application/DataCache.java \
  Tomasulo/src/application/LruDataCache.java \
  Tomasulo/src/application/Memory.java \
  Tomasulo/src/application/LoadStoreEntry.java \
  Tomasulo/src/application/LoadStoreUnit.java \
  Tomasulo/src/application/MockDataCache.java \
  Tomasulo/src/application/SimulationConfig.java \
  Tomasulo/src/application/MemoryUnit.java \
  Tomasulo/src/application/LoadStoreMemoryUnit.java \
  Tomasulo/src/application/TomasuloSimulator.java \
  Tomasulo/src/application/SimulationSession.java \
  tests/part6/BranchAndFlushTests.java
java -cp /tmp/tomasulo_part6 BranchAndFlushTests
```

### GUI Demo Files
* `tests/part6/mispredict_rollback_demo.txt` — set **Branch Latency = 4** in `Config` to watch `BNE R0, R0, WRONG_PATH` predict Taken (`11`), issue wrong-path `L.D`, `S.D`, and `ADDI` into Load Buffer `L1`, Store Buffer `S1`, and Integer Station `I2` (renaming `F8 -> L1` and `R5 -> I2`), stall with `"waiting for branch"`, and then flush + roll back when `BNE` resolves Not Taken!
* `tests/part6/pdf_loop_demo.txt` — the official project PDF 4-iteration loop (`11` → `11` → `11` → `10`, 3 hits / 1 misprediction on loop exit).
