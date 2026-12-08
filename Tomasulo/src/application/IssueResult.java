package application;

public class IssueResult {
	public enum Status{ISSUED, STALLED, QUEUE_EMPTY}
	
	public final Status status;
	public final Instruction instruction;
	public final String assignedTag; //"A1", "L1" or null if stalled/empty
	public final String message;
	
	
	private IssueResult(Status status, Instruction instruction, String assignedTag, String message) {
        this.status = status;
        this.instruction = instruction;
        this.assignedTag = assignedTag;
        this.message = message;
    }
	
	public static IssueResult issued(Instruction inst, String tag) {
		return new IssueResult(Status.ISSUED, inst, tag, "Issued to "+tag);
	}
	
	public static IssueResult stalled(Instruction inst) {
        return new IssueResult(Status.STALLED, inst, null,
                "Structural Stall: No free " + inst.opcode.getStationType() + " slot");
    }

    /** Stalled for a given reason (structural, or an address clash for loads/stores). */
    public static IssueResult stalled(Instruction inst, String reason) {
        return new IssueResult(Status.STALLED, inst, null, "Stall: " + reason);
    }

    public static IssueResult empty() {
        return new IssueResult(Status.QUEUE_EMPTY, null, null, "Instruction queue is empty");
    }
}
