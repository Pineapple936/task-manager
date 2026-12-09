package com.team.task_manager.service.algorithm;

import com.team.task_manager.service.algorithm.entity.AlgorithmResult;
import java.util.function.Supplier;

public final class AlgorithmTimer {
    private AlgorithmTimer() {
    }

    public static <T> AlgorithmResult<T> measure(
            Supplier<T> algorithm
    ) {
        long start = System.nanoTime();
        T result = algorithm.get();
        double executionTimeMs = (System.nanoTime() - start) / 1_000_000.0;
        return new AlgorithmResult<>(
                result,
                executionTimeMs
        );
    }
}
