package com.craftinginterpreters.lox;

public class Lox {
    public static void main(String[] args) {
        String source =
                "var a = 0;\n" +
                        "var b = 1;\n" +
                        "for (var i = 0; i < 10; i = i + 1) {\n" +
                        "  print a;\n" +
                        "  var temp = a;\n" +
                        "  a = b;\n" +
                        "  b = temp + b;\n" +
                        "}";

        Chunk chunk = new Chunk();
        Compiler compiler = new Compiler(source, chunk);

        if (!compiler.compile()) {
            System.err.println("Compilation failed");
            return;
        }

        chunk.disassembleChunk("compiled bytecode");

        VM vm = new VM();
        System.out.println("Execution result:");
        vm.interpret(chunk);
    }
}