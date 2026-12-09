package com.team.task_manager.service.task;

import com.team.task_manager.repository.task.algorithm.TaskAlgorithmSettingsRepository;
import com.team.task_manager.repository.task.algorithm.entity.TaskAlgorithmSettingsDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TaskAlgorithmSettingsService {
    private final TaskAlgorithmSettingsRepository repository;

    @Transactional(readOnly = true)
    public TaskAlgorithmSettingsDto find() {
        return repository.find();
    }

    @Transactional
    public void update(
            TaskAlgorithmSettingsDto settings
    ) {
        repository.update(settings);
    }
}
