package application;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Cycle-by-cycle IF, ID, EX, MEM and WB simulation for regular pipeline mode. */
public final class RegularPipeline {
    public static final int MEMORY_SIZE = 1024;

    public record TimingRow(int id, String instruction, List<String> stages) {}

    private final ParsedProgram program;
    private final Map<Opcode, Integer> latencies = new EnumMap<>(Opcode.class);
    private final Map<StationType, Integer> executionCapacities = new EnumMap<>(StationType.class);
    private final Deque<Snapshot> history = new ArrayDeque<>();
    private final List<Trace> timing = new ArrayList<>();

    private DemoMemory memory = new DemoMemory();
    private DataCache cache;
    private long[] integers = new long[32];
    private double[] floats = new double[32];
    private final Deque<Slot> executing = new ArrayDeque<>();
    private Slot fetched;
    private Slot decoded;
    private Slot memoryStage;
    private Slot writeBack;
    private int pendingBranchId;
    private boolean fault;
    private int cycle;
    private int pc;
    private String status = "Ready";

    public RegularPipeline(ParsedProgram program, DataCache.Config cacheConfig,
            Map<Opcode, Integer> latencies, Map<String, Long> initialIntegers,
            Map<String, Double> initialFloats) {
        this.program = program;
        for (Opcode opcode : Opcode.values()) {
            int latency = latencies.getOrDefault(opcode, defaultLatency(opcode));
            if (latency < 1) {
                throw new IllegalArgumentException("Execution latency must be positive for " + opcode);
            }
            this.latencies.put(opcode, latency);
            executionCapacities.merge(executionUnit(opcode), latency, Math::max);
        }
        initialIntegers.forEach((name, value) -> integers[registerIndex(name)] = value);
        initialFloats.forEach((name, value) -> floats[registerIndex(name)] = value);
        integers[0] = 0;
        cache = new DataCache(cacheConfig, memory);
    }

    public static int defaultLatency(Opcode opcode) {
        return switch (opcode) {
            case ADD_D, ADD_S, SUB_D, SUB_S -> 2;
            case MUL_D, MUL_S -> 4;
            case DIV_D, DIV_S -> 8;
            default -> 1;
        };
    }

    public boolean step() {
        if (isFinished()) {
            return false;
        }

        history.push(new Snapshot(this));
        cycle++;
        status = "Cycle " + cycle;

        // EX reads operands available at the start of the cycle.
        // A load that finishes MEM in this cycle forwards on the next one.
        Long first = decoded == null ? null : operand(decoded.instruction.src1);
        Long second = decoded == null ? null : operand(decoded.instruction.src2);
        boolean hasExecutionSpace = decoded != null && hasExecutionSpace(decoded.instruction.opcode);
        int fetchBlockedBy = pendingBranchId;

        try {
            advanceWriteBack();
            advanceMemory();
            for (Slot slot : executing) {
                advanceExecution(slot);
            }
            moveOldestToMemory();

            if (decoded != null) {
                if (first == null || second == null) {
                    String register = first == null ? decoded.instruction.src1 : decoded.instruction.src2;
                    stallDecode("RAW " + register);
                } else if (!hasExecutionSpace) {
                    stallDecode("EX unit full");
                } else {
                    Slot slot = decoded;
                    decoded = null;
                    slot.first = first;
                    slot.second = slot.instruction.src2 == null && slot.instruction.immediate != null
                            ? slot.instruction.immediate : second;
                    slot.remainingExecution = latencies.get(slot.instruction.opcode);
                    executing.addLast(slot);
                    advanceExecution(slot);
                    moveOldestToMemory();
                }
            }

            if (fetched != null) {
                if (decoded == null) {
                    decoded = fetched;
                    fetched = null;
                    mark(decoded, "ID");
                } else {
                    mark(fetched, "IF stall (ID busy)");
                }
            }
            if (fetchBlockedBy != 0) {
                Trace branch = timing.get(fetchBlockedBy - 1);
                branch.stages.merge(cycle, "IF stall (branch)", (stage, stall) -> stage + " | " + stall);
                status += " | IF stalled for branch";
            }
            if (fetched == null && fetchBlockedBy == 0 && pc < program.instructions.size()) {
                fetch();
            }
        } catch (IllegalArgumentException exception) {
            fault = true;
            status = "Cycle " + cycle + " | " + exception.getMessage();
            return false;
        }
        if (isFinished()) {
            status += " | Finished";
        }
        return true;
    }

