package com.team.task_manager.service.task.entity.filter;

import com.team.task_manager.controller.error.exception.task.InvalidTaskFilterException;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import java.time.OffsetDateTime;
import java.util.Set;

public record TaskFilterCriteria(
        TaskStatus status,
        Integer priority,
        OffsetDateTime deadlineFrom,
        OffsetDateTime deadlineTo,
        Set<Long> tagIds,
        String query
) {
    public TaskFilterCriteria(
            TaskStatus status, Integer priority, OffsetDateTime deadlineFrom,
            OffsetDateTime deadlineTo
    ) {
        this(status, priority, deadlineFrom, deadlineTo, null, null);
    }

    public TaskFilterCriteria(
            TaskStatus status, Integer priority, OffsetDateTime deadlineFrom,
            OffsetDateTime deadlineTo, Set<Long> tagIds
    ) {
        this(status, priority, deadlineFrom, deadlineTo, tagIds, null);
    }

    public boolean isEmpty() {
        for (var component : getClass().getRecordComponents()) {
            try {
                if (component.getAccessor()
                        .invoke(this) != null) {
                    return false;
                }
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException(
                        "Failed to inspect task filters",
                        exception
                );
            }
        }
        return true;
    }

    public TaskFilterCriteria {
        if (query != null && query.length() > 255) {
            throw new InvalidTaskFilterException(
                    "Поисковый запрос должен содержать не больше 255 символов"
            );
        }
        if (query != null && query.indexOf('\0') >= 0) {
            throw new InvalidTaskFilterException("Текст не должен содержать нулевой символ");
        }
        query = query == null || query.isBlank() ? null : query;
        if (tagIds != null) {
            if (tagIds.stream()
                    .anyMatch(id -> id == null || id <= 0)) {
                throw new InvalidTaskFilterException("Tag IDs must be positive");
            }
            tagIds = tagIds.isEmpty() ? null : Set.copyOf(tagIds);
        }

        if (priority != null && (priority < 0 || priority > 10)) {
            throw new InvalidTaskFilterException("Priority must be between 0 and 10");
        }

        if (deadlineFrom != null && deadlineTo != null && deadlineFrom.isAfter(deadlineTo)) {
            throw new InvalidTaskFilterException(
                    "The start date cannot be later than the end date"
            );
        }
    }
}
