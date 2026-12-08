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
 *   1. issueStallReason(inst) / dispatch(inst, cycle) - issue (through ExecutionUnitDispatcher)
 *   2. executeStep(cycle)             - start/continue memory accesses, stores write memory
 *   3. getCdbRequests(cycle)          - finished loads that want the bus
 *   4. onCdbGranted(tag, cycle)       - for the load that won the bus (frees the buffer)
 *   5. receiveBroadcast(tag, v, cycle)- for EVERY broadcast, so stores waiting for their value capture it
 *
 * Address clashes (Lecture 13 part 2, slides 30-34):
 * - The address unit computes the effective address (offset + base) BEFORE the instruction enters a buffer,
 *   in program order. So the base register must be ready at issue; if it is not, the instruction waits in
 *   the instruction queue.
 * - A LOAD is not issued while an uncompleted store in the store buffer has the same address (RAW).
 * - A STORE is not issued while an uncompleted load OR store in the buffers has the same address (WAR, WAW).
 * - "Same address" = the byte ranges [A, A+size) overlap, so SD to 0 and LW from 4 also clash.
 * - Loads never block loads.
 * Because of this check at issue, nothing inside the buffers ever clashes with anything else in them,
 * so every buffer can access memory as soon as it is ready.
 *
 * Timing:
 * - An instruction issued in cycle t accesses memory from cycle t+1 at the earliest.
 * - At most 2 memory accesses run at the same time (TA clarification sheet, Tomasulo point 2);
 *   when more are ready, the oldest go first.
 * - The access takes the latency returned by the cache (hit latency, or hit latency + miss penalty).
 * - A load reads memory in its last execute cycle e and asks for the CDB from cycle e+1.
 * - A store needs no CDB: it writes memory in cycle e+1 and frees its buffer then.
 * - An operand captured from the CDB in cycle w is usable from cycle w+1.
 */
public class LoadStoreUnit implements ExecutionUnitDispatcher {

	/** How many loads/stores may access memory at the same time. */
	public static final int MEMORY_PORTS = 2;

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

	/**
	 * Null if the load/store can issue now. Otherwise why it must wait in the queue:
	 * no free buffer, base register not ready (the address unit needs it), or an address clash.
	 */
	@Override
	public String issueStallReason(Instruction inst) {
		StationType type = inst.opcode.getStationType();
		if (type != StationType.LOAD && type != StationType.STORE)
			return ExecutionUnitDispatcher.super.issueStallReason(inst);
		if (!hasFreeSlot(type))
			return "no free " + (type == StationType.LOAD ? "load" : "store") + " buffer";

		String baseTag = registers.getProducerTag(inst.src1);
		if (baseTag != null)
			return "address unit waiting for " + inst.src1 + " (from " + baseTag + ")";

		int address = effectiveAddress(inst);
		int size = Memory.accessSize(inst.opcode);
		boolean isStore = type == StationType.STORE;
		for (LoadStoreEntry e : allEntries()) {
			if (!e.isBusy())
				continue;
			if (!isStore && !e.isStore)
				continue; // load after load: no hazard
			if (e.overlaps(address, size))
				return "address clash with " + e.tag + " (address " + address + ")";
		}
		return null;
	}

	@Override
	public String dispatch(Instruction inst, int currentCycle) {
		String reason = issueStallReason(inst);
		if (reason != null)
			throw new IllegalStateException("Cannot issue '" + inst.rawText + "': " + reason
					+ " (call issueStallReason first)");

		StationType type = inst.opcode.getStationType();
		LoadStoreEntry e = findFree(type == StationType.LOAD ? loadBuffers : storeBuffers);
		e.inst = inst;
		inst.issueCycle = currentCycle;
		e.vBase = registers.getValue(inst.src1);
		e.address = effectiveAddress(inst);
		e.size = Memory.accessSize(inst.opcode);
		e.state = LoadStoreEntry.State.ADDRESS_READY;

		if (e.isStore) {
			String valueTag = registers.getProducerTag(inst.src2);
			if (valueTag == null) {
				e.vValue = registers.getValue(inst.src2);
				e.valueReadyCycle = currentCycle;
			} else {
				e.qValue = valueTag;
			}
		} else {
			// The base was read above, BEFORE renaming, so "LD R1, 0(R1)" uses the old R1.
			registers.setProducerTag(inst.dest, e.tag);
		}
		return e.tag;
	}

	/** Address unit: offset + base register value. The base must be ready. */
	private int effectiveAddress(Instruction inst) {
		long address = (long) registers.getValue(inst.src1) + inst.immediate;
		int size = Memory.accessSize(inst.opcode);
		if (address < 0 || address + size > memory.size()) {
			throw new IllegalStateException("'" + inst.rawText + "' accesses address " + address
					+ ", outside memory 0.." + (memory.size() - 1));
		}
		return (int) address;
	}

	// ------------------------------------------------------------------ Execute

	public void executeStep(int cycle) {
		List<LoadStoreEntry> ordered = busyInProgramOrder();

		// Phase A: which waiting entries are ready to access memory (decided on the state at the start of the cycle).
		int portsInUse = 0;
		for (LoadStoreEntry e : ordered)
			if (e.state == LoadStoreEntry.State.EXECUTING)
				portsInUse++;

		List<LoadStoreEntry> toStart = new ArrayList<>();
		for (LoadStoreEntry e : ordered) {
			if (e.state != LoadStoreEntry.State.ADDRESS_READY)
				continue;
			e.waitReason = null;
			if (e.inst.issueCycle >= cycle) {
				e.waitReason = "starts next cycle";
			} else if (e.isStore && e.qValue != null) {
				e.waitReason = "waiting for " + e.inst.src2 + " from " + e.qValue;
			} else if (e.isStore && e.valueReadyCycle >= cycle) {
				e.waitReason = "value usable next cycle";
			} else if (!mayExecute.test(e.inst)) {
				e.waitReason = "waiting for branch";
			} else if (portsInUse + toStart.size() >= MEMORY_PORTS) {
				e.waitReason = "waiting for a memory port (" + MEMORY_PORTS + " in use)";
			} else {
				toStart.add(e); // oldest first, because the list is in program order
			}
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

	/** A result was broadcast on the CDB: every store waiting for that tag captures the value. */
	public void receiveBroadcast(String tag, double value, int cycle) {
		for (LoadStoreEntry e : storeBuffers) {
			if (e.isBusy() && tag.equals(e.qValue)) {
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
