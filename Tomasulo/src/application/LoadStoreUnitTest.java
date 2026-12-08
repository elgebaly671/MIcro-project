package application;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Console tests for the load/store unit (Person 4). Run as a Java Application; no JavaFX needed.
 * Each test prints PASS/FAIL lines and a summary at the end.
 *
 * The small Harness plays the parts of Persons 1-3 in the same order as TomasuloSimulator:
 * issue (one per cycle, in order, stalling on issueStallReason), executeStep, then a single CDB
 * that goes to the oldest finished load.
 */
public class LoadStoreUnitTest {
	private static int passed = 0;
	private static int failed = 0;

	public static void main(String[] args) throws Exception {
		basicLoad();
		storeThenLoadSameAddress();
		storeThenLoadDifferentAddress();
		partialOverlapAndBigEndian();
		baseNotReadyStallsIssue();
		loadThenStoreSameAddress();
		lectureExampleAllSameAddress();
		loadIntoItsOwnBaseRegister();
		cacheMissThenHit();
		twoMemoryPortsOnly();
		preloadedMemory();
		flushYoungerInstructions();
		snapshotIsIndependent();

		System.out.println();
		System.out.println(failed == 0 ? "ALL " + passed + " CHECKS PASSED"
				: failed + " CHECK(S) FAILED, " + passed + " passed");
	}

	// ------------------------------------------------------------------ tests

	/** L.D with a 2-cycle hit: issue 1, execute 2-3, write 4. */
	static void basicLoad() throws Exception {
		Harness h = new Harness(2, 0, "L.D F0, 0(R1)");
		h.mem.writeDouble(0, 3.5);
		h.runUntilDone();
		Instruction ld = h.program.get(0);
		check("basic load: issue 1, exec 2-3, write 4", ld.issueCycle == 1 && ld.execStartCycle == 2
				&& ld.execEndCycle == 3 && ld.writeBackCycle == 4, ld);
		check("basic load: F0 = 3.5", h.regs.getValue("F0") == 3.5, h.regs.getValue("F0"));
	}

	/**
	 * RAW through memory (slide 30): the load is NOT issued while the older store to the same address is
	 * uncompleted. Store: issue 1, exec 2-3, writes memory and frees S1 in 4. Load issues in 5.
	 */
	static void storeThenLoadSameAddress() throws Exception {
		Harness h = new Harness(2, 0, "S.D F2, 0(R1)", "L.D F4, 0(R1)");
		h.regs.setValue("F2", 7.0);
		h.step(); // 1: S.D issues
		h.step(); // 2: L.D tries to issue
		check("RAW mem: load stalls at issue with a clash", h.lastStall != null && h.lastStall.contains("clash with S1"),
				h.lastStall);
		h.runUntilDone();
		Instruction sd = h.program.get(0), ld = h.program.get(1);
		check("RAW mem: store exec 2-3, writes memory in 4", sd.execStartCycle == 2 && sd.execEndCycle == 3
				&& sd.writeBackCycle == 4, sd);
		check("RAW mem: load issue 5, exec 6-7, write 8", ld.issueCycle == 5 && ld.execStartCycle == 6
				&& ld.execEndCycle == 7 && ld.writeBackCycle == 8, ld);
		check("RAW mem: load got the stored 7.0", h.regs.getValue("F4") == 7.0, h.regs.getValue("F4"));
	}

	/** Different addresses: no clash, the load issues right away and overlaps the store in time. */
	static void storeThenLoadDifferentAddress() throws Exception {
		Harness h = new Harness(2, 0, "S.D F2, 0(R1)", "L.D F4, 8(R1)");
		h.runUntilDone();
		Instruction ld = h.program.get(1);
		check("no clash: load issues in 2 and starts in 3", ld.issueCycle == 2 && ld.execStartCycle == 3, ld);
	}

	/** SD to bytes 0..7 and LW from bytes 4..7 overlap even though the start addresses differ. */
	static void partialOverlapAndBigEndian() throws Exception {
		Harness h = new Harness(2, 0, "SD R2, 0(R1)", "LW R3, 4(R1)");
		h.regs.setValue("R2", (double) ((1L << 32) + 5)); // high word 1, low word 5
		h.runUntilDone();
		Instruction lw = h.program.get(1);
		check("overlap: LW 4(R1) waits for SD 0(R1), issues in 5", lw.issueCycle == 5, lw);
		check("big-endian: high word 1 is at address 0", h.mem.readInt(0) == 1, h.mem.readInt(0));
		check("big-endian: LW from address 4 reads the low word 5", h.regs.getValue("R3") == 5,
				h.regs.getValue("R3"));
	}

