package com.team.task_manager.repository.task.algorithm;

import com.team.task_manager.repository.task.algorithm.entity.TaskAlgorithmSettingsDto;

public interface TaskAlgorithmSettingsRepository {
    TaskAlgorithmSettingsDto find();

    void update(
            TaskAlgorithmSettingsDto settings
    );
}