    public boolean stepBack() {
        if (history.isEmpty()) {
            return false;
        }
        Snapshot previous = history.pop();
        while (timing.size() > previous.traceCount) {
            timing.remove(timing.size() - 1);
        }
        for (Trace trace : timing) {
            trace.stages.remove(cycle);
        }

        cycle = previous.cycle;
        pc = previous.pc;
        status = previous.status;
        fault = previous.fault;
        pendingBranchId = previous.pendingBranchId;
        integers = previous.integers;
        floats = previous.floats;
        memory = previous.memory;
        cache = previous.cache;
        fetched = previous.fetched;
        decoded = previous.decoded;
        memoryStage = previous.memoryStage;
        writeBack = previous.writeBack;
        executing.clear();
        executing.addAll(previous.executing);
        return true;
    }

    public boolean isFinished() {
        return fault || (pc == program.instructions.size() && fetched == null && decoded == null
                && executing.isEmpty() && memoryStage == null && writeBack == null);
    }

    public int cycle() {
        return cycle;
    }

    public int pc() {
        return pc;
    }

    public String status() {
        return status;
    }

    public DataCache cache() {
        return cache;
    }

    public long integerRegister(int index) {
        return integers[index];
    }

    public double floatingRegister(int index) {
        return floats[index];
    }

    public int memorySize() {
        return memory.bytes.length;
    }

    public byte[] memoryBytes(long address, int length) {
        memory.validateRange(address, length);
        byte[] result = new byte[length];
        System.arraycopy(memory.bytes, (int) address, result, 0, length);
        return result;
    }

    public List<TimingRow> timingRows() {
        return timingRows(1, cycle);
    }

    /** A visible cycle window can be obtained without rebuilding older cells. */
    public List<TimingRow> timingRows(int firstCycle, int lastCycle) {
        List<TimingRow> rows = new ArrayList<>();
        for (Trace trace : timing) {
            List<String> stages = new ArrayList<>();
            for (int column = firstCycle; column <= lastCycle; column++) {
                stages.add(trace.stages.getOrDefault(column, ""));
            }
            rows.add(new TimingRow(trace.id, trace.instruction, List.copyOf(stages)));
        }
        return List.copyOf(rows);
    }

    private void fetch() {
        Instruction instruction = program.instructions.get(pc++);
        fetched = new Slot(timing.size() + 1, instruction);
        timing.add(new Trace(fetched.id, instruction.rawText));
        mark(fetched, "IF");
        if (instruction.opcode.getStationType() == StationType.BRANCH) {
            pendingBranchId = fetched.id;
        }
    }

    private void stallDecode(String reason) {
        mark(decoded, "ID stall (" + reason + ")");
        status += " | " + decoded.instruction.rawText + " stalled in ID (" + reason + ")";
    }

    private Long operand(String register) {
        if (register == null || "R0".equals(register)) {
            return 0L;
        }

        // Read the youngest preceding producer, even when an older value is ready.
        var youngestFirst = executing.descendingIterator();
        while (youngestFirst.hasNext()) {
            Slot producer = youngestFirst.next();
            if (register.equals(producer.instruction.dest)) {
                return producer.resultReady ? producer.result : null;
            }
        }
        if (memoryStage != null && register.equals(memoryStage.instruction.dest)) {
            return memoryStage.resultReady ? memoryStage.result : null;
        }
        if (writeBack != null && register.equals(writeBack.instruction.dest)) {
            return writeBack.result;
        }

        int index = registerIndex(register);
        return register.charAt(0) == 'F' ? Double.doubleToRawLongBits(floats[index]) : integers[index];
    }

    private boolean hasExecutionSpace(Opcode opcode) {
        StationType unit = executionUnit(opcode);
        int capacity = executionCapacities.get(unit);
        for (Slot slot : executing) {
            if (executionUnit(slot.instruction.opcode) == unit) {
                capacity--;
            }
        }
        return capacity > 0;
    }

