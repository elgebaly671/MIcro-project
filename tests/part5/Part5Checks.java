package application;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

/**
 * Part 5 checks: the data cache and the regular pipeline. Plain Java, no test library.
 *
 * Run from the repository root (JDK 17 or newer):
 *   javac --release 17 -encoding UTF-8 -sourcepath Tomasulo/src -d out tests/part5/Part5Checks.java
 *   java -cp out application.Part5Checks
 */
public final class Part5Checks {

	private static int passed;

	public static void main(String[] args) throws Exception {
		cacheAddressing();
		cacheHitMissAndLatency();
		cacheLruEviction();
		cacheTwoBlockAccess();
		cacheWriteAllocate();
		pipelineMatchesPa7();
		pipelineDivIsPipelined();
		pipelineLoadUseStall();
		pipelineAssignmentLoop();
		pipelineStepBack();
		tomasuloUsesRealCache();
		tomasuloSmallCacheEvicts();
		System.out.println("\nALL " + passed + " PART 5 CHECKS PASSED");
	}

	// ------------------------------------------------------------------ cache

	private static void cacheAddressing() {
		LruDataCache c = new LruDataCache(64, 16, 1, 6);
		check(c.lineCount() == 4, "64-byte cache with 16-byte blocks has 4 lines");
		check(c.tagOf(40) == 2 && c.offsetOf(40) == 8, "address 40 -> block (tag) 2, offset 8");
		check(c.lines().stream().noneMatch(LruDataCache.LineView::valid), "cache starts empty");
	}

	private static void cacheHitMissAndLatency() {
		LruDataCache c = new LruDataCache(64, 16, 2, 5);
		DataCache.Access first = c.access(0, 8, false);
		check(!first.hit() && first.latency() == 7, "first access misses: hit 2 + penalty 5 = 7 cycles");
		DataCache.Access second = c.access(8, 8, false);
		check(second.hit() && second.latency() == 2, "same 16-byte block hits in 2 cycles");
		check(c.hits() == 1 && c.misses() == 1, "counts 1 hit and 1 miss");
	}

	private static void cacheLruEviction() {
		LruDataCache c = new LruDataCache(32, 16, 1, 4); // 2 lines
		c.access(0, 8, false);  // block 0 miss
		c.access(16, 8, false); // block 1 miss
		c.access(0, 8, false);  // block 0 hit, now block 1 is least recently used
		c.access(32, 8, false); // block 2 miss: evicts block 1
		check(c.lastAccess().evictedTags().equals(List.of(1)), "LRU evicts block 1, not the recently used block 0");
		check(c.wouldHit(0, 8) && !c.wouldHit(16, 8) && c.wouldHit(32, 8), "cache now holds blocks 0 and 2");
		check(c.evictions() == 1 && c.misses() == 3 && c.hits() == 1, "3 misses, 1 hit, 1 eviction");
	}

	private static void cacheTwoBlockAccess() {
		LruDataCache c = new LruDataCache(64, 8, 1, 3);
		DataCache.Access a = c.access(4, 8, false); // bytes 4..11 = blocks 0 and 1
		check(!a.hit() && c.misses() == 1, "a double spanning two blocks is one access and one miss");
		check(c.wouldHit(0, 8) && c.wouldHit(8, 8), "both blocks were brought in");
	}

	private static void cacheWriteAllocate() {
		LruDataCache c = new LruDataCache(64, 16, 1, 6);
		check(!c.access(16, 8, true).hit(), "store to an absent block misses");
		check(c.access(24, 8, false).hit(), "write-allocate: a load from that block now hits");
	}

	// ------------------------------------------------------------------ regular pipeline

