package application;

import java.util.HashMap;
import java.util.*;
import java.io.IOException;
import java.lang.reflect.Array;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AssemblyParser {
	private static final Pattern MEM_PATTERN = Pattern.compile("^(-?\\d+)\\((R\\d+)\\)$");
	private static final Pattern INT_REG = Pattern.compile("^R([0-9]|[12][0-9]|3[01])$");
	private static final Pattern FP_REG = Pattern.compile("^F([0-9]|[12][0-9]|3[01])$");

	public ParsedProgram parseFile(Path filePath) throws IOException, ParseException {
		return parseLines(Files.readAllLines(filePath));
	}

	public ParsedProgram parseLines(List<String> rawLines) throws ParseException {
		Map<String, Integer> labelTable = new HashMap<>();
		List<LineEntry> cleanedLines = new ArrayList<>();

		// strip comments and collect labels
		for (int i = 0; i < rawLines.size(); i++) {
			int lineNum = i + 1;
			String line = stripComments(rawLines.get(i)).trim();

			if (line.isEmpty())
				continue;

			if (line.contains(":")) {
				String[] parts = line.split(":");
				String label = parts[0].trim().toUpperCase();
				if (label.isEmpty() || label.contains(" ")) {
					throw new ParseException(lineNum, "Invalid label '" + label + "'");
				}
				if (labelTable.containsKey(label)) {
					throw new ParseException(lineNum, "Duplicate Label '" + label + "'");
				}
				labelTable.put(label, cleanedLines.size());
				if(parts.length < 2) {
					continue;
				}
				line = parts[1].trim();
				if (line.isEmpty())
					continue; 
			}
			
			cleanedLines.add(new LineEntry(lineNum, line));
		}
		
		// pass again to parse the instructions
		List<Instruction> instructions = new ArrayList<>();

		for (int pc = 0; pc < cleanedLines.size(); pc++) {
			
			LineEntry entry = cleanedLines.get(pc);

			instructions.add(parseInstruction(entry.text, pc, entry.lineNum, labelTable));
		}
		
		return new ParsedProgram(instructions, labelTable);

	}

	private Instruction parseInstruction(String line, int pc, int lineNum, Map<String, Integer> labelTable)
			throws ParseException {
		String[] headTail = line.split("\\s+", 2);
		if (headTail.length < 2)
			throw new ParseException(lineNum, "Missing operand for '" + line + "'");

		Opcode opcode = parseOpcode(headTail[0], lineNum);
		String[] ops = Arrays.stream(headTail[1].split(",")).map(String::trim).map(String::toUpperCase)
				.toArray(String[]::new);

		switch (opcode.getStationType()) {
		case FP_ADD:
		case FP_MUL:
			expectCount(ops, 3, lineNum);
			validateReg(ops[0], true, lineNum);
			validateReg(ops[1], true, lineNum);
			validateReg(ops[2], true, lineNum);
			return new Instruction(pc, pc, line, opcode, ops[0], ops[1], ops[2], null, null);
		case INT_ALU:
			expectCount(ops, 3, lineNum);
			validateReg(ops[0], false, lineNum);
			validateReg(ops[1], false, lineNum);
			if (isImmediateOp(opcode)) {
				int imm = parseImmediate(ops[2], lineNum);
				return new Instruction(pc, pc, line, opcode, ops[0], ops[1], null, imm, null);
			} else {
				validateReg(ops[2], false, lineNum);
				return new Instruction(pc, pc, line, opcode, ops[0], ops[1], ops[2], null, null);
			}
		case LOAD:
		case STORE:
			expectCount(ops, 2, lineNum);
			boolean isFpMem = opcode.name().contains("_");
			validateReg(ops[0], isFpMem, lineNum);
			Matcher m = MEM_PATTERN.matcher(ops[1]);
			if (!m.matches()) {
				throw new ParseException(lineNum, "Invalid memory operand '" + ops[1] + "'. Expected offset(Rx).");
			}
			int offset = Integer.parseInt(m.group(1));
			String baseReg = m.group(2);
			validateReg(baseReg, false, lineNum);

			if (opcode.getStationType() == StationType.LOAD) {
				return new Instruction(pc, pc, line, opcode, ops[0], baseReg, null, offset, null);
			} else {
				// Store: dest=null, src1=baseReg, src2=valueReg
				return new Instruction(pc, pc, line, opcode, null, baseReg, ops[0], offset, null);
			}
		case BRANCH:
			boolean isZeroBranch = (opcode == Opcode.BEQZ || opcode == Opcode.BNEZ);
			expectCount(ops, isZeroBranch ? 2 : 3, lineNum);
			validateReg(ops[0], false, lineNum);
			String src2 = isZeroBranch ? "R0" : ops[1];
			if (!isZeroBranch)
				validateReg(ops[1], false, lineNum);
			String target = isZeroBranch ? ops[1] : ops[2];
			if (!labelTable.containsKey(target)) {
				throw new ParseException(lineNum, "Unknown branch label '" + target + "'");
			}
			return new Instruction(pc, pc, line, opcode, null, ops[0], src2, null, target);

		default:
			throw new ParseException(lineNum, "Unsupported opcode: " + opcode);
		}
	}
	
	private String stripComments(String line) {
		int idx = line.indexOf("//");
		if(idx != -1) line = line.substring(0, idx);
		idx = line.indexOf(";");
		if(idx != -1) line = line.substring(0, idx);
		return line;
		
	}
	
	private Opcode parseOpcode(String token, int lineNum) throws ParseException{
		try {
			return Opcode.valueOf(token.trim().toUpperCase().replace('.', '_'));
		}catch(IllegalArgumentException e) {
			throw new ParseException(lineNum, "Unknown opcode '" + token + "'");
		}
	}
	
	private boolean isImmediateOp(Opcode op) {
		return op == Opcode.ADDI || op == Opcode.SUBI || op == Opcode.DADDI;
	}
	
	private int parseImmediate(String token, int lineNum) throws ParseException {
        String clean = token.startsWith("#") ? token.substring(1) : token;
        try {
            return Integer.parseInt(clean);
        } catch (NumberFormatException e) {
            throw new ParseException(lineNum, "Invalid immediate value '" + token + "'");
        }
    }

    private void validateReg(String reg, boolean expectFp, int lineNum) throws ParseException {
        Pattern p = expectFp ? FP_REG : INT_REG;
        if (!p.matcher(reg).matches()) {
            throw new ParseException(lineNum, "Invalid " + (expectFp ? "FP" : "Integer") + " register '" + reg + "'");
        }
    }

    private void expectCount(String[] ops, int expected, int lineNum) throws ParseException {
        if (ops.length != expected) {
            throw new ParseException(lineNum, "Expected " + expected + " operands, found " + ops.length);
        }
    }

	private record LineEntry(int lineNum, String text) {
	}
	
	public static void main(String[] args) throws ParseException {
		// Mock dispatcher with only 1 FP_ADD slot to force a structural stall
		ExecutionUnitDispatcher mockDispatcher = new ExecutionUnitDispatcher() {
		    int fpAddFree = 1;

		    @Override
		    public boolean hasFreeSlot(StationType type) {
		        return type != StationType.FP_ADD || fpAddFree > 0;
		    }

		    @Override
		    public String dispatch(Instruction inst, int cycle) {
		        if (inst.opcode.getStationType() == StationType.FP_ADD) fpAddFree--;
		        return inst.opcode.getStationType().name() + "_1";
		    }
		};

		// Test with two ADD.D instructions back-to-back
		ParsedProgram prog = new AssemblyParser().parseLines(List.of(
		    "ADD.D F2, F4, F6",
		    "ADD.D F8, F10, F12"
		));
		InstructionQueueManager iq = new InstructionQueueManager(prog, 8);

		iq.fetchNext(null);
		iq.fetchNext(null);

		System.out.println(iq.issueStep(1, mockDispatcher).message); // Expected: Issued to FP_ADD_1
		System.out.println(iq.issueStep(2, mockDispatcher).message); // Expected: Structural Stall...
		System.out.println("Remaining in queue: " + iq.getQueuedInstructions().size()); // Expected: 1
	}
}
