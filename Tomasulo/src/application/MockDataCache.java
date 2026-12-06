package application;

import java.util.HashSet;
import java.util.Set;

/**
 * Stand-in for Person 5's cache: unlimited size, never evicts. A block is a miss the first
 * time it is touched and a hit afterwards. Replace with the real cache on integration day.
 */
public class MockDataCache implements DataCache {
	private final int blockSize;
	private final int hitLatency;
	private final int missPenalty;
	private final Set<Integer> presentBlocks = new HashSet<>();

	public MockDataCache(int blockSize, int hitLatency, int missPenalty) {
		this.blockSize = blockSize;
		this.hitLatency = hitLatency;
		this.missPenalty = missPenalty;
	}

	/** Copy for Step Back snapshots. */
	public MockDataCache(MockDataCache other) {
		this(other.blockSize, other.hitLatency, other.missPenalty);
		presentBlocks.addAll(other.presentBlocks);
	}

	@Override
	public Access access(int address, int sizeBytes, boolean isWrite) {
		boolean hit = true;
		for (int block = address / blockSize; block <= (address + sizeBytes - 1) / blockSize; block++) {
			if (presentBlocks.add(block))
				hit = false;
		}
		return new Access(hit ? hitLatency : hitLatency + missPenalty, hit);
	}
}
