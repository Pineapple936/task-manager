package com.team.task_manager.service.task;

import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.service.algorithm.search.KMPMatcher;
import com.team.task_manager.service.task.entity.filter.TaskFilterCriteria;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class TaskFilter {

    public List<TaskDto> filter(
            List<TaskDto> tasks,
            TaskFilterCriteria criteria
    ) {
        if (criteria.isEmpty()) {
            return tasks;
        }
        KMPMatcher matcher = criteria.query() == null ? null : new KMPMatcher(criteria.query());
        return tasks.stream()
                .filter(task -> criteria.status() == null || task.status() == criteria.status())
                .filter(
                        task -> criteria.priority() == null || task.priority()
                                .equals(criteria.priority())
                )
                .filter(
                        task -> criteria.deadlineFrom() == null
                                || task.deadline() != null && !task.deadline()
                                        .isBefore(criteria.deadlineFrom())
                )
                .filter(
                        task -> criteria.deadlineTo() == null
                                || task.deadline() != null && !task.deadline()
                                        .isAfter(criteria.deadlineTo())
                )
                .filter(
                        task -> criteria.tagIds() == null || task.tags()
                                .stream()
                                .anyMatch(
                                        tag -> criteria.tagIds()
                                                .contains(tag.id())
                                )
                )
                .filter(task -> matcher == null || matcher.contains(task.name()))
                .toList();
    }
}
