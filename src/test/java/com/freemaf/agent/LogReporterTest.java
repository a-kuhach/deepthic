package com.freemaf.agent;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LogReporterTest {

    @Test
    void buildContainsHeadersInOrder() {
        ExecutionResult result = new ExecutionResult("out", "err", 0);
        String log = LogReporter.build(result);
        int stdoutIdx = log.indexOf("### STDOUT");
        int stderrIdx = log.indexOf("### STDERR");
        int exitIdx = log.indexOf("### EXIT_CODE");
        assertTrue(stdoutIdx >= 0);
        assertTrue(stderrIdx > stdoutIdx);
        assertTrue(exitIdx > stderrIdx);
    }

    @Test
    void buildHandlesNullStdoutAndStderr() {
        ExecutionResult result = new ExecutionResult(null, null, 42);
        String log = LogReporter.build(result);
        assertNotNull(log);
        assertTrue(log.contains("### STDOUT"));
        assertTrue(log.contains("### STDERR"));
        assertTrue(log.contains("42"));
    }

    @Test
    void buildRendersExitCode() {
        ExecutionResult result = new ExecutionResult("o", "e", 123);
        String log = LogReporter.build(result);
        assertTrue(log.contains("123"));
    }
}