    private static StationType executionUnit(Opcode opcode) {
        // Loads and stores share the address calculation unit.
        return opcode.getStationType() == StationType.STORE ? StationType.LOAD : opcode.getStationType();
    }

    private void advanceExecution(Slot slot) {
        if (slot.remainingExecution == 0) {
            // The oldest completed operation is still in EX this cycle even
            // when MEM frees its slot for the next cycle.
            String reason = slot == executing.peekFirst() ? "MEM occupied" : "older EX";
            mark(slot, "EX stall (" + reason + ")");
            return;
        }
        int latency = latencies.get(slot.instruction.opcode);
        mark(slot, latency == 1 ? "EX" : "EX " + (latency - slot.remainingExecution + 1));
        if (--slot.remainingExecution == 0) {
            finishExecution(slot);
        }
    }

    private void moveOldestToMemory() {
        if (memoryStage == null && !executing.isEmpty() && executing.peekFirst().remainingExecution == 0) {
            memoryStage = executing.removeFirst();
        }
    }

    private void finishExecution(Slot slot) {
        Instruction instruction = slot.instruction;
        long left = slot.first;
        long right = slot.second;
        switch (instruction.opcode.getStationType()) {
            case LOAD, STORE -> slot.address = left + instruction.immediate;
            case BRANCH -> {
                boolean equal = left == right;
                boolean taken = switch (instruction.opcode) {
                    case BEQ, BEQZ -> equal;
                    default -> !equal;
                };
                if (taken) {
                    pc = program.labelTable.get(instruction.targetLabel);
                }
                pendingBranchId = 0;
                status += taken ? " | Branch taken to " + instruction.targetLabel : " | Branch fell through";
            }
            case INT_ALU -> {
                slot.result = switch (instruction.opcode) {
                    case ADD, ADDI -> (int) (left + right);
                    case SUB, SUBI -> (int) (left - right);
                    case DADD, DADDI -> left + right;
                    case DSUB -> left - right;
                    default -> throw new IllegalStateException("Unsupported integer opcode " + instruction.opcode);
                };
                slot.resultReady = true;
            }
            case FP_ADD, FP_MUL -> {
                slot.result = floatingResult(instruction.opcode, left, right);
                slot.resultReady = true;
            }
        }
    }

    private static long floatingResult(Opcode opcode, long left, long right) {
        double a = Double.longBitsToDouble(left);
        double b = Double.longBitsToDouble(right);
        double result = switch (opcode) {
            case ADD_D -> a + b;
            case SUB_D -> a - b;
            case MUL_D -> a * b;
            case DIV_D -> a / b;
            case ADD_S -> (float) a + (float) b;
            case SUB_S -> (float) a - (float) b;
            case MUL_S -> (float) a * (float) b;
            case DIV_S -> (float) a / (float) b;
            default -> throw new IllegalStateException("Unsupported floating-point opcode " + opcode);
        };
        return Double.doubleToRawLongBits(result);
    }

    private void advanceMemory() {
        if (memoryStage == null) {
            return;
        }
        Slot slot = memoryStage;
        Opcode opcode = slot.instruction.opcode;
        StationType type = opcode.getStationType();
        if (type != StationType.LOAD && type != StationType.STORE) {
            mark(slot, "MEM");
        } else {
            if (slot.access == null) {
                int width = switch (opcode) {
                    case LW, SW, L_S, S_S -> 4;
                    default -> 8;
                };
                slot.access = cache.probe(slot.address, width);
                slot.remainingMemory = slot.access.cycles();
            }
            String outcome = slot.access.hit() ? "hit" : "miss";
            int elapsed = slot.access.cycles() - slot.remainingMemory + 1;
            mark(slot, "MEM " + outcome + " " + elapsed + "/" + slot.access.cycles());
            if (--slot.remainingMemory != 0) {
                return;
            }
            if (type == StationType.LOAD) {
                long bits = cache.load(slot.access);
                slot.result = switch (opcode) {
                    case LW -> (int) bits;
                    case L_S -> Double.doubleToRawLongBits(Float.intBitsToFloat((int) bits));
                    default -> bits;
                };
                slot.resultReady = true;
            } else {
                long bits = opcode == Opcode.S_S
                        ? Float.floatToRawIntBits((float) Double.longBitsToDouble(slot.second))
                        : slot.second;
                cache.store(slot.access, bits);
            }
        }
        writeBack = slot;
        memoryStage = null;
    }