	/** Practice Assignment 7 (a), every cell of the official table. */
	private static void pipelineMatchesPa7() throws Exception {
		SimulationConfig config = new SimulationConfig();
		config.fpAddLatency = 4;
		config.fpMulLatency = 6;
		RegularPipeline p = run("pa7_pipeline.txt", config, Memory::new);
		check(p.isFinished() && p.cycle() == 26, "PA7 (a) finishes in 26 cycles (got " + p.cycle() + ")");

		String[][] expected = {
				{ "1", "IF ID 1 2 3 4 5 6 M W" },
				{ "2", "IF ID - - - - - 1 2 3 4 M W" },
				{ "3", "IF - - - - - ID 1 2 3 4 M W" },
				{ "9", "IF ID 1 2 3 4 M W" },
				{ "10", "IF ID - - - 1 2 3 4 5 6 M W" },
				{ "11", "IF - - - ID - - - - - 1 2 3 4 M W" }, };
		List<RegularPipeline.TimingRow> rows = p.timingRows();
		for (int i = 0; i < expected.length; i++) {
			int start = Integer.parseInt(expected[i][0]);
			String[] cells = expected[i][1].split(" ");
			StringBuilder got = new StringBuilder();
			for (int k = 0; k < cells.length; k++)
				got.append(k == 0 ? "" : " ").append(rows.get(i).cell(start + k));
			check(got.toString().equals(expected[i][1]) && rows.get(i).cell(start - 1).isEmpty(),
					"PA7 (a) row " + (i + 1) + " " + rows.get(i).instruction() + ": " + got);
		}
	}

	private static void pipelineDivIsPipelined() throws Exception {
		SimulationConfig config = new SimulationConfig();
		config.fpDivLatency = 8;
		RegularPipeline p = run(List.of("DIV.D F0, F2, F4", "DIV.D F6, F8, F10"), config, Memory::new);
		List<RegularPipeline.TimingRow> rows = p.timingRows();
		check(rows.get(0).cell(3).equals("1") && rows.get(1).cell(4).equals("1"),
				"two independent DIV.D start EX in consecutive cycles (3 and 4)");
	}

	private static void pipelineLoadUseStall() throws Exception {
		SimulationConfig config = new SimulationConfig();
		config.cacheHitLatency = 1;
		config.cacheMissPenalty = 3;
		RegularPipeline p = run(List.of("L.D F0, 0(R0)", "ADD.D F2, F0, F0"), config, () -> {
			Memory m = new Memory();
			m.writeDouble(0, 1.5);
			return m;
		});
		List<RegularPipeline.TimingRow> rows = p.timingRows();
		// L.D: IF 1, ID 2, EX 3, MEM 4-7 (miss: 1 + 3), WB 8. ADD.D may start EX in 8.
		check(rows.get(0).cell(4).equals("M1") && rows.get(0).cell(7).equals("M4"), "load miss stays 4 cycles in MEM");
		check(rows.get(1).cell(7).equals("-") && rows.get(1).cell(8).equals("1"),
				"dependent ADD.D waits in ID until the load leaves MEM, starts EX in 8");
		check(p.fpRegister(2) == 3.0, "F2 = 1.5 + 1.5 = 3");
	}

	private static void pipelineAssignmentLoop() throws Exception {
		SimulationConfig config = loopConfig();
		RegularPipeline p = run("assignment_loop.txt", config, Part5Checks::loopMemory);
		check(p.isFinished(), "assignment loop finishes (" + p.stopReason() + ")");
		double[] want = { 9, 5, 7, 13 };
		for (int i = 0; i < 4; i++)
			check(p.memory().readDouble(i * 8) == want[i], "memory[" + (i * 8) + "] = " + want[i]);
		check(p.intRegister(1) == 32, "R1 ends at 32");
		check(p.cache().misses() == 2 && p.cache().hits() == 6,
				"16-byte blocks: 2 misses (blocks 0 and 1), 6 hits (got " + p.cache().misses() + "/" + p.cache().hits() + ")");
		long branches = p.timingRows().stream().filter(r -> r.instruction().startsWith("BNE")).count();
		check(branches == 4, "the loop body runs 4 times");
	}

	private static void pipelineStepBack() throws Exception {
		ParsedProgram program = parse(read("assignment_loop.txt"));
		PipelineSession session = new PipelineSession(program, loopConfig(), Part5Checks::loopMemory);
		for (int i = 0; i < 20; i++)
			session.stepForward();
		String at20 = snapshot(session.current());
		session.stepForward();
		session.stepBack();
		check(snapshot(session.current()).equals(at20), "Step Back returns exactly to cycle 20");
	}

