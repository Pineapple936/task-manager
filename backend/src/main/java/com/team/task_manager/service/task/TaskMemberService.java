package com.team.task_manager.service.task;

import com.team.task_manager.controller.error.exception.task.InvalidTaskMemberRoleException;
import com.team.task_manager.controller.error.exception.task.TaskAccessDeniedException;
import com.team.task_manager.controller.error.exception.task.TaskMemberAlreadyExistsException;
import com.team.task_manager.controller.error.exception.task.TaskMemberNotFoundException;
import com.team.task_manager.controller.error.exception.task.TaskNotFoundException;
import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.repository.task.entity.TaskMemberDto;
import com.team.task_manager.repository.task.member.TaskMemberRepository;
import com.team.task_manager.service.user.UserService;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TaskMemberService {
    private final TaskRepository taskRepository;
    private final TaskMemberRepository taskMemberRepository;
    private final UserService userService;

    @Transactional(readOnly = true)
    public Map<Long, List<TaskMemberDto>> findAllByTaskIds(
            List<Long> taskIds,
            Long currentUserId
    ) {
        if (taskIds.isEmpty()) {
            return Map.of();
        }
        UserDto user = userService.findById(currentUserId);
        Map<Long, List<TaskMemberDto>> membersByTask = taskMemberRepository
                .findAllByTaskIds(taskIds)
                .stream()
                .collect(Collectors.groupingBy(TaskMemberDto::taskId));
        if (user.role() != UserRole.ADMIN) {
            for (Long taskId : taskIds) {
                boolean hasAccess = membersByTask.getOrDefault(taskId, List.of())
                        .stream()
                        .anyMatch(
                                member -> member.userId()
                                        .equals(user.id())
                        );
                if (!hasAccess) {
                    throw new TaskAccessDeniedException(taskId);
                }
            }
        }
        return membersByTask;
    }

    @Transactional(readOnly = true)
    public List<TaskMemberDto> findAll(
            Long taskId,
            Long currentUserId
    ) {
        UserDto user = userService.findById(currentUserId);
        requireTask(taskId);
        if (user.role() != UserRole.ADMIN) {
            requireAccess(taskId, user.id());
        }
        return taskMemberRepository.findAll(taskId);
    }

    @Transactional
    public void addOwner(
            Long taskId,
            Long userId
    ) {
        taskMemberRepository.add(taskId, userId, TaskMemberRole.owner);
    }

    @Transactional
    public void addOwners(
            List<Long> taskIds,
            Long userId
    ) {
        taskMemberRepository.addOwners(taskIds, userId);
    }

    @Transactional(readOnly = true)
    public void requireAccess(
            Long taskId,
            Long userId
    ) {
        requireMember(taskId, userId);
    }

    @Transactional(readOnly = true)
    public void requireEditor(
            Long taskId,
            Long userId
    ) {
        TaskMemberRole role = requireMember(taskId, userId);
        if (role != TaskMemberRole.owner && role != TaskMemberRole.editor) {
            throw new TaskAccessDeniedException(taskId);
        }
    }

    @Transactional(readOnly = true)
    public void requireOwner(
            Long taskId,
            Long userId
    ) {
        if (requireMember(taskId, userId) != TaskMemberRole.owner) {
            throw new TaskAccessDeniedException(taskId);
        }
    }

    @Transactional(readOnly = true)
    public boolean checkDeletionAccess(
            Long taskId,
            Long currentUserId,
            TaskMemberRole requiredRole
    ) {
        UserDto user = userService.findById(currentUserId);
        if (user.role() == UserRole.ADMIN) {
            return true;
        }

        Optional<TaskMemberRole> role = taskMemberRepository.findRole(taskId, user.id());
        if (role.isEmpty()) {
            return false;
        }
        if (role.get() != TaskMemberRole.owner && role.get() != requiredRole) {
            throw new TaskAccessDeniedException(taskId);
        }
        return true;
    }

    @Transactional
    public void add(
            Long taskId,
            Long userId,
            TaskMemberRole role,
            Long currentUserId
    ) {
        requireTaskOwner(taskId, currentUserId);
        requireAssignableRole(role);

        UserDto user = userService.findById(userId);
        if (taskMemberRepository.findRole(taskId, user.id())
                .isPresent()) {
            throw new TaskMemberAlreadyExistsException(
                    taskId,
                    user.id()
            );
        }

        taskMemberRepository.add(taskId, user.id(), role);
    }

    @Transactional
    public void updateRole(
            Long taskId,
            Long userId,
            TaskMemberRole role,
            Long currentUserId
    ) {
        requireTaskOwner(taskId, currentUserId);
        requireAssignableRole(role);

        TaskMemberRole currentRole = taskMemberRepository.findRole(taskId, userId)
                .orElseThrow(
                        () -> new TaskMemberNotFoundException(
                                taskId,
                                userId
                        )
                );
        if (currentRole == TaskMemberRole.owner) {
            throw new InvalidTaskMemberRoleException();
        }

        if (!taskMemberRepository.updateRole(taskId, userId, role)) {
            throw new TaskMemberNotFoundException(
                    taskId,
                    userId
            );
        }
    }

    @Transactional
    public void delete(
            Long taskId,
            Long userId,
            Long currentUserId
    ) {
        if (!checkDeletionAccess(taskId, currentUserId, TaskMemberRole.owner)) {
            return;
        }

        Optional<TaskMemberRole> currentRole = taskMemberRepository.findRole(taskId, userId);
        if (currentRole.isEmpty()) {
            return;
        }
        if (currentRole.get() == TaskMemberRole.owner) {
            throw new InvalidTaskMemberRoleException();
        }

        taskMemberRepository.delete(taskId, userId);
    }

    private void requireTask(
            Long taskId
    ) {
        taskRepository.findById(taskId)
                .orElseThrow(() -> new TaskNotFoundException(taskId));
    }

    private TaskMemberRole requireMember(
            Long taskId,
            Long userId
    ) {
        return taskMemberRepository.findRole(taskId, userId)
                .orElseThrow(() -> new TaskAccessDeniedException(taskId));
    }

    private void requireTaskOwner(
            Long taskId,
            Long currentUserId
    ) {
        UserDto user = userService.findById(currentUserId);
        requireTask(taskId);
        if (user.role() != UserRole.ADMIN) {
            requireOwner(taskId, user.id());
        }
    }

    private static void requireAssignableRole(
            TaskMemberRole role
    ) {
        if (role == TaskMemberRole.owner) {
            throw new InvalidTaskMemberRoleException();
        }
    }
}