    private void advanceWriteBack() {
        if (writeBack == null) {
            return;
        }
        String dest = writeBack.instruction.dest;
        if (dest != null && !"R0".equals(dest)) {
            int index = registerIndex(dest);
            if (dest.charAt(0) == 'F') {
                floats[index] = Double.longBitsToDouble(writeBack.result);
            } else {
                integers[index] = writeBack.result;
            }
        }
        mark(writeBack, "WB");
        writeBack = null;
    }

    private void mark(Slot slot, String stage) {
        timing.get(slot.id - 1).stages.put(cycle, stage);
    }

    private static int registerIndex(String name) {
        return Integer.parseInt(name.substring(1));
    }

    private static final class Slot {
        final int id;
        final Instruction instruction;
        long first;
        long second;
        long address;
        long result;
        boolean resultReady;
        int remainingExecution;
        int remainingMemory;
        DataCache.Access access;

        Slot(int id, Instruction instruction) {
            this.id = id;
            this.instruction = instruction;
        }

        Slot(Slot other) {
            this(other.id, other.instruction);
            first = other.first;
            second = other.second;
            address = other.address;
            result = other.result;
            resultReady = other.resultReady;
            remainingExecution = other.remainingExecution;
            remainingMemory = other.remainingMemory;
            access = other.access;
        }
    }

    private static final class Trace {
        final int id;
        final String instruction;
        final Map<Integer, String> stages = new HashMap<>();

        Trace(int id, String instruction) {
            this.id = id;
            this.instruction = instruction;
        }
    }

    private static final class Snapshot {
        final int cycle;
        final int pc;
        final int traceCount;
        final String status;
        final boolean fault;
        final int pendingBranchId;
        final long[] integers;
        final double[] floats;
        final DemoMemory memory;
        final DataCache cache;
        final Slot fetched;
        final Slot decoded;
        final Slot memoryStage;
        final Slot writeBack;
        final List<Slot> executing;

        Snapshot(RegularPipeline pipeline) {
            cycle = pipeline.cycle;
            pc = pipeline.pc;
            traceCount = pipeline.timing.size();
            status = pipeline.status;
            fault = pipeline.fault;
            pendingBranchId = pipeline.pendingBranchId;
            integers = pipeline.integers.clone();
            floats = pipeline.floats.clone();
            memory = new DemoMemory(pipeline.memory);
            cache = new DataCache(pipeline.cache, memory);
            fetched = copy(pipeline.fetched);
            decoded = copy(pipeline.decoded);
            memoryStage = copy(pipeline.memoryStage);
            writeBack = copy(pipeline.writeBack);
            executing = pipeline.executing.stream().map(Slot::new).toList();
        }

        private static Slot copy(Slot slot) {
            return slot == null ? null : new Slot(slot);
        }
    }

    /** Pipeline demo data. Doubles occupy 0-511 and words 512-1023. */
    private static final class DemoMemory implements DataCache.Memory {
        private final byte[] bytes;

        DemoMemory() {
            bytes = new byte[MEMORY_SIZE];
            Random random = new Random(702);
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.position() < MEMORY_SIZE / 2) {
                buffer.putDouble(random.nextInt(1, 11));
            }
            while (buffer.hasRemaining()) {
                buffer.putInt(random.nextInt(1, 11));
            }
        }

        DemoMemory(DemoMemory other) {
            bytes = other.bytes.clone();
        }

        @Override
        public void validateRange(long address, int width) {
            if (width < 0 || address < 0 || address > bytes.length - width) {
                throw new IllegalArgumentException("Memory access at byte " + address + " is outside demo memory");
            }
        }

        @Override
        public byte readByte(long address) {
            // A valid access can refill a final cache block extending past the array.
            return address < bytes.length ? bytes[(int) address] : 0;
        }

        @Override
        public void writeByte(long address, byte value) {
            bytes[(int) address] = value;
        }
    }
}
