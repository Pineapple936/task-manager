package com.team.task_manager.controller.task.entity.response;

import com.team.task_manager.controller.tag.entity.response.TagResponse;
import com.team.task_manager.controller.task.entity.TaskApiStatus;
import com.team.task_manager.controller.task.entity.TaskMemberApiRole;
import java.time.OffsetDateTime;
import java.util.List;

public record TaskListItemResponse(
        Long id,
        String name,
        Integer priority,
        TaskApiStatus status,
        OffsetDateTime deadline,
        Integer estimatedDurationMinutes,
        OffsetDateTime createdAt,
        List<TaskDependencyResponse> dependencies,
        List<TagResponse> tags,
        TaskOwnerResponse owner,
        TaskMemberApiRole currentUserRole,
        int memberCount
) {
}
