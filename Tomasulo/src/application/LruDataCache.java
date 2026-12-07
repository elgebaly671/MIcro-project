package application;

import java.util.ArrayList;
import java.util.List;

/**
 * Part 5: the data cache used by both architectures (Tomasulo load/store buffers and the regular pipeline).
 *
 * Organisation
 * - Fully associative: any block can go in any line. Number of lines = cache size / block size.
 * - Starts empty (every line invalid). Only data accesses go through it, never instruction fetches.
 *
 * Addressing (byte-addressed memory, block size B is a power of 2)
 * - offset = address mod B (which byte inside the block)
 * - tag = address / B (the block number). Fully associative, so there are no index bits:
 *   the tag alone identifies the block, and it is compared with every valid line.
 * - Example with B = 16: address 40 -> tag 2, offset 8, block covers bytes 32..47.
 * - A word is 4 bytes and a double is 8. An access whose bytes span two blocks needs both;
 *   it counts as ONE access and is a hit only if every block it touches is present.
 *
 * Timing
 * - Hit: hit latency. Miss: hit latency + miss penalty (clarification sheet, General Note 6).
 *
 * Replacement: LRU. Every access stamps the lines it touches with a counter; on a miss with no
 * free line, the valid line with the oldest stamp is evicted.
 *
 * Write policy: write-through + write-allocate.
 * - Write hit: the block stays in the cache and memory is written too (write-through), so memory
 *   always holds the latest value. The evaluation checks the 8 memory bytes after a store, and with
 *   write-through they are correct immediately, not only after an eviction.
 * - Write miss: the block is brought into the cache first (write-allocate), then written, so a
 *   later load of the same block hits. This suits loops like the assignment's, where S.D writes
 *   the block that the L.D just read.
 * - Because of write-through, a cached block never differs from memory, so lines do not keep a
 *   separate copy of the bytes: the cache panel shows a block's bytes straight from memory. The
 *   actual store into memory is done by whoever executes the store (Part 4 buffers or the pipeline).
 */
public final class LruDataCache implements DataCache {

	/** One cache line as shown in the GUI. */
	public record LineView(int line, boolean valid, int tag, int firstByte, int lastByte, int lruRank) {
	}

	/** The most recent access, for the GUI and the timing explanations. */
	public record AccessRecord(int address, int sizeBytes, boolean write, boolean hit, int latency,
			List<Integer> missedTags, List<Integer> evictedTags) {
	}

	private final int cacheSizeBytes;
	private final int blockSizeBytes;
	private final int hitLatency;
	private final int missPenalty;

	private final boolean[] valid;
	private final int[] tags;
	private final long[] lastUsed;
	private long clock;

	private int hits;
	private int misses;
	private int evictions;
	private AccessRecord lastAccess;

	public LruDataCache(int cacheSizeBytes, int blockSizeBytes, int hitLatency, int missPenalty) {
		if (blockSizeBytes < 1 || Integer.bitCount(blockSizeBytes) != 1)
			throw new IllegalArgumentException("Block size must be a power of 2, got " + blockSizeBytes);
		if (cacheSizeBytes < blockSizeBytes || cacheSizeBytes % blockSizeBytes != 0)
			throw new IllegalArgumentException(
					"Cache size must be a whole number of blocks (" + cacheSizeBytes + " / " + blockSizeBytes + ")");
		if (hitLatency < 1 || missPenalty < 0)
			throw new IllegalArgumentException("Hit latency must be at least 1 and miss penalty at least 0");
		this.cacheSizeBytes = cacheSizeBytes;
		this.blockSizeBytes = blockSizeBytes;
		this.hitLatency = hitLatency;
		this.missPenalty = missPenalty;
		int lines = cacheSizeBytes / blockSizeBytes;
		valid = new boolean[lines];
		tags = new int[lines];
		lastUsed = new long[lines];
	}

