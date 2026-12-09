package com.team.task_manager.repository.task.entity;

import com.team.task_manager.jooq.generated.enums.TaskStatus;
import java.time.OffsetDateTime;

public record TaskUpdateDto(
        String name,
        String description,
        Integer priority,
        TaskStatus status,
        OffsetDateTime deadline,
        Integer estimatedDurationMinutes
) {
}
