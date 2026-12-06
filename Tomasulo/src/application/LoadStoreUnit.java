package application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * Load buffers + store buffers + data memory (Person 4).
 *
 * Per-cycle protocol for the main clock loop (Person 3), in this order:
 *   1. dispatch(inst, cycle)          - issue (through ExecutionUnitDispatcher)
 *   2. executeStep(cycle)             - compute addresses, start/continue memory accesses, stores write memory
 *   3. getCdbRequests(cycle)          - finished loads that want the bus
 *   4. onCdbGranted(tag, cycle)       - for the load that won the bus (frees the buffer)
 *   5. receiveBroadcast(tag, v, cycle)- for EVERY broadcast, so waiting buffers capture operands
 *
 * Timing rules:
 * - A buffer issued in cycle t computes its address in cycle t+1 at the earliest.
 * - An operand captured from the CDB in cycle w is usable from cycle w+1.
 * - The memory access takes the latency returned by the cache (hit latency, or hit latency + miss penalty).
 * - A load reads memory in its last execute cycle e and asks for the CDB from cycle e+1.
 * - A store needs no CDB: it writes memory in cycle e+1 (its "write" cycle) and frees its buffer then.
 *
 * Address clash rules (byte ranges [address, address+size) are compared, so an SD to 0 and an LW to 4 clash):
 * - A load may not start while an OLDER store has an unknown address or an overlapping address
 *   (RAW through memory). It waits until the cycle after that store has written memory.
 * - A store may not start while an OLDER store has an unknown or overlapping address (WAW through memory),
 *   or an OLDER load has an unknown or overlapping address and has not finished reading (WAR through memory).
 * - Loads never block other loads.
 * "Older" = smaller dynamic instruction id (ids are given in fetch order by the instruction queue).
 */
public class LoadStoreUnit implements ExecutionUnitDispatcher {

	private final List<LoadStoreEntry> loadBuffers = new ArrayList<>();
	private final List<LoadStoreEntry> storeBuffers = new ArrayList<>();
	private final Memory memory;

	private RegisterFileAccess registers;
	private DataCache cache;

	/** Person 6 hook: may this instruction start its memory access yet? (e.g. false while an older branch is unresolved). */
	private Predicate<Instruction> mayExecute = inst -> true;

	public LoadStoreUnit(int loadBufferCount, int storeBufferCount, Memory memory, RegisterFileAccess registers,
			DataCache cache) {
		if (loadBufferCount < 1 || storeBufferCount < 1)
			throw new IllegalArgumentException("Need at least one load buffer and one store buffer");
		for (int i = 1; i <= loadBufferCount; i++)
			loadBuffers.add(new LoadStoreEntry("L" + i, false));
		for (int i = 1; i <= storeBufferCount; i++)
			storeBuffers.add(new LoadStoreEntry("S" + i, true));
		this.memory = memory;
		this.registers = registers;
		this.cache = cache;
	}

	/**
	 * Deep copy for Step Back: buffers and memory are copied. The register file, cache and
	 * branch hook are shared references; call attach(...) to point the copy at restored ones.
	 */
	public LoadStoreUnit(LoadStoreUnit other) {
		for (LoadStoreEntry e : other.loadBuffers)
			loadBuffers.add(new LoadStoreEntry(e));
		for (LoadStoreEntry e : other.storeBuffers)
			storeBuffers.add(new LoadStoreEntry(e));
		this.memory = new Memory(other.memory);
		this.registers = other.registers;
		this.cache = other.cache;
		this.mayExecute = other.mayExecute;
	}

	public void attach(RegisterFileAccess registers, DataCache cache) {
		this.registers = registers;
		this.cache = cache;
	}

	public void setExecutionPermit(Predicate<Instruction> mayExecute) {
		this.mayExecute = (mayExecute == null) ? inst -> true : mayExecute;
	}

	// ------------------------------------------------------------------ Issue

	@Override
	public boolean hasFreeSlot(StationType type) {
		if (type == StationType.LOAD)
			return findFree(loadBuffers) != null;
		if (type == StationType.STORE)
			return findFree(storeBuffers) != null;
		return false;
	}

