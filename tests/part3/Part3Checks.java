package application;

import java.nio.file.Path;
import java.util.List;

/** Person 3 checks: clock order, CDB arbitration, step back, config. Run from the repository root. */
public final class Part3Checks {

	public static void main(String[] args) throws Exception {
		checkPracticeAssignment7();
		checkOldestFirstPolicy();
		checkStepBackReplaysExactly();
		checkLoopWithBranch();
		checkMissingMemoryUnitStops();
		checkConfigValidation();
		checkRegisterInput();
		System.out.println("Part 3 checks passed.");
	}

	/** PA7 (b): every Issue / Execute / Write cycle must match the official solution. */
	private static void checkPracticeAssignment7() throws Exception {
		SimulationConfig config = pa7Config();
		SimulationSession session = new SimulationSession(parseFile("tests/part3/pa7_tomasulo.txt"), config, null);
		session.runToEnd();
		TomasuloSimulator sim = session.current();

		int[][] expected = { // issue, exec start, exec end, write
				{ 1, 2, 7, 8 }, // MUL.D F3, F1, F2
				{ 2, 9, 12, 13 }, // ADD.D F5, F3, F4
				{ 3, 4, 7, 9 }, // ADD.D F7, F2, F6
				{ 4, 5, 8, 10 }, // ADD.D F10, F8, F9
				{ 5, 11, 16, 17 }, // MUL.D F11, F7, F10
				{ 10, 18, 21, 22 } }; // ADD.D F5, F5, F11
		List<TomasuloSimulator.TimingRow> rows = sim.timingRows();
		require(rows.size() == 6, "All six instructions issued");
		for (int i = 0; i < 6; i++) {
			TomasuloSimulator.TimingRow r = rows.get(i);
			int[] got = { r.issue(), r.execStart(), r.execEnd(), r.write() };
			require(java.util.Arrays.equals(got, expected[i]),
					"PA7 row " + (i + 1) + " " + r.instruction() + ": expected "
							+ java.util.Arrays.toString(expected[i]) + " got " + java.util.Arrays.toString(got));
		}
		require(sim.cycle() == 22 && sim.stopReason().equals("Finished in 22 cycles."), "PA7 takes 22 cycles");
		require(rows.get(5).unit().equals("A2"), "The stalled ADD reuses A2, freed in cycle 9");

		// Cycle 8: M1 and A2 both finished. M1 wins because publishing it lets A1 start.
		CommonDataBus.Decision c8 = sim.reports().get(7).cdb();
		require(c8.candidates().size() == 2 && c8.winner().tag().equals("M1"), "Cycle 8: M1 beats A2");
		require(c8.wakes().get("M1") == 1 && c8.wakes().get("A2") == 0, "Cycle 8: M1 wakes A1, A2 wakes nobody");
		// Cycle 9: A2 and A3 both wake nobody (M2 needs both). A2 was ready earlier (cycle 8).
		CommonDataBus.Decision c9 = sim.reports().get(8).cdb();
		require(c9.winner().tag().equals("A2") && c9.losers().get(0).tag().equals("A3"), "Cycle 9: A2 beats A3");
		require(c9.reason().contains("ready since cycle 8"), "Cycle 9 reason names the earlier ready cycle");

		// Values: F1=2, F2=3, F4=4, F6=5, F8=6, F9=7 -> F3=6, F5=(6+4)+(3+5)*(6+7)=114
		require(sim.registers().getValue("F3") == 6, "F3 = F1*F2");
		require(sim.registers().getValue("F11") == 104, "F11 = F7*F10");
		require(sim.registers().getValue("F5") == 114, "F5 = (F3+F4) + F11");
		require(sim.registers().getProducerTag("F5") == null, "No register still waits after the run");
	}

	/** Two results ready in the same cycle; only the younger one wakes a waiting instruction. */
	private static void checkOldestFirstPolicy() throws Exception {
		ParsedProgram program = parse("MUL.D F2, F4, F6", "ADD.D F8, F4, F6", "ADD.D F10, F8, F8");
		SimulationConfig config = SimulationConfig.defaults();
		config.fpMulLatency = 3; // issue 1, exec 2-4, ready 5
		config.fpAddLatency = 2; // issue 2, exec 3-4, ready 5
		config.setInitialRegisters("F4 = 1, F6 = 2");

		config.cdbPolicy = SimulationConfig.CdbPolicy.UNBLOCK_FIRST;
		CommonDataBus.Decision unblock = decisionAt(program, config, 5);
		require(unblock.winner().tag().equals("A1"), "Unblock-first: the ADD feeding the third instruction wins");

		config.cdbPolicy = SimulationConfig.CdbPolicy.OLDEST_FIRST;
		CommonDataBus.Decision oldest = decisionAt(program, config, 5);
		require(oldest.winner().tag().equals("M1"), "Oldest-first: same ready cycle, older MUL wins");
		require(oldest.reason().contains("oldest instruction"), "Reason explains the program-order tie break");
	}

	private static CommonDataBus.Decision decisionAt(ParsedProgram program, SimulationConfig config, int cycle) {
		SimulationSession session = new SimulationSession(program, config, null);
		session.goTo(cycle);
		return session.current().lastReport().cdb();
	}

