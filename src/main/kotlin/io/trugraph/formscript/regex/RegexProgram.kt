package io.trugraph.formscript.regex

/**
 * A compiled pattern and the matcher that runs it.
 *
 * The program is a Thompson NFA: the matcher holds every state that is alive at a
 * position and steps them all at once, so the work is the length of the subject times
 * the size of the program. There is no backtracking, and a pattern cannot make the
 * matcher take longer than that (Spec-6.39).
 */
class RegexProgram internal constructor(private val code: List<Instruction>) {

    /**
     * Whether the pattern matches anywhere in the subject (Spec-6.40).
     *
     * The subject is a sequence of Unicode scalar values; the program matches a prefix
     * of it, so the answer is "does the pattern match somewhere", not "does it match
     * all of it".
     */
    fun matches(subject: String): Boolean {
        val input = subject.codePoints().toArray()
        val length = input.size
        var current = Threads(code.size)
        var next = Threads(code.size)
        current.add(code, 0, 0, input)
        var position = 0
        while (true) {
            if (current.matched) return true
            if (position >= length) return false
            next.clear()
            for (pc in current.states) {
                val instruction = code[pc]
                if (instruction is Instruction.Char && instruction.set.matches(input[position])) {
                    next.add(code, pc + 1, position + 1, input)
                }
            }
            val swap = current
            current = next
            next = swap
            position += 1
        }
    }

    internal sealed interface Instruction {
        /** Consume one scalar value out of a set. */
        data class Char(val set: CharSet) : Instruction

        /** Take the first branch, or the second one. */
        data class Split(val first: Int, val second: Int) : Instruction

        /** Continue at another instruction. */
        data class Jmp(val target: Int) : Instruction

        /** The start of the subject. */
        data object AssertStart : Instruction

        /** The end of the subject. */
        data object AssertEnd : Instruction

        /** A word boundary, or the absence of one. */
        data class AssertWordBoundary(val negated: Boolean) : Instruction

        /** The pattern matched. */
        data object Match : Instruction
    }

    /** The states that are alive at one position of the subject. */
    private class Threads(size: Int) {
        /** The states that are about to consume a scalar value. */
        val states: MutableList<Int> = mutableListOf()

        /** The states that were already reached at this position. */
        private val seen: IntArray = IntArray(size)

        private var generation = 1

        /** Whether the pattern matched at this position. */
        var matched: Boolean = false
            private set

        fun clear() {
            states.clear()
            matched = false
            generation += 1
        }

        /** Adds a state and everything it leads to. */
        fun add(code: List<Instruction>, pc: Int, position: Int, input: IntArray) {
            val stack = ArrayDeque<Int>()
            stack.addLast(pc)
            while (stack.isNotEmpty()) {
                val current = stack.removeLast()
                if (current >= seen.size) continue
                if (seen[current] == generation) continue
                seen[current] = generation
                when (val instruction = code[current]) {
                    is Instruction.Jmp -> stack.addLast(instruction.target)
                    is Instruction.Split -> {
                        stack.addLast(instruction.second)
                        stack.addLast(instruction.first)
                    }
                    is Instruction.AssertStart -> if (position == 0) stack.addLast(current + 1)
                    is Instruction.AssertEnd -> if (position == input.size) stack.addLast(current + 1)
                    is Instruction.AssertWordBoundary -> {
                        val boundary = isWordBoundary(input, position)
                        if (boundary != instruction.negated) stack.addLast(current + 1)
                    }
                    is Instruction.Char -> states.add(current)
                    is Instruction.Match -> matched = true
                }
            }
        }

        /** Whether the position is between a word character and a non-word one. */
        private fun isWordBoundary(input: IntArray, position: Int): Boolean {
            val before = position > 0 && isWordCharacter(input[position - 1])
            val after = position < input.size && isWordCharacter(input[position])
            return before != after
        }

        /** Whether the scalar value is one of the ASCII word characters. */
        private fun isWordCharacter(codePoint: Int): Boolean =
            (codePoint >= '0'.code && codePoint <= '9'.code) ||
                (codePoint >= 'A'.code && codePoint <= 'Z'.code) ||
                (codePoint >= 'a'.code && codePoint <= 'z'.code) ||
                codePoint == '_'.code
    }

