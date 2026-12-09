package com.team.task_manager.controller.task.entity.request;

import com.team.task_manager.service.task.entity.sort.SortAlgorithm;
import com.team.task_manager.service.task.entity.sort.TopNAlgorithm;
import jakarta.validation.constraints.NotNull;

public record UpdateTaskAlgorithmSettingsRequest(
        @NotNull(message = "Необходимо выбрать алгоритм сортировки")
        SortAlgorithm sortAlgorithm,
        @NotNull(message = "Необходимо выбрать алгоритм Top N")
        TopNAlgorithm topNAlgorithm
) {
}