	/** Step Back must give exactly the state of running one cycle less. */
	private static void checkStepBackReplaysExactly() throws Exception {
		ParsedProgram program = parseFile("tests/part3/pa7_tomasulo.txt");
		SimulationSession session = new SimulationSession(program, pa7Config(), null);
		session.goTo(12);
		session.stepBack();
		SimulationSession direct = new SimulationSession(program, pa7Config(), null);
		direct.goTo(11);
		require(session.current().cycle() == 11, "Step back lands on cycle 11");
		require(session.current().timingRows().equals(direct.current().timingRows()), "Same timing table");
		require(session.current().registers().rows().equals(direct.current().registers().rows()), "Same registers");
		require(session.current().stations().rows().equals(direct.current().stations().rows()), "Same stations");
		session.goTo(0);
		require(!session.stepBack(), "Cannot step back before cycle 0");
	}

	/** Integer loop with a taken branch: fetch waits for the branch, then follows it. */
	private static void checkLoopWithBranch() throws Exception {
		SimulationConfig config = SimulationConfig.defaults();
		config.setInitialRegisters("F2 = 12, F4 = 3, F6 = 2");
		config.fpAddLatency = 2;
		config.fpMulLatency = 4;
		config.fpDivLatency = 8;
		SimulationSession session = new SimulationSession(parseFile("tests/part2/renaming_demo.txt"), config, null);
		session.runToEnd();
		TomasuloSimulator sim = session.current();
		require(sim.stopReason().startsWith("Finished"), "Loop finishes: " + sim.stopReason());
		RegisterFiles r = sim.registers();
		require(r.getValue("R1") == 0 && r.getValue("F2") == 1 && r.getValue("F8") == 5 && r.getValue("F10") == 6
				&& r.getValue("F12") == 11, "Loop produces the Part 2 demo values");
		long branches = sim.timingRows().stream().filter(row -> row.instruction().startsWith("BNEZ")).count();
		require(branches == 2, "BNEZ runs twice (taken once, then falls through)");
		require(sim.timingRows().stream().anyMatch(row -> row.status().equals("Taken"))
				&& sim.timingRows().stream().anyMatch(row -> row.status().equals("Not taken")), "Branch outcomes shown");
	}

	/** Without Part 4, a load must stop the run with a clear message instead of looping forever. */
	private static void checkMissingMemoryUnitStops() throws Exception {
		SimulationSession session = new SimulationSession(
				parse("ADDI R1, R0, #8", "L.D F0, 0(R1)", "ADD.D F2, F0, F0"), SimulationConfig.defaults(), null);
		session.runToEnd();
		TomasuloSimulator sim = session.current();
		require(sim.stopReason().contains("load/store buffers"), "Explains that Part 4 is missing");
		require(sim.registers().getValue("R1") == 8, "Instructions before the load still finish");
		require(sim.cycle() < 10, "Stops quickly");
	}

	private static void checkConfigValidation() {
		SimulationConfig c = SimulationConfig.defaults();
		require(c.validate().isEmpty(), "Defaults are valid");
		c.blockSizeBytes = 12;
		require(c.validate().stream().anyMatch(e -> e.contains("power of 2")), "Block size must be a power of 2");
		c.blockSizeBytes = 16;
		c.cacheSizeBytes = 40;
		require(c.validate().stream().anyMatch(e -> e.contains("multiple")), "Cache must hold whole blocks");
		c.cacheSizeBytes = 64;
		c.fpAddStations = 0;
		require(c.validate().stream().anyMatch(e -> e.contains("FP add/sub stations")), "Sizes must be positive");
		c.fpAddStations = 3;
		require(c.cacheBlocks() == 4, "64-byte cache with 16-byte blocks holds 4 blocks");
		try {
			new SimulationSession(parse("ADDI R1, R0, #1"), withZeroQueue(), null);
			require(false, "Invalid config is rejected before running");
		} catch (IllegalArgumentException expected) {
			// ok
		} catch (ParseException e) {
			throw new AssertionError(e);
		}
	}

	private static SimulationConfig withZeroQueue() {
		SimulationConfig c = SimulationConfig.defaults();
		c.queueSize = 0;
		return c;
	}

	private static void checkRegisterInput() {
		SimulationConfig c = SimulationConfig.defaults();
		c.setInitialRegisters("; loop bounds\nR1 = 80\nF2 = 1.33, f4=-2.5\n");
		require(c.initialRegisters().get("R1") == 80 && c.initialRegisters().get("F2") == 1.33
				&& c.initialRegisters().get("F4") == -2.5, "Reads one value per line or comma, any case");
		for (String bad : List.of("R1 = 1.5", "R0 = 5", "X3 = 1", "R1 80")) {
			try {
				c.setInitialRegisters(bad);
				require(false, "Rejects '" + bad + "'");
			} catch (IllegalArgumentException expected) {
				require(c.initialRegisters().get("R1") == 80, "A rejected input keeps the previous values");
			}
		}
		RegisterFiles files = new RegisterFiles();
		c.applyTo(files);
		require(files.getValue("R1") == 80 && files.getValue("F4") == -2.5, "Values reach the register file");
		require(c.initialRegistersAsText().startsWith("R1 = 80\nF2 = 1.33"), "Text form lists integers first");
	}

	private static SimulationConfig pa7Config() {
		SimulationConfig config = SimulationConfig.defaults();
		config.fpAddLatency = 4;
		config.fpMulLatency = 6;
		config.fpAddStations = 3;
		config.fpMulStations = 2;
		config.setInitialRegisters("F1 = 2, F2 = 3, F4 = 4, F6 = 5, F8 = 6, F9 = 7");
		return config;
	}

	private static ParsedProgram parse(String... lines) throws ParseException {
		return new AssemblyParser().parseLines(List.of(lines));
	}

	private static ParsedProgram parseFile(String path) throws Exception {
		return new AssemblyParser().parseFile(Path.of(path));
	}

	private static void require(boolean condition, String description) {
		if (!condition)
			throw new AssertionError(description);
	}
}