	/**
	 * The address unit needs the base register at issue: while R1 is still being produced by A1,
	 * the S.D waits in the queue, and the L.D behind it waits too (in-order issue).
	 */
	static void baseNotReadyStallsIssue() throws Exception {
		Harness h = new Harness(2, 0, "S.D F2, 0(R1)", "L.D F4, 16(R5)");
		h.regs.setValue("F2", 7.0);
		h.regs.setProducerTag("R1", "A1"); // R1 is being produced by some ALU station
		h.step(); // 1
		check("base not ready: S.D stalls at issue", h.lastStall != null && h.lastStall.contains("R1"), h.lastStall);
		h.step(); // 2
		h.step(); // 3
		h.step(); // 4
		h.externalBroadcast("A1", 16); // end of cycle 4: R1 = 16, so the store targets address 16
		h.runUntilDone();
		Instruction sd = h.program.get(0), ld = h.program.get(1);
		check("base not ready: store issue 5, exec 6-7, writes 8", sd.issueCycle == 5 && sd.execStartCycle == 6
				&& sd.writeBackCycle == 8, sd);
		check("base not ready: load (same address 16) issue 9, exec 10-11, write 12", ld.issueCycle == 9
				&& ld.execStartCycle == 10 && ld.writeBackCycle == 12, ld);
		check("base not ready: load got 7.0", h.regs.getValue("F4") == 7.0, h.regs.getValue("F4"));
	}

	/** WAR through memory (slide 31): the store is not issued until the older load to the same address completes. */
	static void loadThenStoreSameAddress() throws Exception {
		Harness h = new Harness(2, 0, "L.D F0, 0(R1)", "S.D F2, 0(R1)");
		h.mem.writeDouble(0, 3.5);
		h.regs.setValue("F2", 7.0);
		h.runUntilDone();
		Instruction ld = h.program.get(0), sd = h.program.get(1);
		check("WAR mem: load writes on the CDB in 4", ld.writeBackCycle == 4, ld);
		check("WAR mem: store issues in 5, after the load completed", sd.issueCycle == 5 && sd.execStartCycle == 6, sd);
		check("WAR mem: load got the OLD value 3.5", h.regs.getValue("F0") == 3.5, h.regs.getValue("F0"));
		check("WAR mem: memory now holds 7.0", h.mem.readDouble(0) == 7.0, h.mem.readDouble(0));
	}

	/**
	 * The lecture's example (slides 26-31): R1=10, R2=8, R3=6, R4=4, so all four access address 20.
	 * Each one must wait for the previous one to complete, and the results must be as in program order.
	 */
	static void lectureExampleAllSameAddress() throws Exception {
		// The slides write LD/SD with F registers; in our parser that is L.D/S.D.
		Harness h = new Harness(2, 0, "L.D F0, 10(R1)", "S.D F1, 12(R2)", "L.D F2, 14(R3)", "S.D F3, 16(R4)");
		h.regs.setValue("R1", 10);
		h.regs.setValue("R2", 8);
		h.regs.setValue("R3", 6);
		h.regs.setValue("R4", 4);
		h.regs.setValue("F1", 111);
		h.regs.setValue("F3", 333);
		h.mem.writeDouble(20, 99);
		h.runUntilDone();
		List<Instruction> p = h.program;
		check("lecture: issue cycles 1, 5, 9, 13 (each waits for the previous)", p.get(0).issueCycle == 1
				&& p.get(1).issueCycle == 5 && p.get(2).issueCycle == 9 && p.get(3).issueCycle == 13,
				p.get(0).issueCycle + ", " + p.get(1).issueCycle + ", " + p.get(2).issueCycle + ", "
						+ p.get(3).issueCycle);
		check("lecture case 1 (no WAR): F0 got the OLD value 99", h.regs.getValue("F0") == 99, h.regs.getValue("F0"));
		check("lecture case 2 (no RAW): F2 got F1 = 111", h.regs.getValue("F2") == 111, h.regs.getValue("F2"));
		check("lecture case 3 (no WAW): memory ends with F3 = 333", h.mem.readDouble(20) == 333, h.mem.readDouble(20));
	}

