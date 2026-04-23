package com.craftinginterpreters.lox;

import java.util.ArrayList;
import java.util.List;

public class Compiler {
    private static class Local {
        Token name;
        int depth;
        Local(Token name, int depth) { this.name = name; this.depth = depth; }
    }

    private final Scanner scanner;
    private final Chunk chunk;
    private Token current;
    private Token previous;
    private boolean hadError = false;
    private boolean panicMode = false;

    private final List<Local> locals = new ArrayList<>();
    private int scopeDepth = 0;

    public Compiler(String source, Chunk chunk) {
        this.scanner = new Scanner(source);
        this.chunk = chunk;
    }

    public boolean compile() {
        advance();
        while (!match(TokenType.EOF)) {
            declaration();
        }
        emitByte(OpCode.OP_RETURN.ordinal());
        return !hadError;
    }

    private void advance() {
        previous = current;
        while (true) {
            current = scanner.scanToken();
            if (current.type != TokenType.ERROR) break;
            errorAtCurrent(current.text);
        }
    }

    private boolean match(TokenType type) {
        if (current.type == type) {
            advance();
            return true;
        }
        return false;
    }

    private void consume(TokenType type, String message) {
        if (current.type == type) { advance(); return; }
        errorAtCurrent(message);
    }

    private void emitByte(int byteVal) { chunk.writeChunk((byte) byteVal, previous.line); }
    private void emitBytes(int byte1, int byte2) { emitByte(byte1); emitByte(byte2); }

    private int emitJump(int instruction) {
        emitByte(instruction);
        emitByte(0xff);
        emitByte(0xff);
        return chunk.code.size() - 2;
    }

    private void patchJump(int offset) {
        int jump = chunk.code.size() - offset - 2;
        if (jump > 65535) error("Too much code to jump over.");
        chunk.code.set(offset, (byte)((jump >> 8) & 0xff));
        chunk.code.set(offset + 1, (byte)(jump & 0xff));
    }

    private void emitLoop(int loopStart) {
        emitByte(OpCode.OP_LOOP.ordinal());
        int offset = chunk.code.size() - loopStart + 2;
        if (offset > 65535) error("Loop body too large.");
        emitByte((offset >> 8) & 0xff);
        emitByte(offset & 0xff);
    }

    private void declaration() {
        if (match(TokenType.VAR)) {
            varDeclaration();
        } else {
            statement();
        }
    }

    private void varDeclaration() {
        consume(TokenType.IDENTIFIER, "Expect variable name.");
        Token name = previous;
        int global = 0;
        if (scopeDepth == 0) {
            global = chunk.addConstant(name.text);
        } else {
            for (int i = locals.size() - 1; i >= 0; i--) {
                Local local = locals.get(i);
                if (local.depth != -1 && local.depth < scopeDepth) break;
                if (name.text.equals(local.name.text)) {
                    error("Already a variable with this name in this scope.");
                }
            }
            locals.add(new Local(name, -1));
        }

        if (match(TokenType.EQUAL)) {
            expression();
        } else {
            emitByte(OpCode.OP_NIL.ordinal());
        }
        consume(TokenType.SEMICOLON, "Expect ; after variable declaration.");

        if (scopeDepth == 0) {
            emitBytes(OpCode.OP_DEFINE_GLOBAL.ordinal(), global);
        } else {
            locals.get(locals.size() - 1).depth = scopeDepth;
        }
    }

    private void statement() {
        if (match(TokenType.PRINT)) {
            printStatement();
        } else if (match(TokenType.IF)) {
            ifStatement();
        } else if (match(TokenType.WHILE)) {
            whileStatement();
        } else if (match(TokenType.FOR)) {
            forStatement();
        } else if (match(TokenType.LEFT_BRACE)) {
            beginScope();
            block();
            endScope();
        } else {
            expressionStatement();
        }
    }

    private void ifStatement() {
        consume(TokenType.LEFT_PAREN, "Expect '(' after 'if'.");
        expression();
        consume(TokenType.RIGHT_PAREN, "Expect ')' after condition.");

        int thenJump = emitJump(OpCode.OP_JUMP_IF_FALSE.ordinal());
        emitByte(OpCode.OP_POP.ordinal());
        statement();

        int elseJump = emitJump(OpCode.OP_JUMP.ordinal());
        patchJump(thenJump);
        emitByte(OpCode.OP_POP.ordinal());

        if (match(TokenType.ELSE)) statement();
        patchJump(elseJump);
    }

