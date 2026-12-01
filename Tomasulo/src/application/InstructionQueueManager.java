package application;

import java.util.*;

public class InstructionQueueManager {
	private final ParsedProgram program;
	private final Deque<Instruction> queue;
	private final int maxQueueSize;

	private int pc;
	private int nextDynamicId;
	private boolean lastCycleStalled;

	public InstructionQueueManager(ParsedProgram program, int maxQueueSize) {
		this.program = program;
		this.maxQueueSize = maxQueueSize;
		this.queue = new ArrayDeque<>();
		this.pc = 0;
		this.nextDynamicId = 1;
		this.lastCycleStalled = false;
	}

	public InstructionQueueManager(InstructionQueueManager other) {
		this.program = other.program; // ParsedProgram is read-only
		this.maxQueueSize = other.maxQueueSize;
		this.pc = other.pc;
		this.nextDynamicId = other.nextDynamicId;
		this.lastCycleStalled = other.lastCycleStalled;
		this.queue = new ArrayDeque<>();
		for (Instruction inst : other.queue) {
			this.queue.addLast(new Instruction(inst));
		}
	}

	public Instruction fetchNext(BranchController branchController) {
		if (pc < 0 || pc >= program.instructions.size()) {
			return null;
		}

		Instruction template = program.instructions.get(pc);
		Instruction dynamicInst = template.copyWithNewId(nextDynamicId++);
		queue.addLast(dynamicInst);

		if (branchController != null) {
			pc = branchController.getNextPC(pc, dynamicInst);
		} else {
			pc++;
		}

		return dynamicInst;
	}

	public IssueResult issueStep(int currentCycle, ExecutionUnitDispatcher dispatcher) {
		Instruction head = queue.peekFirst();
		if (head == null) {
			lastCycleStalled = false;
			return IssueResult.empty();
		}

		StationType requiredType = head.opcode.getStationType();

		if (!dispatcher.hasFreeSlot(requiredType)) {
			lastCycleStalled = true;
			return IssueResult.stalled(head);
		}

		queue.pollFirst();
		head.issueCycle = currentCycle;
		String tag = dispatcher.dispatch(head, currentCycle);
		lastCycleStalled = false;

		return IssueResult.issued(head, tag);
	}

	public void flushAndRedirect(int correctPC) {
		queue.clear();
		this.pc = correctPC;
		this.lastCycleStalled = false;
	}

	public void reset() {
		queue.clear();
		this.pc = 0;
		this.nextDynamicId = 1;
		this.lastCycleStalled = false;
	}

	
	public List<Instruction> getQueuedInstructions() {
		return new ArrayList<>(queue);
	}

	public int getPC() {
		return pc;
	}

	public boolean isStalled() {
		return lastCycleStalled;
	}

	public boolean isEmpty() {
		return queue.isEmpty();
	}

	public boolean isProgramFinished() {
		return pc >= program.instructions.size() && queue.isEmpty();
	}
	
}
