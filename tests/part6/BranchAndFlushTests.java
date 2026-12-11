import application.*;

import java.util.List;

/**
 * Part 6 standalone verification suite (pure Java, no JavaFX dependency).
 */
public class BranchAndFlushTests {

	private static int passed = 0;

	public static void main(String[] args) throws Exception {
		testTwoBitPredictorStateMachine();
		testPdfLoopEndToEnd();
		testMispredictFlushAndQiRollback();
		testIssuedLoadAndStoreBufferFlushWithoutCacheTouch();
		testZeroBranchesAndNestedBranchesInFlight();
		testWrongPathOutOfBoundsAddressSafety();
		testStepBackDeterminism();
		System.out.println("ALL PART 6 TESTS PASSED (" + passed + " suites).");
	}

	private static void testTwoBitPredictorStateMachine() throws Exception {
		ParsedProgram prog = new AssemblyParser().parseLines(List.of(
				"ADDI R1, R0, #0",
				"LOOP:",
				"BNE R1, R2, LOOP"));
		TwoBitBranchPredictor pred = new TwoBitBranchPredictor(prog.labelTable);
		Instruction branch = prog.instructions.get(1);

		assertEquals(TwoBitBranchPredictor.State.STRONGLY_TAKEN, pred.stateForPC(1), "Initial state 11");
		assertEquals(1, pred.getNextPC(1, branch.copyWithNewId(10)), "11 predicts taken -> LOOP(1)");

		TwoBitBranchPredictor.Resolution r1 = pred.resolve(branch.copyWithNewId(10), true);
		assertTrue(!r1.mispredicted(), "11 + Taken is hit");
		assertEquals(TwoBitBranchPredictor.State.STRONGLY_TAKEN, r1.newState(), "11 saturates on Taken");

		assertEquals(1, pred.getNextPC(1, branch.copyWithNewId(11)), "11 predicts taken -> LOOP(1)");
		TwoBitBranchPredictor.Resolution r2 = pred.resolve(branch.copyWithNewId(11), false);
		assertTrue(r2.mispredicted(), "11 + NotTaken is mispredict");
		assertEquals(2, r2.correctPC(), "Correct PC on NotTaken is fall-through");
		assertEquals(TwoBitBranchPredictor.State.WEAKLY_TAKEN, r2.newState(), "11 -> 10");

		assertEquals(1, pred.getNextPC(1, branch.copyWithNewId(12)), "10 predicts taken -> LOOP(1)");
		TwoBitBranchPredictor.Resolution r3 = pred.resolve(branch.copyWithNewId(12), false);
		assertTrue(r3.mispredicted(), "10 + NotTaken is mispredict");
		assertEquals(TwoBitBranchPredictor.State.WEAKLY_NOT_TAKEN, r3.newState(), "10 -> 01");

		assertEquals(2, pred.getNextPC(1, branch.copyWithNewId(13)), "01 predicts not taken -> PC+1");
		TwoBitBranchPredictor.Resolution r4 = pred.resolve(branch.copyWithNewId(13), false);
		assertTrue(!r4.mispredicted(), "01 + NotTaken is hit");
		assertEquals(TwoBitBranchPredictor.State.STRONGLY_NOT_TAKEN, r4.newState(), "01 -> 00");

		assertEquals(2, pred.getNextPC(1, branch.copyWithNewId(14)), "00 predicts not taken -> PC+1");
		TwoBitBranchPredictor.Resolution r5 = pred.resolve(branch.copyWithNewId(14), false);
		assertTrue(!r5.mispredicted(), "00 + NotTaken is hit");
		assertEquals(TwoBitBranchPredictor.State.STRONGLY_NOT_TAKEN, r5.newState(), "00 saturates on NotTaken");

		assertEquals(2, pred.getNextPC(1, branch.copyWithNewId(15)), "00 predicts not taken -> PC+1");
		TwoBitBranchPredictor.Resolution r6 = pred.resolve(branch.copyWithNewId(15), true);
		assertTrue(r6.mispredicted(), "00 + Taken is mispredict");
		assertEquals(1, r6.correctPC(), "Correct PC on Taken is target");
		assertEquals(TwoBitBranchPredictor.State.WEAKLY_NOT_TAKEN, r6.newState(), "00 -> 01");

		assertEquals(2, pred.getNextPC(1, branch.copyWithNewId(16)), "01 predicts not taken -> PC+1");
		TwoBitBranchPredictor.Resolution r7 = pred.resolve(branch.copyWithNewId(16), true);
		assertTrue(r7.mispredicted(), "01 + Taken is mispredict");
		assertEquals(TwoBitBranchPredictor.State.WEAKLY_TAKEN, r7.newState(), "01 -> 10");

		assertEquals(1, pred.getNextPC(1, branch.copyWithNewId(17)), "10 predicts taken -> LOOP(1)");
		TwoBitBranchPredictor.Resolution r8 = pred.resolve(branch.copyWithNewId(17), true);
		assertTrue(!r8.mispredicted(), "10 + Taken is hit");
		assertEquals(TwoBitBranchPredictor.State.STRONGLY_TAKEN, r8.newState(), "10 -> 11");

		assertEquals(8, pred.totalPredictions(), "Total predictions");
		assertEquals(4, pred.totalHits(), "Total hits");
		assertEquals(4, pred.totalMispredictions(), "Total mispredictions");
		passed++;
	}

