package application;

import java.util.Comparator;
import java.util.Map;

/** Runs Part 2 in the app shell until the team's shared clock and dispatch are wired. */
final class ReservationStationPreview {
    final RegisterFiles registers;
    final ReservationStations stations;
    final InstructionQueueManager queue;
    private final ParsedProgram program;
    private boolean branchPending;
    private int cycle;

    ReservationStationPreview(ParsedProgram program) {
        this.program = program;
        registers = demoRegisters();
        stations = new ReservationStations(registers, 3, 2, 2, Map.of());
        queue = new InstructionQueueManager(program, 8);
        queue.fetchNext(null);
    }

    ReservationStationPreview(ReservationStationPreview source) {
        program = source.program;
        registers = new RegisterFiles(source.registers);
        stations = new ReservationStations(source.stations, registers);
        queue = new InstructionQueueManager(source.queue);
        branchPending = source.branchPending;
        cycle = source.cycle;
    }

    private static RegisterFiles demoRegisters() {
        RegisterFiles demo = new RegisterFiles();
        demo.setInitialFloat(2, 12);
        demo.setInitialFloat(4, 3);
        demo.setInitialFloat(6, 2);
        return demo;
    }

    int cycle() {
        return cycle;
    }

    boolean isFinished() {
        return queue.isProgramFinished() && stations.isIdle() && !branchPending;
    }

    boolean needsMemoryUnit() {
        return stations.isIdle() && memoryAtHead();
    }

    private boolean memoryAtHead() {
        var waiting = queue.getQueuedInstructions();
        if (waiting.isEmpty()) return false;
        StationType type = waiting.get(0).opcode.getStationType();
        return type == StationType.LOAD || type == StationType.STORE;
    }

    String step() {
        cycle++;
        IssueResult issue = queue.issueStep(cycle, stations);
        if (issue.status == IssueResult.Status.ISSUED
                && issue.instruction.opcode.getStationType() == StationType.BRANCH) {
            branchPending = true;
        }
        String message = memoryAtHead() ? "Load/store waits for team integration" : issue.message;
        for (ReservationStations.BranchResult branch : stations.executeStep(cycle)) {
            branchPending = false;
            if (branch.taken()) {
                queue.flushAndRedirect(program.labelTable.get(branch.instruction().targetLabel));
            }
            message += branch.taken() ? " | Branch taken" : " | Branch fell through";
        }

        // The preview grants one oldest-ready request. The final policy belongs to the shared clock.
        CdbRequest winner = stations.getCdbRequests(cycle).stream()
                .min(Comparator.comparingInt(CdbRequest::readyCycle)
                        .thenComparingInt(request -> request.instruction().id)).orElse(null);
        if (winner != null) {
            stations.onCdbGranted(winner.tag(), cycle);
            message += " | " + winner.tag() + " wrote " + winner.instruction().dest;
        }
        if (!branchPending && queue.isEmpty()) queue.fetchNext(null);
        if (needsMemoryUnit()) return "Load/store waits for team integration";
        return isFinished() ? message + " | Finished" : message;
    }
}
