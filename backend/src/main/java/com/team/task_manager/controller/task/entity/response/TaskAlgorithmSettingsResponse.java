package com.team.task_manager.controller.task.entity.response;

import com.team.task_manager.service.task.entity.sort.SortAlgorithm;
import com.team.task_manager.service.task.entity.sort.TopNAlgorithm;

public record TaskAlgorithmSettingsResponse(
        SortAlgorithm sortAlgorithm,
        TopNAlgorithm topNAlgorithm
) {
}