	@Override
	public String dispatch(Instruction inst, int currentCycle) {
		StationType type = inst.opcode.getStationType();
		if (type != StationType.LOAD && type != StationType.STORE)
			throw new IllegalArgumentException("LoadStoreUnit cannot accept " + inst.opcode);

		LoadStoreEntry e = findFree(type == StationType.LOAD ? loadBuffers : storeBuffers);
		if (e == null)
			throw new IllegalStateException("No free " + type + " buffer (call hasFreeSlot first)");

		e.inst = inst;
		inst.issueCycle = currentCycle;
		e.size = Memory.accessSize(inst.opcode);
		e.state = LoadStoreEntry.State.WAITING_ADDRESS;

		// Read the base register BEFORE renaming the destination, so "LW R1, 0(R1)" uses the old R1.
		String baseTag = registers.getProducerTag(inst.src1);
		if (baseTag == null) {
			e.vBase = registers.getValue(inst.src1);
			e.baseReadyCycle = currentCycle;
		} else {
			e.qBase = baseTag;
		}

		if (e.isStore) {
			String valueTag = registers.getProducerTag(inst.src2);
			if (valueTag == null) {
				e.vValue = registers.getValue(inst.src2);
				e.valueReadyCycle = currentCycle;
			} else {
				e.qValue = valueTag;
			}
		} else {
			registers.setProducerTag(inst.dest, e.tag);
		}
		return e.tag;
	}

	// ------------------------------------------------------------------ Execute

	public void executeStep(int cycle) {
		List<LoadStoreEntry> ordered = busyInProgramOrder();

		// Phase A1: compute addresses whose base value is now available.
		for (LoadStoreEntry e : ordered) {
			e.waitReason = null;
			if (e.state != LoadStoreEntry.State.WAITING_ADDRESS)
				continue;
			if (e.qBase != null) {
				e.waitReason = "waiting for " + e.inst.src1 + " from " + e.qBase;
			} else if (e.inst.issueCycle >= cycle || e.baseReadyCycle >= cycle) {
				e.waitReason = "address next cycle";
			} else {
				int addr = (int) ((long) e.vBase + e.inst.immediate);
				if (addr < 0 || addr + e.size > memory.size()) {
					throw new IllegalStateException("'" + e.inst.rawText + "' accesses address " + addr
							+ ", outside memory 0.." + (memory.size() - 1));
				}
				e.address = addr;
				e.state = LoadStoreEntry.State.ADDRESS_READY;
			}
		}

		// Phase A2: decide which entries may start their memory access this cycle
		// (decided against the state at the start of the cycle).
		List<LoadStoreEntry> toStart = new ArrayList<>();
		for (LoadStoreEntry e : ordered) {
			if (e.state != LoadStoreEntry.State.ADDRESS_READY)
				continue;
			if (e.isStore && e.qValue != null) {
				e.waitReason = "waiting for " + e.inst.src2 + " from " + e.qValue;
				continue;
			}
			if (e.isStore && e.valueReadyCycle >= cycle) {
				e.waitReason = "value usable next cycle";
				continue;
			}
			if (!mayExecute.test(e.inst)) {
				e.waitReason = "waiting for branch";
				continue;
			}
			String blocker = findBlocker(e, ordered);
			if (blocker != null) {
				e.waitReason = "address clash with " + blocker;
				continue;
			}
			toStart.add(e);
		}

		// Phase B: progress accesses already in flight, and let finished stores write memory.
		for (LoadStoreEntry e : ordered) {
			if (e.state == LoadStoreEntry.State.WAITING_COMMIT) {
				memory.store(e.inst.opcode, e.address, e.vValue);
				e.inst.writeBackCycle = cycle;
				e.clear();
			} else if (e.state == LoadStoreEntry.State.EXECUTING) {
				e.cyclesLeft--;
				if (e.cyclesLeft == 0)
					finishAccess(e, cycle);
			}
		}

		// Phase C: start new accesses (this cycle counts as their first execute cycle).
		for (LoadStoreEntry e : toStart) {
			DataCache.Access access = cache.access(e.address, e.size, e.isStore);
			e.accessLatency = Math.max(1, access.latency());
			e.cacheHit = access.hit();
			e.cyclesLeft = e.accessLatency;
			e.inst.execStartCycle = cycle;
			e.state = LoadStoreEntry.State.EXECUTING;
			e.cyclesLeft--;
			if (e.cyclesLeft == 0)
				finishAccess(e, cycle);
		}
	}

	private void finishAccess(LoadStoreEntry e, int cycle) {
		e.inst.execEndCycle = cycle;
		if (e.isStore) {
			e.state = LoadStoreEntry.State.WAITING_COMMIT;
		} else {
			e.loadedValue = memory.load(e.inst.opcode, e.address);
			e.state = LoadStoreEntry.State.WAITING_CDB;
		}
	}