	// ------------------------------------------------------------------ Tomasulo with the real cache

	private static void tomasuloUsesRealCache() throws Exception {
		SimulationSession s = tomasuloLoop(loopConfig());
		TomasuloSimulator sim = s.current();
		LoadStoreMemoryUnit unit = (LoadStoreMemoryUnit) sim.memoryUnit();
		double[] want = { 9, 5, 7, 13 };
		boolean ok = true;
		for (int i = 0; i < 4; i++)
			ok &= unit.getMemory().readDouble(i * 8) == want[i];
		check(sim.isFinished() && ok, "Tomasulo loop with the LRU cache gives 9, 5, 7, 13");
		check(unit.getCache().misses() == 2 && unit.getCache().hits() == 6,
				"Tomasulo: 2 misses, 6 hits (got " + unit.getCache().misses() + "/" + unit.getCache().hits() + ")");
	}

	private static void tomasuloSmallCacheEvicts() throws Exception {
		SimulationConfig config = loopConfig();
		config.cacheSizeBytes = 16; // one line: blocks 0 and 1 keep evicting each other
		SimulationSession s = tomasuloLoop(config);
		LoadStoreMemoryUnit unit = (LoadStoreMemoryUnit) s.current().memoryUnit();
		check(s.current().isFinished() && unit.getCache().evictions() > 0 && unit.getCache().misses() > 2,
				"Tomasulo with a 1-line cache evicts (" + unit.getCache().evictions() + " evictions, "
						+ unit.getCache().misses() + " misses)");
	}

	private static SimulationSession tomasuloLoop(SimulationConfig config) throws Exception {
		MemoryUnit.Factory factory = (cfg, regs) -> {
			LoadStoreMemoryUnit unit = new LoadStoreMemoryUnit(cfg, regs);
			double[] values = { 4, 2, 3, 6 };
			for (int i = 0; i < values.length; i++)
				unit.getMemory().writeDouble(i * 8, values[i]);
			return unit;
		};
		SimulationSession s = new SimulationSession(parse(read("assignment_loop.txt")), config, factory);
		s.runToEnd();
		return s;
	}

	// ------------------------------------------------------------------ helpers

	private static SimulationConfig loopConfig() {
		SimulationConfig config = new SimulationConfig();
		config.cacheSizeBytes = 64;
		config.blockSizeBytes = 16;
		config.setInitialRegister("F4", 2);
		config.setInitialRegister("F6", 1);
		return config;
	}

	private static Memory loopMemory() {
		Memory m = new Memory();
		double[] values = { 4, 2, 3, 6 };
		for (int i = 0; i < values.length; i++)
			m.writeDouble(i * 8, values[i]);
		return m;
	}

	private static String snapshot(RegularPipeline p) {
		StringBuilder sb = new StringBuilder("cycle " + p.cycle() + " pc " + p.pc());
		for (RegularPipeline.TimingRow r : p.timingRows())
			sb.append('\n').append(r.id()).append(r.cells()).append(r.stage());
		for (int i = 0; i < 32; i++)
			sb.append(' ').append(p.intRegister(i)).append('/').append(p.fpRegister(i));
		for (int a = 0; a < 32; a += 8)
			sb.append(' ').append(p.memory().readDouble(a));
		sb.append(p.cache().lines()).append(p.cache().hits()).append('/').append(p.cache().misses());
		return sb.toString();
	}

	private static RegularPipeline run(String file, SimulationConfig config, Supplier<Memory> memory) throws Exception {
		return run(read(file), config, memory);
	}

	private static RegularPipeline run(List<String> code, SimulationConfig config, Supplier<Memory> memory)
			throws Exception {
		PipelineSession session = new PipelineSession(parse(code), config, memory);
		session.runToEnd();
		return session.current();
	}

	private static ParsedProgram parse(List<String> code) throws ParseException {
		return new AssemblyParser().parseLines(code);
	}

	private static List<String> read(String name) throws IOException {
		return Files.readAllLines(Path.of("tests", "part5", name));
	}

	private static void check(boolean ok, String what) {
		if (!ok)
			throw new AssertionError("FAILED: " + what);
		passed++;
		System.out.println("PASS  " + what);
	}
}
