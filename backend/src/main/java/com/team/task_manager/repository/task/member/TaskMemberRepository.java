package com.team.task_manager.repository.task.member;

import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.repository.task.entity.TaskMemberDto;
import java.util.List;
import java.util.Optional;

public interface TaskMemberRepository {
    Optional<TaskMemberRole> findRole(
            Long taskId,
            Long userId
    );

    List<TaskMemberDto> findAll(
            Long taskId
    );

    List<TaskMemberDto> findAllByTaskIds(
            List<Long> taskIds
    );

    void add(
            Long taskId,
            Long userId,
            TaskMemberRole role
    );

    void addOwners(
            List<Long> taskIds,
            Long userId
    );

    boolean updateRole(
            Long taskId,
            Long userId,
            TaskMemberRole role
    );

    boolean delete(
            Long taskId,
            Long userId
    );
}
