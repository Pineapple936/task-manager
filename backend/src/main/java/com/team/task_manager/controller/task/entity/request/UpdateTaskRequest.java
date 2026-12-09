package com.team.task_manager.controller.task.entity.request;

import com.team.task_manager.controller.task.entity.TaskApiStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;

public record UpdateTaskRequest(
        @NotBlank(message = "Название не должно быть пустым")
        @Size(
                max = 255,
                message = "Название должно содержать не больше 255 символов"
        )
        @Pattern(
                regexp = "[^\\x00]*",
                message = "Текст не должен содержать нулевой символ"
        )
        String name,
        @Size(
                max = 5000,
                message = "Описание должно содержать не больше 5000 символов"
        )
        @Pattern(
                regexp = "[^\\x00]*",
                message = "Текст не должен содержать нулевой символ"
        )
        String description,
        @NotNull(message = "Приоритет обязателен")
        @Min(
                value = 0,
                message = "Приоритет должен быть от 0 до 10"
        )
        @Max(
                value = 10,
                message = "Приоритет должен быть от 0 до 10"
        )
        Integer priority,
        @NotNull(message = "Статус обязателен")
        TaskApiStatus status,
        OffsetDateTime deadline,
        @Positive(message = "Длительность должна быть положительным числом минут")
        Integer estimatedDurationMinutes
) {
    public UpdateTaskRequest {
        if (name != null) {
            name = name.strip();
        }
    }
}
