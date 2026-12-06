package application;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Console tests for the load/store unit (Person 4). Run as a Java Application in Eclipse;
 * no JavaFX needed. Each test prints PASS/FAIL lines and a summary at the end.
 *
 * The small Harness plays the parts of Persons 1-3: issues one instruction per cycle,
 * runs executeStep, and gives the single CDB to the oldest finished load.
 */
public class LoadStoreUnitTest {
	private static int passed = 0;
	private static int failed = 0;

	public static void main(String[] args) throws Exception {
		basicLoad();
		storeThenLoadSameAddress();
		storeThenLoadDifferentAddress();
		partialOverlapAndLittleEndian();
		unknownStoreAddressBlocksLoad();
		loadThenStoreSameAddress();
		loadIntoItsOwnBaseRegister();
		cacheMissThenHit();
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
		check("basic load: exec 2-3, write 4", ld.execStartCycle == 2 && ld.execEndCycle == 3 && ld.writeBackCycle == 4,
				ld);
		check("basic load: F0 = 3.5", h.regs.getValue("F0") == 3.5, h.regs.getValue("F0"));
	}

	/** RAW through memory: the load waits until the cycle after the store writes memory. */
	static void storeThenLoadSameAddress() throws Exception {
		Harness h = new Harness(2, 0, "S.D F2, 0(R1)", "L.D F4, 0(R1)");
		h.regs.setValue("F2", 7.0);
		h.runUntilDone();
		Instruction sd = h.program.get(0), ld = h.program.get(1);
		check("RAW mem: store exec 2-3, writes memory in 4", sd.execStartCycle == 2 && sd.execEndCycle == 3
				&& sd.writeBackCycle == 4, sd);
		check("RAW mem: load waits, exec 5-6, write 7", ld.execStartCycle == 5 && ld.execEndCycle == 6
				&& ld.writeBackCycle == 7, ld);
		check("RAW mem: load got the stored 7.0", h.regs.getValue("F4") == 7.0, h.regs.getValue("F4"));
	}

	/** Different addresses: no clash, the load overlaps the store in time. */
	static void storeThenLoadDifferentAddress() throws Exception {
		Harness h = new Harness(2, 0, "S.D F2, 0(R1)", "L.D F4, 8(R1)");
		h.runUntilDone();
		Instruction ld = h.program.get(1);
		check("no clash: load starts as soon as its address is known (cycle 3)", ld.execStartCycle == 3, ld);
	}

	/** SD to 0..7 and LW from 4..7 overlap even though the start addresses differ. */
	static void partialOverlapAndLittleEndian() throws Exception {
		Harness h = new Harness(2, 0, "SD R2, 0(R1)", "LW R3, 4(R1)");
		h.regs.setValue("R2", (double) ((1L << 32) + 5)); // high word 1, low word 5
		h.runUntilDone();
		Instruction lw = h.program.get(1);
		check("overlap: LW 4(R1) waits for SD 0(R1), exec starts 5", lw.execStartCycle == 5, lw);
		check("little-endian: low word at address 0 is 5", h.mem.readInt(0) == 5, h.mem.readInt(0));
		check("little-endian: LW from address 4 reads the high word 1", h.regs.getValue("R3") == 1,
				h.regs.getValue("R3"));
	}

	/** A load may not pass an older store whose address is still unknown. */
	static void unknownStoreAddressBlocksLoad() throws Exception {
		Harness h = new Harness(2, 0, "S.D F2, 0(R1)", "L.D F4, 16(R5)");
		h.regs.setValue("F2", 7.0);
		h.regs.setProducerTag("R1", "A1"); // R1 is being produced by some ALU station
		h.step(); // 1: S.D issues, waits for R1
		h.step(); // 2: L.D issues
		h.step(); // 3: L.D address = 16, but S1 address unknown
		LoadStoreEntry l1 = h.lsu.getLoadBuffers().get(0);
		check("unknown address: load blocked by S1", l1.waitReason != null && l1.waitReason.contains("S1"),
				l1.waitReason);
		h.step(); // 4
		h.externalBroadcast("A1", 16); // end of cycle 4: R1 = 16 arrives, so the store targets 16 too
		h.runUntilDone();
		Instruction sd = h.program.get(0), ld = h.program.get(1);
		check("unknown address: store exec 5-6, writes 7", sd.execStartCycle == 5 && sd.writeBackCycle == 7, sd);
		check("unknown address: load exec 8-9, write 10", ld.execStartCycle == 8 && ld.writeBackCycle == 10, ld);
		check("unknown address: load got 7.0", h.regs.getValue("F4") == 7.0, h.regs.getValue("F4"));
	}

