package com.team.task_manager.controller.task;

import com.team.task_manager.controller.task.entity.TaskMapper;
import com.team.task_manager.controller.task.entity.request.UpdateTaskAlgorithmSettingsRequest;
import com.team.task_manager.controller.task.entity.response.TaskAlgorithmSettingsResponse;
import com.team.task_manager.service.task.TaskAlgorithmSettingsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/settings/algorithms")
@RequiredArgsConstructor
public class AdminTaskAlgorithmSettingsController {
    private final TaskAlgorithmSettingsService settingsService;
    private final TaskMapper taskMapper;

    @GetMapping
    public TaskAlgorithmSettingsResponse find() {
        return taskMapper.toResponse(settingsService.find());
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(
            @Valid
            @RequestBody
            UpdateTaskAlgorithmSettingsRequest request
    ) {
        settingsService.update(taskMapper.toDto(request));
    }
}
