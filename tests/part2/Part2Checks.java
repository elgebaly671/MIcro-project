package application;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class Part2Checks {
    public static void main(String[] args) throws Exception {
        checkRenamingAndTiming();
        checkFlushAndSnapshot();
        checkIntegerAndExternalOperands();
        checkDemo();
        System.out.println("Part 2 checks passed.");
    }

    private static void checkRenamingAndTiming() throws ParseException {
        List<Instruction> program = parse("DIV.D F8, F2, F4", "ADD.D F10, F8, F6",
                "ADD.D F8, F4, F6", "SUB.D F2, F4, F6");
        RegisterFiles registers = new RegisterFiles();
        registers.setInitialFloat(2, 12);
        registers.setInitialFloat(4, 3);
        registers.setInitialFloat(6, 2);
        ReservationStations stations = new ReservationStations(registers, 2, 1, 1,
                Map.of(Opcode.DIV_D, 4, Opcode.ADD_D, 1));

        String older = stations.dispatch(program.get(0), 1);
        stations.executeStep(1);
        require(program.get(0).execStartCycle == 0, "Issue cycle is separate from execution");
        String reader = stations.dispatch(program.get(1), 2);
        stations.executeStep(2);
        String younger = stations.dispatch(program.get(2), 3);
        stations.executeStep(3);
        require(registers.getProducerTag("F8").equals(younger), "WAW renames to the younger writer");
        require(row(stations, reader).qj().equals(older), "RAW retains the original producer tag");
        require(!stations.hasFreeSlot(StationType.FP_ADD), "A full group causes a structural stall");
        stations.executeStep(4);
        require(stations.getCdbRequests(4).isEmpty(), "A finishing operation waits one cycle for CDB");
        require(stations.getCdbRequests(5).get(0).tag().equals(younger), "Younger writer can finish first");
        stations.onCdbGranted(younger, 5);
        stations.dispatch(program.get(3), 5);
        stations.executeStep(5);
        require(stations.getCdbRequests(6).get(0).tag().equals(older), "Older result eventually requests CDB");
        stations.onCdbGranted(older, 6);
        stations.executeStep(6);
        require(program.get(1).execStartCycle == 0, "Captured operand becomes usable next cycle");
        require(registers.getValue("F8") == 5, "Older write-back cannot overwrite the younger value");
        stations.executeStep(7);
        require(program.get(1).execStartCycle == 7, "Dependent instruction starts after CDB");
        stations.onCdbGranted(reader, 8);
        require(registers.getValue("F10") == 6, "Consumer saw the older value even after register was renamed");
        require(row(stations, older).instruction().isEmpty(), "CDB grant frees the producer station");
    }

    private static void checkFlushAndSnapshot() throws ParseException {
        List<Instruction> program = parse("ADDI R1, R0, #3", "ADDI R1, R1, #5");
        RegisterFiles registers = new RegisterFiles();
        ReservationStations stations = new ReservationStations(registers, 1, 1, 2, Map.of());
        String first = stations.dispatch(program.get(0), 1);
        stations.executeStep(2);
        String second = stations.dispatch(program.get(1), 2);
        require(row(stations, second).qj().equals(first), "Read old R1 before renaming destination");

        RegisterFiles copyRegisters = new RegisterFiles(registers);
        ReservationStations copy = new ReservationStations(stations, copyRegisters);
        require(copy.flushYoungerThan(program.get(0).id).equals(List.of(second)), "Flush removes younger station");
        require(first.equals(copyRegisters.getProducerTag("R1")), "Qi rolls back to pending older writer");
        require(second.equals(registers.getProducerTag("R1")), "Snapshot remains independent");

        stations.onCdbGranted(first, 3);
        stations.flushYoungerThan(program.get(0).id);
        require(registers.getProducerTag("R1") == null && registers.getValue("R1") == 3,
                "Flush recovers the older value after the older writer broadcast");
    }

    private static void checkIntegerAndExternalOperands() throws ParseException {
        List<Instruction> program = parse("ADDI R0, R0, #7", "DADDI R3, R4, #1",
                "ADDI R5, R6, #2", "BNEZ R5, TARGET", "TARGET: ADDI R7, R0, #0");
        RegisterFiles registers = new RegisterFiles();
        registers.setInitialInteger(4, 9_007_199_254_740_992L);
        ReservationStations stations = new ReservationStations(registers, 1, 1, 1, Map.of());
        String zeroWriter = stations.dispatch(program.get(0), 1);
        require(!stations.hasFreeSlot(StationType.BRANCH), "Branches share the integer station pool");
        stations.executeStep(2);
        stations.onCdbGranted(zeroWriter, 3);
        require(registers.getValue("R0") == 0 && registers.getProducerTag("R0") == null, "R0 is fixed");

        String wideWriter = stations.dispatch(program.get(1), 4);
        stations.executeStep(5);
        stations.onCdbGranted(wideWriter, 6);
        require(registers.readValue("R3").longValue() == 9_007_199_254_740_993L, "Integer station preserves 64 bits");

        registers.setProducerTag("R6", "L1");
        String waiting = stations.dispatch(program.get(2), 7);
        require("L1".equals(row(stations, waiting).qj()), "Station waits for load buffer tag");
        registers.receiveBroadcast("L1", 40);
        stations.receiveBroadcast("L1", 40, 8);
        stations.executeStep(8);
        require(program.get(2).execStartCycle == 0, "External result obeys the next-cycle rule");
        stations.executeStep(9);
        stations.onCdbGranted(waiting, 10);
        require(registers.getValue("R5") == 42, "External result feeds integer calculation");
        stations.dispatch(program.get(3), 11);
        var branch = stations.executeStep(12);
        require(branch.size() == 1 && branch.get(0).taken() && stations.getCdbRequests(13).isEmpty(),
                "Integer station resolves branch without CDB");
    }

    private static void checkDemo() throws Exception {
        var preview = new ReservationStationPreview(
                new AssemblyParser().parseFile(Path.of("tests/part2/renaming_demo.txt")));
        for (int step = 0; step < 100 && !preview.isFinished(); step++) preview.step();
        require(preview.isFinished(), "Demo drains all stations");
        require(preview.registers.getValue("R1") == 0, "Integer branch repeats until zero");
        require(preview.registers.getValue("F2") == 1 && preview.registers.getValue("F8") == 5
                && preview.registers.getValue("F10") == 6 && preview.registers.getValue("F12") == 11,
                "Demo produces the expected register values");
    }

    private static List<Instruction> parse(String... lines) throws ParseException {
        return new AssemblyParser().parseLines(List.of(lines)).instructions;
    }

    private static ReservationStations.StationView row(ReservationStations stations, String tag) {
        return stations.rows().stream().filter(row -> row.tag().equals(tag)).findFirst().orElseThrow();
    }

    private static void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