	/** WAR through memory: the store waits until the older load has read the old value. */
	static void loadThenStoreSameAddress() throws Exception {
		Harness h = new Harness(2, 0, "L.D F0, 0(R1)", "S.D F2, 0(R1)");
		h.mem.writeDouble(0, 3.5);
		h.regs.setValue("F2", 7.0);
		h.runUntilDone();
		Instruction sd = h.program.get(1);
		check("WAR mem: store starts after the load read (cycle 4)", sd.execStartCycle == 4, sd);
		check("WAR mem: load got the OLD value 3.5", h.regs.getValue("F0") == 3.5, h.regs.getValue("F0"));
		check("WAR mem: memory now holds 7.0", h.mem.readDouble(0) == 7.0, h.mem.readDouble(0));
	}

	/** LW R1, 0(R1): the base must be read before R1 is renamed to L1. */
	static void loadIntoItsOwnBaseRegister() throws Exception {
		Harness h = new Harness(1, 0, "LW R1, 0(R1)");
		h.regs.setValue("R1", 8);
		h.mem.writeInt(8, 42);
		h.step();
		LoadStoreEntry l1 = h.lsu.getLoadBuffers().get(0);
		check("rename order: base captured as 8", l1.vBase == 8 && l1.qBase == null, l1.vBase);
		check("rename order: R1 now waits for L1", "L1".equals(h.regs.getProducerTag("R1")),
				h.regs.getProducerTag("R1"));
		h.runUntilDone();
		check("rename order: R1 = 42", h.regs.getValue("R1") == 42, h.regs.getValue("R1"));
	}

	/** First touch of a block misses (hit 1 + penalty 4 = 5 cycles), second access to it hits. */
	static void cacheMissThenHit() throws Exception {
		Harness h = new Harness(1, 4, "L.D F0, 0(R1)", "L.D F2, 8(R1)");
		h.runUntilDone();
		Instruction a = h.program.get(0), b = h.program.get(1);
		check("cache: first load misses, exec 2-6", a.execStartCycle == 2 && a.execEndCycle == 6, a);
		check("cache: second load (same 16-byte block) hits, exec 3-3", b.execStartCycle == 3 && b.execEndCycle == 3,
				b);
		check("cache: loads finish out of order (second writes first)", b.writeBackCycle < a.writeBackCycle,
				a.writeBackCycle + " vs " + b.writeBackCycle);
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
		final Memory mem = new Memory(256);
		final LoadStoreUnit lsu;
		final List<Instruction> program = new ArrayList<>();
		int next = 0;
		int cycle = 0;

		/** hitLatency + missPenalty with 16-byte blocks; missPenalty 0 makes every access take hitLatency. */
		Harness(int hitLatency, int missPenalty, String... lines) throws ParseException {
			ParsedProgram parsed = new AssemblyParser().parseLines(Arrays.asList(lines));
			for (Instruction t : parsed.instructions)
				program.add(t.copyWithNewId(program.size() + 1));
			lsu = new LoadStoreUnit(3, 3, mem, regs, new MockDataCache(16, hitLatency, missPenalty));
		}

		void step() {
			cycle++;
			if (next < program.size()) {
				Instruction inst = program.get(next);
				if (lsu.hasFreeSlot(inst.opcode.getStationType())) {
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
