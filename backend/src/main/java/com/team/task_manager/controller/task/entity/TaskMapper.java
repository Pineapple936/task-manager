package com.team.task_manager.controller.task.entity;

import com.team.task_manager.controller.tag.entity.response.TagResponse;
import com.team.task_manager.controller.entity.response.AlgorithmResponse;
import com.team.task_manager.controller.task.entity.request.CreateTaskRequest;
import com.team.task_manager.controller.task.entity.request.CreateAdminTaskRequest;
import com.team.task_manager.controller.task.entity.request.UpdateTaskRequest;
import com.team.task_manager.controller.task.entity.request.UpdateTaskAlgorithmSettingsRequest;
import com.team.task_manager.controller.task.entity.request.TaskListRequest;
import com.team.task_manager.controller.task.entity.response.TaskDependencyResponse;
import com.team.task_manager.controller.task.entity.response.TaskDetailsResponse;
import com.team.task_manager.controller.task.entity.response.TaskListItemResponse;
import com.team.task_manager.controller.task.entity.response.TaskMemberResponse;
import com.team.task_manager.controller.task.entity.response.TaskOwnerResponse;
import com.team.task_manager.controller.task.entity.response.TaskAlgorithmSettingsResponse;
import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.entity.TaskMemberDto;
import com.team.task_manager.repository.task.entity.TaskUpdateDto;
import com.team.task_manager.repository.task.algorithm.entity.TaskAlgorithmSettingsDto;
import com.team.task_manager.service.task.entity.filter.TaskFilterCriteria;
import com.team.task_manager.service.algorithm.entity.AlgorithmResult;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class TaskMapper {

    public TaskAlgorithmSettingsDto toDto(
            UpdateTaskAlgorithmSettingsRequest request
    ) {
        return new TaskAlgorithmSettingsDto(
                request.sortAlgorithm(),
                request.topNAlgorithm()
        );
    }

    public TaskAlgorithmSettingsResponse toResponse(
            TaskAlgorithmSettingsDto settings
    ) {
        return new TaskAlgorithmSettingsResponse(
                settings.sortAlgorithm(),
                settings.topNAlgorithm()
        );
    }

    public TaskFilterCriteria toFilterCriteria(
            TaskListRequest request
    ) {
        return toFilterCriteria(request, null);
    }

    public TaskFilterCriteria toFilterCriteria(
            TaskListRequest request,
            String query
    ) {
        return new TaskFilterCriteria(
                toDatabaseStatus(request.status()),
                request.priority(),
                request.deadlineFrom(),
                request.deadlineTo(),
                request.tagIds(),
                query
        );
    }

    public TaskDto toCreateDto(
            CreateAdminTaskRequest request
    ) {
        return toCreateDto(
                new CreateTaskRequest(
                        request.name(),
                        request.description(),
                        request.priority(),
                        request.deadline(),
                        request.estimatedDurationMinutes()
                )
        );
    }

    public AlgorithmResponse<List<TaskListItemResponse>> toListResponse(
            AlgorithmResult<List<TaskDto>> result,
            Map<Long, List<TaskMemberDto>> membersByTask,
            Long currentUserId
    ) {
        return new AlgorithmResponse<>(
                toListResponse(result.result(), membersByTask, currentUserId),
                result.executionTimeMs()
        );
    }

    public List<TaskListItemResponse> toListResponse(
            List<TaskDto> tasks,
            Map<Long, List<TaskMemberDto>> membersByTask,
            Long currentUserId
    ) {
        return tasks.stream()
                .map(
                        task -> toListItemResponse(
                                task, membersByTask.getOrDefault(task.id(), List.of()),
                                currentUserId
                        )
                )
                .toList();
    }

    public TaskDto toCreateDto(
            CreateTaskRequest request
    ) {
        return new TaskDto(
                null,
                null,
                request.name(),
                request.description() == null ? "" : request.description(),
                request.priority(),
                TaskStatus.planned,
                request.deadline(),
                request.estimatedDurationMinutes(),
                null,
                null,
                List.of(),
                List.of()
        );
    }

    public TaskUpdateDto toUpdateDto(
            UpdateTaskRequest request
    ) {
        return new TaskUpdateDto(
                request.name(),
                request.description() == null ? "" : request.description(),
                request.priority(),
                toDatabaseStatus(request.status()),
                request.deadline(),
                request.estimatedDurationMinutes()
        );
    }

    public TaskListItemResponse toListItemResponse(
            TaskDto task,
            List<TaskMemberDto> members,
            Long currentUserId
    ) {
        return new TaskListItemResponse(
                task.id(),
                task.name(),
                task.priority(),
                toApiStatus(task.status()),
                task.deadline(),
                task.estimatedDurationMinutes(),
                task.createdAt(),
                task.dependencies()
                        .stream()
                        .map(
                                dependency -> new TaskDependencyResponse(
                                        dependency.id(),
                                        dependency.name(),
                                        toApiStatus(dependency.status())
                                )
                        )
                        .toList(),
                task.tags()
                        .stream()
                        .map(
                                tag -> new TagResponse(
                                        tag.id(),
                                        tag.name(),
                                        tag.ownerUserId()
                                )
                        )
                        .toList(),
                members.stream()
                        .filter(member -> member.role() == TaskMemberRole.owner)
                        .map(
                                member -> new TaskOwnerResponse(
                                        member.userId(),
                                        member.username()
                                )
                        )
                        .findFirst()
                        .orElse(null),
                members.stream()
                        .filter(
                                member -> member.userId()
                                        .equals(currentUserId)
                        )
                        .map(
                                member -> TaskMemberApiRole.valueOf(
                                        member.role()
                                                .getLiteral()
                                )
                        )
                        .findFirst()
                        .orElse(null),
                members.size()
        );
    }

    public TaskDetailsResponse toDetailsResponse(
            TaskDto task
    ) {
        return toDetailsResponse(task, List.of());
    }

    public TaskDetailsResponse toDetailsResponse(
            TaskDto task,
            List<TaskMemberDto> members
    ) {
        return new TaskDetailsResponse(
                task.id(),
                task.name(),
                task.priority(),
                toApiStatus(task.status()),
                task.deadline(),
                task.estimatedDurationMinutes(),
                task.createdAt(),
                task.description(),
                task.dependencies()
                        .stream()
                        .map(
                                dependency -> new TaskDependencyResponse(
                                        dependency.id(),
                                        dependency.name(),
                                        toApiStatus(dependency.status())
                                )
                        )
                        .toList(),
                task.tags()
                        .stream()
                        .map(
                                tag -> new TagResponse(
                                        tag.id(),
                                        tag.name(),
                                        tag.ownerUserId()
                                )
                        )
                        .toList(),
                members.stream()
                        .map(this::toMemberResponse)
                        .toList()
        );
    }

    public TaskMemberResponse toMemberResponse(
            TaskMemberDto member
    ) {
        return new TaskMemberResponse(
                member.userId(),
                member.username(),
                TaskMemberApiRole.valueOf(
                        member.role()
                                .getLiteral()
                )
        );
    }

    public TaskMemberRole toDatabaseRole(
            TaskMemberApiRole role
    ) {
        return TaskMemberRole.valueOf(role.name());
    }

    public TaskStatus toDatabaseStatus(
            TaskApiStatus status
    ) {
        if (status == null) {
            return null;
        }

        return switch (status) {
            case planned -> TaskStatus.planned;
            case started -> TaskStatus.started;
            case completed -> TaskStatus.completed;
        };
    }

    private static TaskApiStatus toApiStatus(
            TaskStatus status
    ) {
        return switch (status) {
            case planned -> TaskApiStatus.planned;
            case started -> TaskApiStatus.started;
            case completed -> TaskApiStatus.completed;
        };
    }
}