	private static void testPdfLoopEndToEnd() throws Exception {
		ParsedProgram prog = new AssemblyParser().parseLines(List.of(
				"ADDI R1, R0, #0",
				"ADDI R2, R0, #32",
				"LOOP:",
				"L.D F0, 0(R1)",
				"MUL.D F2, F0, F4",
				"ADD.D F2, F2, F6",
				"S.D F2, 0(R1)",
				"ADDI R1, R1, #8",
				"BNE R1, R2, LOOP"));

		SimulationConfig cfg = SimulationConfig.defaults();
		cfg.setInitialRegister("F4", 2.0);
		cfg.setInitialRegister("F6", 1.0);

		TomasuloSimulator sim = new TomasuloSimulator(prog, cfg, (c, regs) -> {
			LoadStoreMemoryUnit lsu = new LoadStoreMemoryUnit(c, regs);
			lsu.getMemory().writeDouble(0, 10.0);
			lsu.getMemory().writeDouble(8, 20.0);
			lsu.getMemory().writeDouble(16, 30.0);
			lsu.getMemory().writeDouble(24, 40.0);
			return lsu;
		});

		while (!sim.isFinished()) {
			sim.step();
		}

		assertEquals(32.0, sim.registers().getValue("R1"), "R1 after 4 iterations");
		LoadStoreUnit lsu = (LoadStoreUnit) sim.memoryUnit();
		assertEquals(21.0, lsu.getMemory().readDouble(0), "mem[0]");
		assertEquals(41.0, lsu.getMemory().readDouble(8), "mem[8]");
		assertEquals(61.0, lsu.getMemory().readDouble(16), "mem[16]");
		assertEquals(81.0, lsu.getMemory().readDouble(24), "mem[24]");

		TwoBitBranchPredictor pred = sim.branchPredictor();
		assertEquals(4, pred.totalPredictions(), "4 loop branch executions");
		assertEquals(3, pred.totalHits(), "3 hits (iters 1, 2, 3)");
		assertEquals(1, pred.totalMispredictions(), "1 misprediction (exit only)");
		assertEquals(TwoBitBranchPredictor.State.WEAKLY_TAKEN, pred.stateForPC(7), "Final state 10");
		assertTrue(!sim.flushedEvents().isEmpty(), "Wrong-path instructions flushed on loop exit");
		passed++;
	}