	/** Returns the tag of an older entry that prevents e from accessing memory, or null. */
	private String findBlocker(LoadStoreEntry e, List<LoadStoreEntry> ordered) {
		for (LoadStoreEntry older : ordered) {
			if (older.inst.id >= e.inst.id)
				break; // list is in program order: everything after this is younger
			if (!older.isStore && !e.isStore)
				continue; // load after load: no hazard
			if (!older.isStore && older.state == LoadStoreEntry.State.WAITING_CDB)
				continue; // older load already read memory, a younger store may go
			if (older.address == null)
				return older.tag + " (address unknown)";
			if (older.overlaps(e.address, e.size))
				return older.tag;
		}
		return null;
	}

	// ------------------------------------------------------------------ Write result (CDB)

	/** Loads that finished reading before this cycle and want to broadcast. */
	public List<CdbRequest> getCdbRequests(int cycle) {
		List<CdbRequest> requests = new ArrayList<>();
		for (LoadStoreEntry e : loadBuffers) {
			if (e.state == LoadStoreEntry.State.WAITING_CDB && e.inst.execEndCycle < cycle) {
				requests.add(new CdbRequest(e.tag, e.loadedValue, e.inst, e.inst.execEndCycle + 1));
			}
		}
		return requests;
	}

	/** The load with this tag won the bus this cycle: record the cycle and free its buffer. */
	public void onCdbGranted(String tag, int cycle) {
		for (LoadStoreEntry e : loadBuffers) {
			if (e.tag.equals(tag) && e.state == LoadStoreEntry.State.WAITING_CDB) {
				e.inst.writeBackCycle = cycle;
				e.clear();
				return;
			}
		}
		throw new IllegalArgumentException("No load waiting for the CDB with tag " + tag);
	}

	/** A result was broadcast on the CDB: every buffer waiting on that tag captures it. */
	public void receiveBroadcast(String tag, double value, int cycle) {
		for (LoadStoreEntry e : allEntries()) {
			if (!e.isBusy())
				continue;
			if (tag.equals(e.qBase)) {
				e.vBase = value;
				e.qBase = null;
				e.baseReadyCycle = cycle;
			}
			if (tag.equals(e.qValue)) {
				e.vValue = value;
				e.qValue = null;
				e.valueReadyCycle = cycle;
			}
		}
	}

	// ------------------------------------------------------------------ Branch flush (Person 6)

	/**
	 * Remove every load/store younger than the given instruction id (wrongly issued after a
	 * mispredicted branch). Returns the tags that were freed, so register status can be rolled back.
	 */
	public List<String> flushYoungerThan(int instructionId) {
		List<String> freed = new ArrayList<>();
		for (LoadStoreEntry e : allEntries()) {
			if (e.isBusy() && e.inst.id > instructionId) {
				freed.add(e.tag);
				e.clear();
			}
		}
		return freed;
	}

	// ------------------------------------------------------------------ Queries

	public List<LoadStoreEntry> getLoadBuffers() {
		return Collections.unmodifiableList(loadBuffers);
	}

	public List<LoadStoreEntry> getStoreBuffers() {
		return Collections.unmodifiableList(storeBuffers);
	}

	public Memory getMemory() {
		return memory;
	}

	/** True when no load or store is in flight. */
	public boolean isIdle() {
		for (LoadStoreEntry e : allEntries())
			if (e.isBusy())
				return false;
		return true;
	}

	/** Empty all buffers (memory is kept). */
	public void clearBuffers() {
		for (LoadStoreEntry e : allEntries())
			e.clear();
	}

	private List<LoadStoreEntry> allEntries() {
		List<LoadStoreEntry> all = new ArrayList<>(loadBuffers);
		all.addAll(storeBuffers);
		return all;
	}

	private List<LoadStoreEntry> busyInProgramOrder() {
		List<LoadStoreEntry> busy = new ArrayList<>();
		for (LoadStoreEntry e : allEntries())
			if (e.isBusy())
				busy.add(e);
		busy.sort(Comparator.comparingInt(e -> e.inst.id));
		return busy;
	}

	private static LoadStoreEntry findFree(List<LoadStoreEntry> buffers) {
		for (LoadStoreEntry e : buffers)
			if (!e.isBusy())
				return e;
		return null;
	}
}
