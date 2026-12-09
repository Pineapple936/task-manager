package com.team.task_manager.controller.task.entity.response;

import com.team.task_manager.controller.tag.entity.response.TagResponse;
import com.team.task_manager.controller.task.entity.TaskApiStatus;
import java.time.OffsetDateTime;
import java.util.List;

public record TaskDetailsResponse(
        Long id,
        String name,
        Integer priority,
        TaskApiStatus status,
        OffsetDateTime deadline,
        Integer estimatedDurationMinutes,
        OffsetDateTime createdAt,
        String description,
        List<TaskDependencyResponse> dependencies,
        List<TagResponse> tags,
        List<TaskMemberResponse> members
) {
}
