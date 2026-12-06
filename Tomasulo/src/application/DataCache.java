package application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Fully associative, write-through data cache with LRU and write allocation. */
public final class DataCache {
    public record Config(int sizeBytes, int blockBytes, int hitLatency, int missPenalty) {
        public Config {
            if (sizeBytes <= 0 || blockBytes <= 0 || sizeBytes % blockBytes != 0) {
                throw new IllegalArgumentException("Cache size must be a positive multiple of block size.");
            }
            if (hitLatency <= 0 || missPenalty < 0 || (long) hitLatency + missPenalty > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Hit latency must be positive and miss penalty nonnegative, with a representable sum.");
            }
        }
    }

    /** Backing storage. Block fills may read padding beyond a finite memory's last usable byte. */
    public interface Memory {
        byte readByte(long address);
        void writeByte(long address, byte value);

        /** Reject an access outside usable memory before it starts. */
        default void validateRange(long address, int width) {}
    }

    public record Access(long address, int width, boolean hit, int cycles) {}

    public record Line(long blockStart, List<Byte> bytes) {}

    private final Config config;
    private final Memory memory;
    private final int capacity;
    // Access order places the least recently used block first.
    private final LinkedHashMap<Long, byte[]> blocks = new LinkedHashMap<>(16, 0.75f, true);
    private long hits;
    private long misses;

    public DataCache(Config config, Memory memory) {
        this.config = Objects.requireNonNull(config);
        this.memory = Objects.requireNonNull(memory);
        capacity = config.sizeBytes() / config.blockBytes();
    }

    /** Copy cache state for rewind, using the corresponding copy of backing memory. */
    public DataCache(DataCache other, Memory memory) {
        this(other.config, memory);
        other.blocks.forEach((address, bytes) -> blocks.put(address, bytes.clone()));
        hits = other.hits;
        misses = other.misses;
    }

    public Config config() {
        return config;
    }

    public long hits() {
        return hits;
    }

    public long misses() {
        return misses;
    }

    /** Quote the operation's latency without changing cache state. */
    public Access probe(long address, int width) {
        if (width < 1 || width > Long.BYTES) {
            throw new IllegalArgumentException("Access width must be 1 to 8 bytes.");
        }
        if (address < 0 || address > Long.MAX_VALUE - (width - 1L)) {
            throw new IllegalArgumentException("Invalid byte address range.");
        }
        memory.validateRange(address, width);

        long first = blockStart(address);
        long last = blockStart(address + (width - 1L));
        // containsKey preserves LRU order until the operation completes.
        for (long block = first; ; block += config.blockBytes()) {
            if (!blocks.containsKey(block)) {
                return new Access(address, width, false, config.hitLatency() + config.missPenalty());
            }
            if (block == last) {
                return new Access(address, width, true, config.hitLatency());
            }
        }
    }

    /** Complete a probed load once its cycles elapse. Assemble raw bits in big-endian order. */
    public long load(Access access) {
        long bits = 0;
        for (int offset = 0; offset < access.width(); offset++) {
            long address = access.address() + offset;
            long start = blockStart(address);
            byte[] block = getOrFill(start);
            bits = (bits << Byte.SIZE) | Byte.toUnsignedInt(block[(int) (address - start)]);
        }
        count(access);
        return bits;
    }

    /** Complete a probed store once its cycles elapse. Update both cache and memory. */
    public void store(Access access, long bits) {
        for (int offset = 0; offset < access.width(); offset++) {
            long address = access.address() + offset;
            long start = blockStart(address);
            byte[] block = getOrFill(start);
            int shift = (access.width() - 1 - offset) * Byte.SIZE;
            byte value = (byte) (bits >>> shift);
            memory.writeByte(address, value);
            block[(int) (address - start)] = value;
        }
        count(access);
    }

    /** Read-only display snapshot, from least to most recently used. */
    public List<Line> lines() {
        List<Line> lines = new ArrayList<>();
        for (Map.Entry<Long, byte[]> entry : blocks.entrySet()) {
            List<Byte> bytes = new ArrayList<>();
            for (byte value : entry.getValue()) {
                bytes.add(value);
            }
            lines.add(new Line(entry.getKey(), List.copyOf(bytes)));
        }
        return List.copyOf(lines);
    }

    private long blockStart(long address) {
        return address - address % config.blockBytes();
    }

    private byte[] getOrFill(long start) {
        byte[] block = blocks.get(start);
        if (block != null) {
            return block;
        }

        block = new byte[config.blockBytes()];
        for (int i = 0; i < block.length && start <= Long.MAX_VALUE - i; i++) {
            block[i] = memory.readByte(start + i);
        }
        if (blocks.size() == capacity) {
            blocks.remove(blocks.keySet().iterator().next());
        }
        blocks.put(start, block);
        return block;
    }

    private void count(Access access) {
        if (access.hit()) {
            hits++;
        } else {
            misses++;
        }
    }
}
