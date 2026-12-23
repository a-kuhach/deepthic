package com.freemaf.agent;

public final class ExecutionLogger {

    private ExecutionLogger() {
    }

    public static void save(ExecutionResult result) {
        HistoryService.write("executions", LogReporter.build(result));
    }

}
