package application;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Byte-addressed data memory: an array of bytes, address 0 .. size-1.
 *
 * Addressing rules (documented for the report):
 * - Every address names one byte.
 * - A word (LW/SW, L.S/S.S) is 4 bytes, a double (LD/SD, L.D/S.D) is 8 bytes,
 *   starting at the effective address.
 * - Multi-byte values are stored little-endian (lowest byte at the lowest address).
 * - Unaligned accesses are allowed; an access that runs past the end of memory is an error.
 * - LW/SW hold a 32-bit signed integer, LD/SD a 64-bit signed integer,
 *   L.S/S.S a 32-bit IEEE float, L.D/S.D a 64-bit IEEE double.
 */
public class Memory {
	public static final int DEFAULT_SIZE = 1024;

	private final byte[] bytes;
	private final ByteBuffer view;

	/** Address range of the most recent store, for highlighting in the GUI (-1 if none). */
	private int lastWriteAddress = -1;
	private int lastWriteSize = 0;

	public Memory(int sizeBytes) {
		if (sizeBytes <= 0)
			throw new IllegalArgumentException("Memory size must be positive");
		this.bytes = new byte[sizeBytes];
		this.view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
	}

	public Memory() {
		this(DEFAULT_SIZE);
	}

	/** Deep copy, for Step Back snapshots. */
	public Memory(Memory other) {
		this.bytes = Arrays.copyOf(other.bytes, other.bytes.length);
		this.view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
		this.lastWriteAddress = other.lastWriteAddress;
		this.lastWriteSize = other.lastWriteSize;
	}

	public int size() {
		return bytes.length;
	}

	/** Bytes used by an opcode's memory access: 4 for word/single, 8 for double. */
	public static int accessSize(Opcode op) {
		switch (op) {
		case LW:
		case SW:
		case L_S:
		case S_S:
			return 4;
		case LD:
		case SD:
		case L_D:
		case S_D:
			return 8;
		default:
			throw new IllegalArgumentException(op + " is not a load or store");
		}
	}

	/** Load the value an instruction reads, converted to the register representation (double). */
	public double load(Opcode op, int address) {
		check(address, accessSize(op));
		switch (op) {
		case LW:
			return view.getInt(address);
		case LD:
			return view.getLong(address);
		case L_S:
			return view.getFloat(address);
		case L_D:
			return view.getDouble(address);
		default:
			throw new IllegalArgumentException(op + " is not a load");
		}
	}

	/** Store a register value (double) using the format of the given store opcode. */
	public void store(Opcode op, int address, double value) {
		int size = accessSize(op);
		check(address, size);
		switch (op) {
		case SW:
			view.putInt(address, (int) (long) value);
			break;
		case SD:
			view.putLong(address, (long) value);
			break;
		case S_S:
			view.putFloat(address, (float) value);
			break;
		case S_D:
			view.putDouble(address, value);
			break;
		default:
			throw new IllegalArgumentException(op + " is not a store");
		}
		lastWriteAddress = address;
		lastWriteSize = size;
	}

	// Direct helpers, for preloading memory before a run and for the memory view

	public void writeDouble(int address, double value) {
		check(address, 8);
		view.putDouble(address, value);
	}

	public void writeFloat(int address, float value) {
		check(address, 4);
		view.putFloat(address, value);
	}

	public void writeInt(int address, int value) {
		check(address, 4);
		view.putInt(address, value);
	}

	public void writeLong(int address, long value) {
		check(address, 8);
		view.putLong(address, value);
	}

	public double readDouble(int address) {
		check(address, 8);
		return view.getDouble(address);
	}

	public long readLong(int address) {
		check(address, 8);
		return view.getLong(address);
	}

	public int readInt(int address) {
		check(address, 4);
		return view.getInt(address);
	}

	public byte getByte(int address) {
		check(address, 1);
		return bytes[address];
	}

	public int getLastWriteAddress() {
		return lastWriteAddress;
	}

	public int getLastWriteSize() {
		return lastWriteSize;
	}

	/** Fill memory with zeros. */
	public void clear() {
		Arrays.fill(bytes, (byte) 0);
		lastWriteAddress = -1;
		lastWriteSize = 0;
	}

	private void check(int address, int size) {
		if (address < 0 || (long) address + size > bytes.length) {
			throw new IllegalArgumentException("Memory access out of range: address " + address + ", " + size
					+ " bytes (memory is " + bytes.length + " bytes, valid 0.." + (bytes.length - 1) + ")");
		}
	}
}
