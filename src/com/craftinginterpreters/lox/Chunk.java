package com.craftinginterpreters.lox;

import java.util.ArrayList;
import java.util.List;

public class Chunk {
    public final List<Byte> code = new ArrayList<>();
    public final List<Integer> lines = new ArrayList<>();
    public final ValueArray constants = new ValueArray();

    public void writeChunk(byte byteValue, int line) {
        code.add(byteValue);
        lines.add(line);
    }

    public int addConstant(Object value) {
        return constants.writeValue(value);
    }

    public void disassembleChunk(String name) {
        System.out.println("== " + name + " ==");
        int offset = 0;
        while (offset < code.size()) {
            offset = disassembleInstruction(offset);
        }
    }

    public int disassembleInstruction(int offset) {
        System.out.print(String.format("%04d ", offset));
        byte instruction = code.get(offset);
        OpCode[] opcodes = OpCode.values();

        if (instruction >= 0 && instruction < opcodes.length) {
            OpCode op = opcodes[instruction];
            switch (op) {
                case OP_CONSTANT:
                case OP_DEFINE_GLOBAL:
                case OP_GET_GLOBAL:
                case OP_SET_GLOBAL:
                    int constant = Byte.toUnsignedInt(code.get(offset + 1));
                    System.out.print(String.format("%-16s %4d [", op.name(), constant));
                    Object val = constants.values.get(constant);
                    if (val instanceof String) System.out.print("\"" + val + "\"");
                    else System.out.print(val);
                    System.out.println("]");
                    return offset + 2;
                case OP_GET_LOCAL:
                case OP_SET_LOCAL:
                    int slot = Byte.toUnsignedInt(code.get(offset + 1));
                    System.out.println(String.format("%-16s %4d", op.name(), slot));
                    return offset + 2;
                case OP_JUMP:
                case OP_JUMP_IF_FALSE:
                case OP_LOOP:
                    int jump = ((code.get(offset + 1) & 0xFF) << 8) | (code.get(offset + 2) & 0xFF);
                    int jumpOffset = op == OpCode.OP_LOOP ? offset + 3 - jump : offset + 3 + jump;
                    System.out.println(String.format("%-16s %4d -> %d", op.name(), offset, jumpOffset));
                    return offset + 3;
                default:
                    System.out.println(op.name());
                    return offset + 1;
            }
        } else {
            System.out.println("Unknown opcode " + instruction);
            return offset + 1;
        }
    }
}