	private static void testMispredictFlushAndQiRollback() throws Exception {
		ParsedProgram prog = new AssemblyParser().parseLines(List.of(
				"ADDI R1, R0, #5",
				"ADDI R2, R0, #5",
				"BNE R1, R2, WRONG_PATH",  // Not Taken, initially predicted Taken (11) -> fetches WRONG_PATH
				"ADDI R5, R0, #42",        // Right-path fall-through
				"BEQ R0, R0, DONE",        // Taken, predicted Taken (11) -> skips WRONG_PATH
				"WRONG_PATH:",
				"ADDI R5, R0, #999",
				"ADD.D F10, F2, F4",
				"S.D F10, 0(R3)",
				"DONE:",
				"ADDI R7, R0, #1"));

		SimulationConfig cfg = SimulationConfig.defaults();
		cfg.branchLatency = 2;
		cfg.setInitialRegister("F2", 3.0);
		cfg.setInitialRegister("F4", 4.0);

		TomasuloSimulator sim = new TomasuloSimulator(prog, cfg, LoadStoreMemoryUnit::new);
		LoadStoreUnit lsu = (LoadStoreUnit) sim.memoryUnit();
		double initialMem0 = lsu.getMemory().readDouble(0); // 4.0 when preloaded; wrong-path S.D would write 7.0

		while (!sim.isFinished()) {
			sim.step();
		}

		assertEquals(42.0, sim.registers().getValue("R5"), "Wrong-path #999 must be flushed, fall-through #42 wins");
		assertEquals(0.0, sim.registers().getValue("F10"), "Wrong-path F10 must not be written");
		assertTrue(sim.registers().getProducerTag("R5") == null, "R5 Qi must be clean");
		assertTrue(sim.registers().getProducerTag("F10") == null, "F10 Qi must be clean");
		assertTrue(!sim.flushedInstructionIds().isEmpty(), "Wrong-path instructions marked flushed");
		assertEquals(initialMem0, lsu.getMemory().readDouble(0), "Wrong-path S.D must not modify memory");
		assertEquals(1.0, sim.registers().getValue("R7"), "DONE instruction completed");
		passed++;
	}

	/**
	 * Explicitly exercises wrong-path L.D and S.D that ALREADY ISSUED into Load/Store Buffers
	 * before the branch resolves: verifies they sit gated ("waiting for branch"), rename F8 -> L1,
	 * never touch LruDataCache or Memory, and get flushed from the buffers with Qi rolled back.
	 */
	private static void testIssuedLoadAndStoreBufferFlushWithoutCacheTouch() throws Exception {
		ParsedProgram prog = new AssemblyParser().parseLines(List.of(
				"BNE R0, R0, WRONG_PATH",  // PC 0: Not Taken, initially predicted Taken (11) -> fetches WRONG_PATH
				"ADDI R6, R0, #11",        // PC 1: right-path fall-through
				"BEQ R0, R0, DONE",        // PC 2: skips WRONG_PATH (Taken, predicted Taken = Hit)
				"WRONG_PATH:",
				"L.D F8, 0(R0)",           // PC 3: wrong-path load -> issues into L1
				"S.D F4, 16(R0)",          // PC 4: wrong-path store -> issues into S1
				"ADDI R5, R0, #77",        // PC 5: wrong-path ALU -> issues into I2
				"DONE:",
				"ADDI R7, R0, #1"));       // PC 6: right-path exit

		SimulationConfig cfg = SimulationConfig.defaults();
		cfg.branchLatency = 5; // long enough for L.D, S.D, and ADDI to all issue into buffers/stations
		cfg.setInitialRegister("F4", 99.0);

		TomasuloSimulator sim = new TomasuloSimulator(prog, cfg, LoadStoreMemoryUnit::new);
		LoadStoreMemoryUnit lsu = (LoadStoreMemoryUnit) sim.memoryUnit();
		double initialMem16 = lsu.getMemory().readDouble(16);

		boolean sawLoadInBuffer = false;
		boolean sawStoreInBuffer = false;
		while (!sim.isFinished()) {
			sim.step();
			for (LoadStoreEntry e : lsu.getLoadBuffers()) {
				if (e.isBusy()) {
					sawLoadInBuffer = true;
					assertEquals("L1", sim.registers().getProducerTag("F8"), "F8 renamed to L1 while in flight");
				}
			}
			for (LoadStoreEntry e : lsu.getStoreBuffers()) {
				if (e.isBusy()) {
					sawStoreInBuffer = true;
				}
			}
		}

		assertTrue(sawLoadInBuffer, "Wrong-path L.D actually entered Load Buffer L1 before flush");
		assertTrue(sawStoreInBuffer, "Wrong-path S.D actually entered Store Buffer S1 before flush");
		assertEquals(0.0, sim.registers().getValue("F8"), "Flushed L.D never wrote F8");
		assertTrue(sim.registers().getProducerTag("F8") == null, "F8 Qi rolled back to null");
		assertEquals(initialMem16, lsu.getMemory().readDouble(16), "Flushed S.D never wrote mem[16]");
		assertEquals(0, lsu.getCache().hits() + lsu.getCache().misses(), "Flushed L.D/S.D never accessed cache");
		assertEquals(0.0, sim.registers().getValue("R5"), "Flushed ADDI never wrote R5");
		assertEquals(11.0, sim.registers().getValue("R6"), "Correct TARGET path executed");
		passed++;
	}

