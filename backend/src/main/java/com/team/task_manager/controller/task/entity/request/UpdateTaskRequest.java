package com.team.task_manager.controller.task.entity.request;

import com.team.task_manager.controller.task.entity.TaskApiStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import org.openapitools.jackson.nullable.JsonNullable;

public record UpdateTaskRequest(
        JsonNullable<@NotBlank(message = "Название не должно быть пустым") @Size(
                max = 255,
                message = "Название должно содержать от 1 до 255 символов"
        ) String> name,
        JsonNullable<@NotNull(message = "Описание не может быть null") @Size(
                max = 5000,
                message = "Описание должно содержать не больше 5000 символов"
        ) String> description,
        JsonNullable<@NotNull(message = "Приоритет не может быть null") @Min(
                value = 0,
                message = "Приоритет должен быть от 0 до 10"
        ) @Max(
                value = 10,
                message = "Приоритет должен быть от 0 до 10"
        ) Integer> priority,
        JsonNullable<@NotNull(message = "Статус не может быть null") TaskApiStatus> status,
        JsonNullable<OffsetDateTime> deadline,
        JsonNullable<@Positive(message = "Длительность должна быть положительным числом минут") Integer> estimatedDurationMinutes
) {
}
