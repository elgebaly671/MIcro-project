package application;

/**
 * One slot in the load buffer or the store buffer.
 *
 * Load:  base register -> (vBase / qBase), result goes on the CDB.
 * Store: base register -> (vBase / qBase), value to store -> (vValue / qValue), no CDB.
 */
public class LoadStoreEntry {

	public enum State {
		EMPTY,
		/** Issued, address not computed yet (base register still waiting, or computed on the next cycle). */
		WAITING_ADDRESS,
		/** Address known but cannot start yet (store waiting for its value, an address clash, or not yet allowed). */
		ADDRESS_READY,
		/** Accessing the cache/memory, cyclesLeft counts down. */
		EXECUTING,
		/** Load finished reading, waiting for the CDB. */
		WAITING_CDB,
		/** Store finished its access, writes memory in the next cycle. */
		WAITING_COMMIT
	}

	public final String tag;
	public final boolean isStore;

	public State state = State.EMPTY;
	public Instruction inst;

	// Base register (address operand)
	public String qBase;
	public double vBase;
	public int baseReadyCycle;

	// Value register (stores only)
	public String qValue;
	public double vValue;
	public int valueReadyCycle;

	// Address (null until the base value is known)
	public Integer address;
	public int size;

	// Execution
	public int cyclesLeft;
	public int accessLatency;
	public Boolean cacheHit;
	public double loadedValue;

	/** Why the entry is not progressing this cycle (shown in the GUI), or null. */
	public String waitReason;

	public LoadStoreEntry(String tag, boolean isStore) {
		this.tag = tag;
		this.isStore = isStore;
	}

	/** Deep copy for Step Back snapshots. The Instruction is copied too. */
	public LoadStoreEntry(LoadStoreEntry o) {
		this.tag = o.tag;
		this.isStore = o.isStore;
		this.state = o.state;
		this.inst = (o.inst == null) ? null : new Instruction(o.inst);
		this.qBase = o.qBase;
		this.vBase = o.vBase;
		this.baseReadyCycle = o.baseReadyCycle;
		this.qValue = o.qValue;
		this.vValue = o.vValue;
		this.valueReadyCycle = o.valueReadyCycle;
		this.address = o.address;
		this.size = o.size;
		this.cyclesLeft = o.cyclesLeft;
		this.accessLatency = o.accessLatency;
		this.cacheHit = o.cacheHit;
		this.loadedValue = o.loadedValue;
		this.waitReason = o.waitReason;
	}

	public boolean isBusy() {
		return state != State.EMPTY;
	}

	/** True if this entry's byte range overlaps [addr, addr+len). Only valid once address is known. */
	public boolean overlaps(int addr, int len) {
		return address != null && address < addr + len && addr < address + size;
	}

	void clear() {
		state = State.EMPTY;
		inst = null;
		qBase = null;
		vBase = 0;
		baseReadyCycle = 0;
		qValue = null;
		vValue = 0;
		valueReadyCycle = 0;
		address = null;
		size = 0;
		cyclesLeft = 0;
		accessLatency = 0;
		cacheHit = null;
		loadedValue = 0;
		waitReason = null;
	}
}