	/** LW R1, 0(R1): the base must be read before R1 is renamed to L1. */
	static void loadIntoItsOwnBaseRegister() throws Exception {
		Harness h = new Harness(1, 0, "LW R1, 0(R1)");
		h.regs.setValue("R1", 8);
		h.mem.writeInt(8, 42);
		h.step();
		LoadStoreEntry l1 = h.lsu.getLoadBuffers().get(0);
		check("rename order: base 8 read, address 8", l1.vBase == 8 && l1.address == 8, l1.address);
		check("rename order: R1 now waits for L1", "L1".equals(h.regs.getProducerTag("R1")),
				h.regs.getProducerTag("R1"));
		h.runUntilDone();
		check("rename order: R1 = 42", h.regs.getValue("R1") == 42, h.regs.getValue("R1"));
	}

	/** First touch of a block misses (hit 1 + penalty 4 = 5 cycles), a different block misses too, a repeat hits. */
	static void cacheMissThenHit() throws Exception {
		Harness h = new Harness(1, 4, "L.D F0, 0(R1)", "L.D F2, 16(R1)", "L.D F4, 8(R1)");
		h.runUntilDone();
		Instruction a = h.program.get(0), b = h.program.get(1), c = h.program.get(2);
		check("cache: first load misses, exec 2-6 (1 + 4)", a.execStartCycle == 2 && a.execEndCycle == 6, a);
		check("cache: second load (other block) misses, exec 3-7", b.execStartCycle == 3 && b.execEndCycle == 7, b);
		check("cache: third load waits for a port, then hits block 0 (exec 7-7)",
				c.execStartCycle == 7 && c.execEndCycle == 7, c);
	}

	/** TA sheet: at most two memory operations at the same time, oldest first. */
	static void twoMemoryPortsOnly() throws Exception {
		Harness h = new Harness(3, 0, "L.D F0, 0(R1)", "L.D F2, 16(R1)", "L.D F4, 32(R1)");
		h.step(); // 1: L1 issues
		h.step(); // 2: L2 issues, L1 starts
		h.step(); // 3: L3 issues, L2 starts
		h.step(); // 4: L1 and L2 both accessing -> L3 must wait
		LoadStoreEntry l3 = h.lsu.getLoadBuffers().get(2);
		check("ports: third load waits for a memory port", l3.waitReason != null && l3.waitReason.contains("port"),
				l3.waitReason);
		h.runUntilDone();
		Instruction a = h.program.get(0), b = h.program.get(1), c = h.program.get(2);
		check("ports: L1 exec 2-4, L2 exec 3-5", a.execStartCycle == 2 && a.execEndCycle == 4 && b.execStartCycle == 3
				&& b.execEndCycle == 5, a + " / " + b);
		check("ports: L3 starts in 5, when L1's port is free", c.execStartCycle == 5, c);
	}

	/** TA sheet section 4: 4, 2, 3, 6, 5, 10, 7, 8, 9, 9 in addresses 0..79, stored as real binary doubles. */
	static void preloadedMemory() throws Exception {
		Memory m = new Memory();
		double[] want = { 4, 2, 3, 6, 5, 10, 7, 8, 9, 9 };
		boolean ok = true;
		for (int i = 0; i < want.length; i++)
			ok &= m.readDouble(i * 8) == want[i];
		check("preload: 10 doubles at 0, 8, ..., 72", ok, "");
		check("preload: address 80 is still 0", m.readLong(80) == 0, m.readLong(80));
		check("preload: 4.00 bytes are 40 10 00 00 00 00 00 00",
				bytes(m, 0).equals("40 10 00 00 00 00 00 00"), bytes(m, 0));

		// TA example: a store changes locations 16-23 from 3.00 to 6.00.
		Harness h = new Harness(new Memory(), 1, 0, "S.D F2, 16(R0)");
		h.regs.setValue("F2", 6.0);
		h.runUntilDone();
		check("store 6.00 into 16-23: value", h.mem.readDouble(16) == 6.0, h.mem.readDouble(16));
		check("store 6.00 into 16-23: bytes are 40 18 00 00 00 00 00 00",
				bytes(h.mem, 16).equals("40 18 00 00 00 00 00 00"), bytes(h.mem, 16));
	}