    companion object {

        /** Compiles a pattern of the dialect; throws when the pattern is not one. */
        fun compile(pattern: String): RegexProgram {
            val codePoints = pattern.codePoints().toArray()
            val node = PatternParser(codePoints).parse()
            return Compiler().build(node)
        }
    }
}

/** The compiler of a parsed pattern into a program. */
private class Compiler {

    private val code = mutableListOf<RegexProgram.Instruction>()

    /** Compiles a node into a program that may match anywhere in the subject. */
    fun build(node: RegexNode): RegexProgram {
        // The search prefix: any number of scalar values, so that the pattern may start
        // at any position of the subject.
        val split = emit(RegexProgram.Instruction.Split(0, 0))
        val consume = emit(RegexProgram.Instruction.Char(CharSet.ALL))
        emit(RegexProgram.Instruction.Jmp(split))
        val pattern = compile(node)
        patch(split, first = consume, second = pattern)
        emit(RegexProgram.Instruction.Match)
        return RegexProgram(code)
    }

    private fun compile(node: RegexNode): Int = when (node) {
        is RegexNode.Literal -> {
            val entry = here()
            for (codePoint in node.codePoints) emit(RegexProgram.Instruction.Char(CharSet.of(codePoint)))
            entry
        }
        is RegexNode.CharMatch -> {
            val entry = here()
            emit(RegexProgram.Instruction.Char(node.set))
            entry
        }
        is RegexNode.StartAnchor -> {
            val entry = here()
            emit(RegexProgram.Instruction.AssertStart)
            entry
        }
        is RegexNode.EndAnchor -> {
            val entry = here()
            emit(RegexProgram.Instruction.AssertEnd)
            entry
        }
        is RegexNode.WordBoundary -> {
            val entry = here()
            emit(RegexProgram.Instruction.AssertWordBoundary(node.negated))
            entry
        }
        is RegexNode.Empty -> here()
        is RegexNode.Sequence -> {
            val entry = here()
            for (part in node.parts) compile(part)
            entry
        }
        is RegexNode.Alternation -> compileAlternation(node)
        is RegexNode.Repeat -> compileRepeat(node)
    }

    private fun compileAlternation(node: RegexNode.Alternation): Int {
        val entry = here()
        val splits = mutableListOf<Int>()
        val exits = mutableListOf<Int>()
        for (option in node.options) {
            val split = emit(RegexProgram.Instruction.Split(0, 0))
            splits += split
            val optionEntry = compile(option)
            patch(split, first = optionEntry)
            exits += emit(RegexProgram.Instruction.Jmp(0))
        }
        val end = here()
        for (index in splits.indices) {
            val second = if (index + 1 < splits.size) splits[index + 1] else end
            patch(splits[index], second = second)
        }
        for (exit in exits) patchJump(exit, end)
        return entry
    }

    private fun compileRepeat(node: RegexNode.Repeat): Int {
        val entry = here()
        val min = node.min
        val max = node.max
        for (index in 0 until min) compile(node.node)

        if (max == null) {
            val split = emit(RegexProgram.Instruction.Split(0, 0))
            val body = compile(node.node)
            emit(RegexProgram.Instruction.Jmp(split))
            val end = here()
            patch(split, first = if (node.greedy) body else end, second = if (node.greedy) end else body)
            return entry
        }

        val splits = mutableListOf<Int>()
        val bodies = mutableListOf<Int>()
        for (index in min until max) {
            val split = emit(RegexProgram.Instruction.Split(0, 0))
            splits += split
            bodies += compile(node.node)
        }
        val end = here()
        for (index in splits.indices) {
            val body = bodies[index]
            patch(splits[index], first = if (node.greedy) body else end, second = if (node.greedy) end else body)
        }
        return entry
    }

    private fun emit(instruction: RegexProgram.Instruction): Int {
        code += instruction
        return code.size - 1
    }

    private fun here(): Int = code.size

    private fun patch(pc: Int, first: Int = -1, second: Int = -1) {
        val instruction = code[pc]
        if (instruction is RegexProgram.Instruction.Split) {
            code[pc] = instruction.copy(
                first = if (first >= 0) first else instruction.first,
                second = if (second >= 0) second else instruction.second,
            )
        }
    }

    private fun patchJump(pc: Int, target: Int) {
        val instruction = code[pc]
        if (instruction is RegexProgram.Instruction.Jmp) code[pc] = instruction.copy(target = target)
    }
}