	public static LruDataCache fromConfig(SimulationConfig config) {
		return new LruDataCache(config.cacheSizeBytes, config.blockSizeBytes, config.cacheHitLatency,
				config.cacheMissPenalty);
	}

	/**
	 * Called once when a load or store starts its memory access. Updates the cache contents
	 * (fills missing blocks, evicting the LRU line if needed) and returns the access time.
	 */
	@Override
	public Access access(int address, int sizeBytes, boolean isWrite) {
		if (address < 0 || sizeBytes < 1)
			throw new IllegalArgumentException("Bad cache access: address " + address + ", " + sizeBytes + " bytes");
		int firstTag = tagOf(address);
		int lastTag = tagOf(address + sizeBytes - 1);

		// Hit or miss is decided before anything is filled, so a two-block access that finds
		// only one block counts as a miss.
		boolean hit = true;
		for (int tag = firstTag; tag <= lastTag; tag++)
			if (find(tag) < 0)
				hit = false;

		List<Integer> missed = new ArrayList<>();
		List<Integer> evicted = new ArrayList<>();
		for (int tag = firstTag; tag <= lastTag; tag++) {
			int line = find(tag);
			if (line < 0) {
				missed.add(tag);
				line = victim();
				if (valid[line]) {
					evicted.add(tags[line]);
					evictions++;
				}
				valid[line] = true;
				tags[line] = tag;
			}
			lastUsed[line] = ++clock;
		}

		if (hit)
			hits++;
		else
			misses++;
		int latency = hit ? hitLatency : hitLatency + missPenalty;
		lastAccess = new AccessRecord(address, sizeBytes, isWrite, hit, latency, List.copyOf(missed),
				List.copyOf(evicted));
		return new Access(latency, hit);
	}

	/** Would this access hit right now? Does not change the cache. */
	public boolean wouldHit(int address, int sizeBytes) {
		for (int tag = tagOf(address); tag <= tagOf(address + sizeBytes - 1); tag++)
			if (find(tag) < 0)
				return false;
		return true;
	}

	public int tagOf(int address) {
		return address / blockSizeBytes;
	}

	public int offsetOf(int address) {
		return address % blockSizeBytes;
	}

	/** Lines in hardware order. lruRank 1 = most recently used; 0 for an empty line. */
	public List<LineView> lines() {
		List<LineView> rows = new ArrayList<>();
		for (int i = 0; i < valid.length; i++) {
			if (!valid[i]) {
				rows.add(new LineView(i, false, -1, -1, -1, 0));
				continue;
			}
			int rank = 1;
			for (int j = 0; j < valid.length; j++)
				if (valid[j] && lastUsed[j] > lastUsed[i])
					rank++;
			int first = tags[i] * blockSizeBytes;
			rows.add(new LineView(i, true, tags[i], first, first + blockSizeBytes - 1, rank));
		}
		return rows;
	}

	public int lineCount() {
		return valid.length;
	}

	public int cacheSizeBytes() {
		return cacheSizeBytes;
	}

	public int blockSizeBytes() {
		return blockSizeBytes;
	}

	public int hitLatency() {
		return hitLatency;
	}

	public int missPenalty() {
		return missPenalty;
	}

	public int hits() {
		return hits;
	}

	public int misses() {
		return misses;
	}

	public int evictions() {
		return evictions;
	}

	public AccessRecord lastAccess() {
		return lastAccess;
	}

	private int find(int tag) {
		for (int i = 0; i < valid.length; i++)
			if (valid[i] && tags[i] == tag)
				return i;
		return -1;
	}

	/** A free line if there is one (lowest number first), otherwise the least recently used line. */
	private int victim() {
		for (int i = 0; i < valid.length; i++)
			if (!valid[i])
				return i;
		int lru = 0;
		for (int i = 1; i < valid.length; i++)
			if (lastUsed[i] < lastUsed[lru])
				lru = i;
		return lru;
	}
}