	private static void testZeroBranchesAndNestedBranchesInFlight() throws Exception {
		ParsedProgram pBeqz = new AssemblyParser().parseLines(List.of(
				"ADDI R1, R0, #0",
				"BEQZ R1, SKIP",
				"ADDI R3, R0, #99",
				"SKIP:",
				"ADDI R4, R0, #7"));
		TomasuloSimulator s1 = new TomasuloSimulator(pBeqz, SimulationConfig.defaults(), LoadStoreMemoryUnit::new);
		while (!s1.isFinished()) s1.step();
		assertEquals(0.0, s1.registers().getValue("R3"), "BEQZ taken skips R3");
		assertEquals(7.0, s1.registers().getValue("R4"), "BEQZ reaches SKIP");

		ParsedProgram pNested = new AssemblyParser().parseLines(List.of(
				"ADDI R1, R0, #0",
				"ADDI R2, R0, #3",
				"LOOP:",
				"ADDI R1, R1, #1",
				"BEQ R1, R2, OUT",
				"BNEZ R1, LOOP",
				"OUT:",
				"ADDI R9, R0, #5"));
		TomasuloSimulator s2 = new TomasuloSimulator(pNested, SimulationConfig.defaults(), LoadStoreMemoryUnit::new);
		while (!s2.isFinished()) s2.step();
		assertEquals(3.0, s2.registers().getValue("R1"), "Two-branch loop R1 == 3");
		assertEquals(5.0, s2.registers().getValue("R9"), "Two-branch loop reaches OUT");
		passed++;
	}

	private static void testWrongPathOutOfBoundsAddressSafety() throws Exception {
		ParsedProgram prog = new AssemblyParser().parseLines(List.of(
				"ADDI R1, R0, #1008",
				"ADDI R2, R0, #1024",
				"LOOP:",
				"L.D F0, 0(R1)",
				"ADDI R1, R1, #8",
				"BNE R1, R2, LOOP",
				"ADDI R7, R0, #1"));
		TomasuloSimulator sim = new TomasuloSimulator(prog, SimulationConfig.defaults(), LoadStoreMemoryUnit::new);
		while (!sim.isFinished()) {
			sim.step();
		}
		assertEquals(1024.0, sim.registers().getValue("R1"), "Loop reached end of 1024-byte memory cleanly");
		assertEquals(1.0, sim.registers().getValue("R7"), "Post-loop instruction completed without crash");
		passed++;
	}

	private static void testStepBackDeterminism() throws Exception {
		ParsedProgram prog = new AssemblyParser().parseLines(List.of(
				"ADDI R1, R0, #0",
				"ADDI R2, R0, #16",
				"LOOP:",
				"ADDI R1, R1, #8",
				"BNE R1, R2, LOOP"));

		SimulationSession session = new SimulationSession(prog, SimulationConfig.defaults(), LoadStoreMemoryUnit::new);
		session.runToEnd();
		int totalCycles = session.current().cycle();
		int totalHits = session.current().branchPredictor().totalHits();
		int totalMisses = session.current().branchPredictor().totalMispredictions();

		session.goTo(4);
		assertEquals(4, session.current().cycle(), "Step back to cycle 4");
		session.runToEnd();
		assertEquals(totalCycles, session.current().cycle(), "Replay cycle count matches");
		assertEquals(totalHits, session.current().branchPredictor().totalHits(), "Replay hits match");
		assertEquals(totalMisses, session.current().branchPredictor().totalMispredictions(), "Replay misses match");
		assertEquals(16.0, session.current().registers().getValue("R1"), "R1 matches after replay");
		passed++;
	}

	private static void assertTrue(boolean cond, String msg) {
		if (!cond) throw new AssertionError("Assertion failed: " + msg);
	}

	private static void assertEquals(Object expected, Object actual, String msg) {
		if (!java.util.Objects.equals(expected, actual)) {
			throw new AssertionError(msg + " — expected: " + expected + ", actual: " + actual);
		}
	}

	private static void assertEquals(double expected, double actual, String msg) {
		if (Math.abs(expected - actual) > 1e-9) {
			throw new AssertionError(msg + " — expected: " + expected + ", actual: " + actual);
		}
	}
}
