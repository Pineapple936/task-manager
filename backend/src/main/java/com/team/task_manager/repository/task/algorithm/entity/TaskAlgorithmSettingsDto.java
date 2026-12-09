package com.team.task_manager.repository.task.algorithm.entity;

import com.team.task_manager.service.task.entity.sort.SortAlgorithm;
import com.team.task_manager.service.task.entity.sort.TopNAlgorithm;

public record TaskAlgorithmSettingsDto(
        SortAlgorithm sortAlgorithm,
        TopNAlgorithm topNAlgorithm
) {
}