	/** Flushing everything younger than the first load frees the other two buffers. */
	static void flushYoungerInstructions() throws Exception {
		Harness h = new Harness(5, 0, "L.D F0, 0(R1)", "L.D F2, 8(R1)", "S.D F4, 16(R1)");
		h.step();
		h.step();
		h.step();
		List<String> freed = h.lsu.flushYoungerThan(h.program.get(0).id);
		check("flush: L2 and S1 freed", freed.containsAll(List.of("L2", "S1")) && freed.size() == 2, freed);
		check("flush: L1 still busy", h.lsu.getLoadBuffers().get(0).isBusy(), "");
	}

	/** Step Back copy must not change when the original keeps running. */
	static void snapshotIsIndependent() throws Exception {
		Harness h = new Harness(2, 0, "S.D F2, 0(R1)");
		h.regs.setValue("F2", 9.0);
		h.step();
		LoadStoreUnit saved = new LoadStoreUnit(h.lsu);
		h.runUntilDone();
		check("snapshot: copy still has S1 busy", saved.getStoreBuffers().get(0).isBusy(), "");
		check("snapshot: copy's memory untouched", saved.getMemory().readDouble(0) == 0.0,
				saved.getMemory().readDouble(0));
		check("snapshot: original memory written", h.mem.readDouble(0) == 9.0, h.mem.readDouble(0));
	}

	// ------------------------------------------------------------------ helpers

	private static String bytes(Memory m, int start) {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 8; i++)
			sb.append(i == 0 ? "" : " ").append(String.format("%02X", m.getByte(start + i)));
		return sb.toString();
	}

	private static void check(String name, boolean ok, Object actual) {
		if (ok) {
			passed++;
			System.out.println("PASS  " + name);
		} else {
			failed++;
			System.out.println("FAIL  " + name + "   (actual: " + describe(actual) + ")");
		}
	}

	private static String describe(Object o) {
		if (o instanceof Instruction i)
			return i.rawText + " issue=" + i.issueCycle + " exec=" + i.execStartCycle + "-" + i.execEndCycle + " write="
					+ i.writeBackCycle;
		return String.valueOf(o);
	}

	/** Plays the issue stage, the clock and a single CDB around the load/store unit. */
	static class Harness {
		final MockRegisterFile regs = new MockRegisterFile();
		final Memory mem;
		final LoadStoreUnit lsu;
		final List<Instruction> program = new ArrayList<>();
		int next = 0;
		int cycle = 0;
		/** Why the head could not issue in the last cycle, or null if it issued. */
		String lastStall;

		/** 256 zeroed bytes; hitLatency + missPenalty with 16-byte blocks (missPenalty 0 = always hitLatency). */
		Harness(int hitLatency, int missPenalty, String... lines) throws ParseException {
			this(new Memory(256), hitLatency, missPenalty, lines);
		}

		Harness(Memory memory, int hitLatency, int missPenalty, String... lines) throws ParseException {
			ParsedProgram parsed = new AssemblyParser().parseLines(Arrays.asList(lines));
			for (Instruction t : parsed.instructions)
				program.add(t.copyWithNewId(program.size() + 1));
			mem = memory;
			lsu = new LoadStoreUnit(3, 3, mem, regs, new MockDataCache(16, hitLatency, missPenalty));
		}

		void step() {
			cycle++;
			lastStall = null;
			if (next < program.size()) {
				Instruction inst = program.get(next);
				lastStall = lsu.issueStallReason(inst);
				if (lastStall == null) {
					lsu.dispatch(inst, cycle);
					next++;
				}
			}
			lsu.executeStep(cycle);
			List<CdbRequest> requests = lsu.getCdbRequests(cycle);
			if (!requests.isEmpty()) {
				CdbRequest winner = requests.stream().min(Comparator.comparingInt(r -> r.instruction().id)).get();
				lsu.onCdbGranted(winner.tag(), cycle);
				externalBroadcast(winner.tag(), winner.value());
			}
		}

		/** A result on the CDB in the current cycle (from the load unit or another station). */
		void externalBroadcast(String tag, double value) {
			lsu.receiveBroadcast(tag, value, cycle);
			regs.broadcast(tag, value);
		}

		void runUntilDone() {
			for (int guard = 0; guard < 200; guard++) {
				if (next >= program.size() && lsu.isIdle())
					return;
				step();
			}
			throw new IllegalStateException("Did not finish in 200 cycles");
		}
	}
}
