package com.team.task_manager.service.algorithm.entity;

public record AlgorithmResult<T>(
        T result,
        Double executionTimeMs
) {
}
