package application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/** Issues and executes arithmetic and branches. The shared clock grants the CDB. */
public final class ReservationStations implements ExecutionUnitDispatcher {
    public record StationView(String tag, StationType type, String instruction, Number vj,
            Number vk, String qj, String qk, int cyclesLeft, String state) {}

    public record BranchResult(Instruction instruction, boolean taken) {}

    private final List<Station> stations = new ArrayList<>();
    private final RegisterFiles registers;
    private final Map<Opcode, Integer> latencies;
    private Predicate<Instruction> mayExecute = instruction -> true;

    public ReservationStations(RegisterFiles registers, int fpAdd, int fpMul, int integer,
            Map<Opcode, Integer> latencies) {
        this.registers = Objects.requireNonNull(registers);
        this.latencies = Map.copyOf(latencies);
        if (latencies.values().stream().anyMatch(latency -> latency < 1)) {
            throw new IllegalArgumentException("Execution latencies must be positive.");
        }
        addStations(StationType.FP_ADD, "A", fpAdd);
        addStations(StationType.FP_MUL, "M", fpMul);
        addStations(StationType.INT_ALU, "I", integer);
    }

    public ReservationStations(ReservationStations source, RegisterFiles registers) {
        this.registers = Objects.requireNonNull(registers);
        latencies = source.latencies;
        mayExecute = source.mayExecute;
        source.stations.forEach(station -> stations.add(new Station(station)));
    }

    private void addStations(StationType type, String prefix, int count) {
        if (count < 1) throw new IllegalArgumentException("At least one station is needed for " + type);
        for (int i = 1; i <= count; i++) stations.add(new Station(prefix + i, type));
    }

    public static int defaultLatency(Opcode opcode) {
        return switch (opcode) {
            case ADD_D, ADD_S, SUB_D, SUB_S -> 2;
            case MUL_D, MUL_S -> 4;
            case DIV_D, DIV_S -> 8;
            default -> 1;
        };
    }

    private Station available(StationType type) {
        StationType group = type == StationType.BRANCH ? StationType.INT_ALU : type;
        for (Station station : stations) {
            if (station.type == group && station.instruction == null) return station;
        }
        return null;
    }

    @Override
    public boolean hasFreeSlot(StationType type) {
        return available(type) != null;
    }

    @Override
    public String dispatch(Instruction instruction, int cycle) {
        Station station = available(instruction.opcode.getStationType());
        if (station == null) throw new IllegalStateException("No station available for " + instruction.opcode);

        // Read both sources before publishing the new destination tag.
        station.qj = registers.getProducerTag(instruction.src1);
        station.vj = station.qj == null ? registers.readValue(instruction.src1) : null;
        if (instruction.src2 == null) {
            station.vk = instruction.immediate;
        } else {
            station.qk = registers.getProducerTag(instruction.src2);
            station.vk = station.qk == null ? registers.readValue(instruction.src2) : null;
        }
        station.instruction = instruction;
        instruction.issueCycle = cycle;
        station.readyAfter = cycle;
        station.cyclesLeft = latencies.getOrDefault(instruction.opcode, defaultLatency(instruction.opcode));
        if (instruction.dest != null) registers.setProducerTag(instruction.dest, station.tag);
        return station.tag;
    }

    public void setExecutionPermit(Predicate<Instruction> permit) {
        mayExecute = Objects.requireNonNull(permit);
    }

    /** Advance ready stations once and report the branches that resolve in this cycle. */
    public List<BranchResult> executeStep(int cycle) {
        List<BranchResult> branches = new ArrayList<>();
        for (Station station : stations) {
            Instruction instruction = station.instruction;
            if (instruction == null || station.cyclesLeft == 0 || station.qj != null || station.qk != null
                    || station.readyAfter >= cycle || !mayExecute.test(instruction)) continue;

            if (instruction.execStartCycle == 0) instruction.execStartCycle = cycle;
            station.cyclesLeft--;
            if (station.cyclesLeft != 0) continue;
            instruction.execEndCycle = cycle;
            if (instruction.opcode.getStationType() == StationType.BRANCH) {
                boolean same = station.vj.longValue() == station.vk.longValue();
                boolean taken = instruction.opcode == Opcode.BEQ || instruction.opcode == Opcode.BEQZ
                        ? same : !same;
                branches.add(new BranchResult(instruction, taken));
                station.clear();
            } else {
                station.result = evaluate(instruction.opcode, station.vj, station.vk);
            }
        }
        return List.copyOf(branches);
    }

