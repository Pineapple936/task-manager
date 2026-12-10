package com.team.task_manager.service.task.importer;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.entity.TaskDto;
import java.time.OffsetDateTime;
import java.util.List;

public record ImportedTask(
        String source,
        @JsonProperty(required = true)
        String name,
        @JsonProperty(required = true)
        String description,
        @JsonProperty(required = true)
        Integer priority,
        @JsonProperty(required = true)
        String deadline,
        @JsonProperty(required = true)
        Integer estimatedDurationMinutes,
        Long ownerUserId,
        String taskKey,
        List<String> dependencyKeys
) {
    public ImportedTask {
        if (name != null) {
            name = name.strip();
        }
        if (taskKey != null) {
            taskKey = taskKey.strip();
        }
        dependencyKeys = dependencyKeys == null
                ? List.of()
                : dependencyKeys.stream()
                        .map(key -> key == null ? null : key.strip())
                        .toList();
    }

    public TaskDto toDto() {
        return new TaskDto(
                null,
                ownerUserId,
                name,
                description == null ? "" : description,
                priority,
                TaskStatus.planned,
                deadline == null ? null : OffsetDateTime.parse(deadline),
                estimatedDurationMinutes,
                null,
                null,
                List.of(),
                List.of()
        );
    }
}
