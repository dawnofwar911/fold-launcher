package app.lawnchair.debug

/**
 * Keeping a runaway stack trace from filling the debug logs (see CrashTrimTest).
 *
 * 1 Jan 2027 19:38 (Alex, build 523): one StackOverflowError wrote about 9,000 repeated frames,
 * 8 MB in crash.txt, and its AndroidRuntime lines filled both fold.log files, so the report lost
 * everything logged before the crash. A trace is now kept to its first [HEAD] and last [TAIL]
 * lines, and the log reader keeps at most [MAX_RUNTIME_LINES] AndroidRuntime lines in a row.
 */
object CrashTrim {
    const val HEAD = 200
    const val TAIL = 80
    const val MAX_RUNTIME_LINES = 400

    /** [trace] with the middle left out when it is longer than [head] + [tail] lines. */
    fun trimTrace(trace: String, head: Int = HEAD, tail: Int = TAIL): String {
        val lines = trace.split('\n')
        if (lines.size <= head + tail) return trace
        val left = lines.size - head - tail
        return (lines.take(head) + "\t... $left lines left out (repeating frames) ..." + lines.takeLast(tail))
            .joinToString("\n")
    }

    /** Whether a logcat line (threadtime) is from AndroidRuntime. */
    fun isRuntimeLine(line: String): Boolean = line.contains(" AndroidRuntime: ")

    /**
     * Feeds the log reader's lines through in order: [accept] gives the lines to write for each
     * one (none while a run of AndroidRuntime lines is past the limit, then one note line before
     * the next other line).
     */
    class RuntimeRunLimiter(private val max: Int = MAX_RUNTIME_LINES) {
        private var run = 0
        private var dropped = 0

        fun accept(line: String): List<String> {
            if (isRuntimeLine(line)) {
                run++
                if (run <= max) return listOf(line)
                dropped++
                return emptyList()
            }
            run = 0
            if (dropped == 0) return listOf(line)
            val note = "===== FoldLog: $dropped AndroidRuntime lines left out (the whole trace is in crash.txt, trimmed)"
            dropped = 0
            return listOf(note, line)
        }
    }
}