    private void whileStatement() {
        int loopStart = chunk.code.size();
        consume(TokenType.LEFT_PAREN, "Expect '(' after 'while'.");
        expression();
        consume(TokenType.RIGHT_PAREN, "Expect ')' after condition.");

        int exitJump = emitJump(OpCode.OP_JUMP_IF_FALSE.ordinal());
        emitByte(OpCode.OP_POP.ordinal());
        statement();
        emitLoop(loopStart);

        patchJump(exitJump);
        emitByte(OpCode.OP_POP.ordinal());
    }

    private void forStatement() {
        beginScope();
        consume(TokenType.LEFT_PAREN, "Expect '(' after 'for'.");

        if (match(TokenType.SEMICOLON)) {
        } else if (match(TokenType.VAR)) {
            varDeclaration();
        } else {
            expressionStatement();
        }

        int loopStart = chunk.code.size();
        int exitJump = -1;
        if (!match(TokenType.SEMICOLON)) {
            expression();
            consume(TokenType.SEMICOLON, "Expect ';' after loop condition.");
            exitJump = emitJump(OpCode.OP_JUMP_IF_FALSE.ordinal());
            emitByte(OpCode.OP_POP.ordinal());
        }

        if (!match(TokenType.RIGHT_PAREN)) {
            int bodyJump = emitJump(OpCode.OP_JUMP.ordinal());
            int incrementStart = chunk.code.size();
            expression();
            emitByte(OpCode.OP_POP.ordinal());
            consume(TokenType.RIGHT_PAREN, "Expect ')' after for clauses.");
            emitLoop(loopStart);
            loopStart = incrementStart;
            patchJump(bodyJump);
        }

        statement();
        emitLoop(loopStart);

        if (exitJump != -1) {
            patchJump(exitJump);
            emitByte(OpCode.OP_POP.ordinal());
        }
        endScope();
    }

    private void beginScope() { scopeDepth++; }

    private void endScope() {
        scopeDepth--;
        while (locals.size() > 0 && locals.get(locals.size() - 1).depth > scopeDepth) {
            emitByte(OpCode.OP_POP.ordinal());
            locals.remove(locals.size() - 1);
        }
    }

    private void block() {
        while (!match(TokenType.RIGHT_BRACE) && !match(TokenType.EOF)) {
            declaration();
        }
    }

    private void printStatement() {
        expression();
        consume(TokenType.SEMICOLON, "Expect ; after value.");
        emitByte(OpCode.OP_PRINT.ordinal());
    }

    private void expressionStatement() {
        expression();
        consume(TokenType.SEMICOLON, "Expect ; after expression.");
        emitByte(OpCode.OP_POP.ordinal());
    }

    private void expression() { parsePrecedence(Precedence.ASSIGNMENT); }

    private void literal() {
        switch (previous.type) {
            case FALSE: emitByte(OpCode.OP_FALSE.ordinal()); break;
            case NIL: emitByte(OpCode.OP_NIL.ordinal()); break;
            case TRUE: emitByte(OpCode.OP_TRUE.ordinal()); break;
            default: return;
        }
    }

    private void number() {
        double value = Double.parseDouble(previous.text);
        emitBytes(OpCode.OP_CONSTANT.ordinal(), chunk.addConstant(value));
    }

    private void string() {
        String value = previous.text.substring(1, previous.text.length() - 1);
        emitBytes(OpCode.OP_CONSTANT.ordinal(), chunk.addConstant(value));
    }

    private void variable() {
        namedVariable(previous);
    }

    private void namedVariable(Token name) {
        int arg = resolveLocal(name);
        boolean canAssign = true;

        if (match(TokenType.EQUAL)) {
            expression();
            if (arg != -1) {
                emitBytes(OpCode.OP_SET_LOCAL.ordinal(), arg);
            } else {
                emitBytes(OpCode.OP_SET_GLOBAL.ordinal(), chunk.addConstant(name.text));
            }
        } else {
            if (arg != -1) {
                emitBytes(OpCode.OP_GET_LOCAL.ordinal(), arg);
            } else {
                emitBytes(OpCode.OP_GET_GLOBAL.ordinal(), chunk.addConstant(name.text));
            }
        }
    }

    private int resolveLocal(Token name) {
        for (int i = locals.size() - 1; i >= 0; i--) {
            Local local = locals.get(i);
            if (name.text.equals(local.name.text)) {
                if (local.depth == -1) error("Can't read local variable in its own initializer.");
                return i;
            }
        }
        return -1;
    }

    private void grouping() {
        expression();
        consume(TokenType.RIGHT_PAREN, "Expect right parenthesis after expression.");
    }

    private void unary() {
        TokenType operatorType = previous.type;
        parsePrecedence(Precedence.UNARY);
        if (operatorType == TokenType.MINUS) emitByte(OpCode.OP_NEGATE.ordinal());
        else if (operatorType == TokenType.BANG) emitByte(OpCode.OP_NOT.ordinal());
    }