    public List<CdbRequest> getCdbRequests(int cycle) {
        List<CdbRequest> requests = new ArrayList<>();
        for (Station station : stations) {
            if (station.canWrite(cycle)) {
                requests.add(new CdbRequest(station.tag, station.result.doubleValue(), station.instruction,
                        station.instruction.execEndCycle + 1));
            }
        }
        return List.copyOf(requests);
    }

    /** Publish only the winner selected by the CDB arbiter and release its station. */
    public void onCdbGranted(String tag, int cycle) {
        for (Station station : stations) {
            if (station.tag.equals(tag) && station.canWrite(cycle)) {
                station.instruction.writeBackCycle = cycle;
                registers.complete(tag, station.result);
                capture(tag, station.result, cycle);
                station.clear();
                return;
            }
        }
        throw new IllegalArgumentException("No completed station ready to broadcast " + tag);
    }

    /** Let waiting operands capture a result from another unit on the bus. */
    public void receiveBroadcast(String tag, double value, int cycle) {
        capture(tag, value, cycle);
    }

    private void capture(String tag, Number value, int cycle) {
        for (Station station : stations) {
            if (tag.equals(station.qj)) {
                station.vj = value;
                station.qj = null;
                station.readyAfter = cycle;
            }
            if (tag.equals(station.qk)) {
                station.vk = value;
                station.qk = null;
                station.readyAfter = cycle;
            }
        }
    }

    /** Drop wrong-path stations and return their tags to the caller coordinating the flush. */
    public List<String> flushYoungerThan(int instructionId) {
        List<String> discarded = new ArrayList<>();
        for (Station station : stations) {
            if (station.instruction != null && station.instruction.id > instructionId) {
                discarded.add(station.tag);
                station.clear();
            }
        }
        registers.discardProducers(discarded);
        return List.copyOf(discarded);
    }

    public boolean isIdle() {
        return stations.stream().allMatch(station -> station.instruction == null);
    }

    public List<StationView> rows() {
        return stations.stream().map(Station::view).toList();
    }

    private static Number evaluate(Opcode opcode, Number first, Number second) {
        return switch (opcode) {
            case ADD, ADDI -> first.intValue() + second.intValue();
            case SUB, SUBI -> first.intValue() - second.intValue();
            case DADD, DADDI -> first.longValue() + second.longValue();
            case DSUB -> first.longValue() - second.longValue();
            case ADD_D -> first.doubleValue() + second.doubleValue();
            case SUB_D -> first.doubleValue() - second.doubleValue();
            case MUL_D -> first.doubleValue() * second.doubleValue();
            case DIV_D -> first.doubleValue() / second.doubleValue();
            case ADD_S -> first.floatValue() + second.floatValue();
            case SUB_S -> first.floatValue() - second.floatValue();
            case MUL_S -> first.floatValue() * second.floatValue();
            case DIV_S -> first.floatValue() / second.floatValue();
            default -> throw new IllegalArgumentException("Not an arithmetic operation: " + opcode);
        };
    }

    private static final class Station {
        private final String tag;
        private final StationType type;
        private Instruction instruction;
        private Number vj;
        private Number vk;
        private String qj;
        private String qk;
        private int readyAfter;
        private int cyclesLeft;
        private Number result;

        private Station(String tag, StationType type) {
            this.tag = tag;
            this.type = type;
        }

        private Station(Station source) {
            this(source.tag, source.type);
            instruction = source.instruction == null ? null : new Instruction(source.instruction);
            vj = source.vj;
            vk = source.vk;
            qj = source.qj;
            qk = source.qk;
            readyAfter = source.readyAfter;
            cyclesLeft = source.cyclesLeft;
            result = source.result;
        }

        private boolean canWrite(int cycle) {
            return result != null && instruction.execEndCycle < cycle;
        }

        private StationView view() {
            String state = "Free";
            if (instruction != null) {
                if (qj != null || qk != null) state = "Waiting";
                else if (result != null) state = "CDB";
                else if (instruction.execStartCycle > 0) state = "Executing";
                else state = "Ready";
            }
            return new StationView(tag, type, instruction == null ? "" : instruction.rawText,
                    vj, vk, qj, qk, cyclesLeft, state);
        }

        private void clear() {
            instruction = null;
            vj = null;
            vk = null;
            qj = null;
            qk = null;
            readyAfter = 0;
            cyclesLeft = 0;
            result = null;
        }
    }
}
