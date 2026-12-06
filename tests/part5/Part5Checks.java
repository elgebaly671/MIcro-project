package application;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class Part5Checks {
    private static final DataCache.Config DEFAULT_CACHE = new DataCache.Config(64, 16, 1, 6);

    public static void main(String[] args) throws Exception {
        checkCache();
        checkHazards();
        checkInOrderWriteBack();
        checkConfiguredLatencies();
        checkBranchTrace();
        checkAssignmentLoop();
        checkInvalidAddress();
        System.out.println("Part 5 checks passed.");
    }

    private static void checkCache() {
        byte[] data = new byte[24];
        DataCache.Memory memory = new DataCache.Memory() {
            public byte readByte(long address) { return data[(int) address]; }
            public void writeByte(long address, byte value) { data[(int) address] = value; }
        };
        DataCache cache = new DataCache(new DataCache.Config(16, 8, 2, 5), memory);
        DataCache.Access cold = cache.probe(0, 4);
        require(cold.cycles() == 7 && !cold.hit() && cache.lines().isEmpty(), "Cold miss");
        cache.store(cold, 0x12345678);
        require(ByteBuffer.wrap(data).getInt() == 0x12345678, "Write through");
        DataCache.Access warm = cache.probe(0, 4);
        require(warm.cycles() == 2 && warm.hit(), "Write allocation");
        cache.load(cache.probe(8, 4));
        require(cache.load(warm) == 0x12345678, "Big-endian load");
        cache.load(cache.probe(16, 8));
        require(cache.lines().stream().map(DataCache.Line::blockStart).toList().equals(List.of(0L, 16L)),
                "LRU eviction");
        long misses = cache.misses();
        cache.store(cache.probe(6, 4), 0x11223344);
        require(cache.misses() == misses + 1, "One miss for a cross-block access");
        require(cache.load(cache.probe(6, 4)) == 0x11223344, "Cross-block load");

        DataCache oneLine = new DataCache(new DataCache.Config(8, 8, 2, 5), memory);
        oneLine.load(oneLine.probe(0, 4));
        DataCache.Access first = oneLine.probe(0, 4);
        DataCache.Access second = oneLine.probe(8, 4);
        oneLine.store(second, 99);
        require(first.hit() && !second.hit() && oneLine.load(first) == 0x12345678,
                "Outstanding accesses to distinct blocks keep their quoted timing");
    }

    private static void checkHazards() throws Exception {
        RegularPipeline pipeline = new RegularPipeline(
                new AssemblyParser().parseFile(Path.of("tests/part5/pipeline_hazards.txt")),
                DEFAULT_CACHE, Map.of(), Map.of(), Map.of());
        byte[] initial = pipeline.memoryBytes(512, 8);
        while (pipeline.cache().misses() == 0) {
            require(pipeline.step() && pipeline.cycle() < 30, "First store completes");
        }
        byte[] stored = pipeline.memoryBytes(512, 8);
        require(!Arrays.equals(initial, stored), "Store modifies backing bytes");
        require(pipeline.stepBack() && pipeline.cache().misses() == 0
                && pipeline.cache().lines().isEmpty()
                && Arrays.equals(initial, pipeline.memoryBytes(512, 8)), "Rewind restores the store and cache");
        require(pipeline.step() && Arrays.equals(stored, pipeline.memoryBytes(512, 8)), "Replay store");
        runToEnd(pipeline);
        require(pipeline.integerRegister(2) == 42 && pipeline.integerRegister(3) == 42, "Forwarding and stores");
        require(pipeline.cache().hits() == 4 && pipeline.cache().misses() == 2, "Data accesses only");
        List<RegularPipeline.TimingRow> timing = pipeline.timingRows();
        require(timing.get(3).stages().contains("ID stall (RAW R2)"), "Load-use delay");
        int firstDiv = timing.get(8).stages().indexOf("EX 1");
        int secondDiv = timing.get(9).stages().indexOf("EX 1");
        require(firstDiv >= 0 && secondDiv == firstDiv + 1, "Pipelined divide");
        require(pipeline.floatingRegister(8) == pipeline.floatingRegister(4) + pipeline.floatingRegister(6),
                "Forward both divide results");
    }

    private static void checkAssignmentLoop() throws Exception {
        RegularPipeline pipeline = new RegularPipeline(
                new AssemblyParser().parseFile(Path.of("tests/part5/assignment_loop.txt")),
                DEFAULT_CACHE, Map.of(), Map.of(), Map.of("F4", 2.0, "F6", 1.0));
        ByteBuffer before = ByteBuffer.wrap(pipeline.memoryBytes(0, 32));
        runToEnd(pipeline);
        ByteBuffer after = ByteBuffer.wrap(pipeline.memoryBytes(0, 32));
        for (int i = 0; i < 4; i++) {
            double value = before.getDouble();
            require(value >= 1 && value <= 10, "Initialized demo value");
            require(after.getDouble() == 2 * value + 1, "Loop updated element " + i);
        }
        require(pipeline.integerRegister(1) == 32 && pipeline.timingRows().size() == 26, "Loop exits");
        require(pipeline.cache().hits() == 6 && pipeline.cache().misses() == 2, "Loop cache totals");
    }

    private static void checkInOrderWriteBack() throws Exception {
        ParsedProgram program = new AssemblyParser().parseLines(List.of(
                "DIV.D F4, F0, F2", "ADD.D F4, F0, F2", "ADD.D F6, F4, F2"));
        RegularPipeline pipeline = new RegularPipeline(program, DEFAULT_CACHE, Map.of(),
                Map.of(), Map.of("F0", 8.0, "F2", 2.0));
        runToEnd(pipeline);
        List<RegularPipeline.TimingRow> rows = pipeline.timingRows();
        require(rows.get(1).stages().contains("EX stall (older EX)"), "Younger result waits for MEM");
        require(rows.get(0).stages().indexOf("WB") < rows.get(1).stages().indexOf("WB"),
                "Older writer reaches WB first");
        require(pipeline.floatingRegister(4) == 10 && pipeline.floatingRegister(6) == 12,
                "Consumer forwards from the younger writer");
    }

    private static void checkConfiguredLatencies() throws Exception {
        ParsedProgram program = new AssemblyParser().parseLines(List.of(
                "ADDI R1, R0, #-2", "SW R1, 512(R0)", "LW R2, 512(R0)"));
        RegularPipeline pipeline = new RegularPipeline(program, new DataCache.Config(16, 8, 2, 3),
                Map.of(Opcode.ADDI, 3), Map.of(), Map.of());
        runToEnd(pipeline);
        List<RegularPipeline.TimingRow> rows = pipeline.timingRows();
        require(rows.get(0).stages().stream().filter(stage -> stage.startsWith("EX ")).count() == 3,
                "Configured instruction latency");
        require(rows.get(1).stages().stream().filter(stage -> stage.startsWith("MEM miss ")).count() == 5,
                "Store miss takes the hit latency plus the miss penalty");
        require(rows.get(2).stages().stream().filter(stage -> stage.startsWith("MEM hit ")).count() == 2,
                "Load hit takes the configured hit latency");
        require(pipeline.integerRegister(2) == -2, "LW sign extends a stored word");
    }

    private static void checkBranchTrace() throws Exception {
        ParsedProgram program = new AssemblyParser().parseLines(List.of(
                "BEQZ R0, SKIP", "ADDI R1, R0, #10", "SKIP: ADDI R1, R0, #5"));
        RegularPipeline pipeline = new RegularPipeline(program, DEFAULT_CACHE, Map.of(), Map.of(), Map.of());
        runToEnd(pipeline);
        List<RegularPipeline.TimingRow> rows = pipeline.timingRows();
        require(rows.size() == 2 && pipeline.integerRegister(1) == 5, "Taken branch skips fall-through");
        require(rows.get(0).stages().containsAll(List.of("ID | IF stall (branch)", "EX | IF stall (branch)")),
                "Branch trace shows the IF stall through EX resolution");
    }

    private static void checkInvalidAddress() throws Exception {
        RegularPipeline pipeline = new RegularPipeline(
                new AssemblyParser().parseLines(List.of("LW R1, -4(R0)")),
                DEFAULT_CACHE, Map.of(), Map.of(), Map.of());
        for (int i = 0; i < 3; i++) {
            require(pipeline.step(), "Advance to invalid access");
        }
        require(!pipeline.step() && pipeline.status().contains("address"), "Invalid address reported");
        require(pipeline.stepBack() && !pipeline.isFinished(), "Fault can be rewound");
    }

    private static void runToEnd(RegularPipeline pipeline) {
        for (int steps = 0; !pipeline.isFinished() && steps < 250; steps++) {
            require(pipeline.step(), pipeline.status());
        }
        require(pipeline.isFinished(), "Program finished");
    }

    private static void require(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
    }
}