    private void binary() {
        TokenType operatorType = previous.type;
        ParseRule rule = getRule(operatorType);
        parsePrecedence(Precedence.values()[rule.precedence.ordinal() + 1]);

        switch (operatorType) {
            case BANG_EQUAL: emitBytes(OpCode.OP_EQUAL.ordinal(), OpCode.OP_NOT.ordinal()); break;
            case EQUAL_EQUAL: emitByte(OpCode.OP_EQUAL.ordinal()); break;
            case GREATER: emitByte(OpCode.OP_GREATER.ordinal()); break;
            case GREATER_EQUAL: emitBytes(OpCode.OP_LESS.ordinal(), OpCode.OP_NOT.ordinal()); break;
            case LESS: emitByte(OpCode.OP_LESS.ordinal()); break;
            case LESS_EQUAL: emitBytes(OpCode.OP_GREATER.ordinal(), OpCode.OP_NOT.ordinal()); break;
            case PLUS: emitByte(OpCode.OP_ADD.ordinal()); break;
            case MINUS: emitByte(OpCode.OP_SUBTRACT.ordinal()); break;
            case STAR: emitByte(OpCode.OP_MULTIPLY.ordinal()); break;
            case SLASH: emitByte(OpCode.OP_DIVIDE.ordinal()); break;
            default: return;
        }
    }

    private void and_() {
        int endJump = emitJump(OpCode.OP_JUMP_IF_FALSE.ordinal());
        emitByte(OpCode.OP_POP.ordinal());
        parsePrecedence(Precedence.AND);
        patchJump(endJump);
    }

    private void or_() {
        int elseJump = emitJump(OpCode.OP_JUMP_IF_FALSE.ordinal());
        int endJump = emitJump(OpCode.OP_JUMP.ordinal());
        patchJump(elseJump);
        emitByte(OpCode.OP_POP.ordinal());
        parsePrecedence(Precedence.OR);
        patchJump(endJump);
    }

    private void parsePrecedence(Precedence precedence) {
        advance();
        Runnable prefixRule = getRule(previous.type).prefix;
        if (prefixRule == null) { error("Expect expression."); return; }
        prefixRule.run();

        while (precedence.ordinal() <= getRule(current.type).precedence.ordinal()) {
            advance();
            Runnable infixRule = getRule(previous.type).infix;
            infixRule.run();
        }
    }

    private ParseRule getRule(TokenType type) {
        switch (type) {
            case LEFT_PAREN: return new ParseRule(this::grouping, null, Precedence.NONE);
            case MINUS: return new ParseRule(this::unary, this::binary, Precedence.TERM);
            case PLUS: return new ParseRule(null, this::binary, Precedence.TERM);
            case SLASH: return new ParseRule(null, this::binary, Precedence.FACTOR);
            case STAR: return new ParseRule(null, this::binary, Precedence.FACTOR);
            case BANG: return new ParseRule(this::unary, null, Precedence.NONE);
            case BANG_EQUAL: return new ParseRule(null, this::binary, Precedence.EQUALITY);
            case EQUAL_EQUAL: return new ParseRule(null, this::binary, Precedence.EQUALITY);
            case GREATER: return new ParseRule(null, this::binary, Precedence.COMPARISON);
            case GREATER_EQUAL: return new ParseRule(null, this::binary, Precedence.COMPARISON);
            case LESS: return new ParseRule(null, this::binary, Precedence.COMPARISON);
            case LESS_EQUAL: return new ParseRule(null, this::binary, Precedence.COMPARISON);
            case NIL: return new ParseRule(this::literal, null, Precedence.NONE);
            case TRUE: return new ParseRule(this::literal, null, Precedence.NONE);
            case FALSE: return new ParseRule(this::literal, null, Precedence.NONE);
            case NUMBER: return new ParseRule(this::number, null, Precedence.NONE);
            case STRING: return new ParseRule(this::string, null, Precedence.NONE);
            case IDENTIFIER: return new ParseRule(this::variable, null, Precedence.NONE);
            case AND: return new ParseRule(null, this::and_, Precedence.AND);
            case OR: return new ParseRule(null, this::or_, Precedence.OR);
            default: return new ParseRule(null, null, Precedence.NONE);
        }
    }

    private void errorAtCurrent(String message) { errorAt(current, message); }
    private void error(String message) { errorAt(previous, message); }
    private void errorAt(Token token, String message) {
        if (panicMode) return;
        panicMode = true;
        System.err.println("Error: " + message);
        hadError = true;
    }

    private static class ParseRule {
        Runnable prefix; Runnable infix; Precedence precedence;
        ParseRule(Runnable prefix, Runnable infix, Precedence precedence) {
            this.prefix = prefix; this.infix = infix; this.precedence = precedence;
        }
    }
}