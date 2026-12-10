package com.team.task_manager.service.task;

import com.team.task_manager.controller.error.exception.sort.UnsupportedSortAlgorithmException;
import com.team.task_manager.controller.error.exception.tag.TaskTagAlreadyExistsException;
import com.team.task_manager.controller.error.exception.task.TaskCompletionBlockedException;
import com.team.task_manager.controller.error.exception.task.TaskDependencyAlreadyExistsException;
import com.team.task_manager.controller.error.exception.task.TaskDependencyCycleException;
import com.team.task_manager.controller.error.exception.task.TaskNotFoundException;
import com.team.task_manager.controller.error.exception.task.TaskSelfDependencyException;
import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.repository.task.entity.TaskDependencyDto;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.entity.TaskUpdateDto;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.algorithm.entity.AlgorithmResult;
import com.team.task_manager.service.algorithm.AlgorithmTimer;
import com.team.task_manager.service.algorithm.graph.AdjacencyMatrixGraph;
import com.team.task_manager.service.algorithm.tree.BinarySearchTree;
import com.team.task_manager.service.algorithm.search.KMPMatcher;
import com.team.task_manager.service.tag.TagService;
import com.team.task_manager.service.task.entity.filter.TaskFilterCriteria;
import com.team.task_manager.service.task.entity.sort.SortAlgorithm;
import com.team.task_manager.service.task.entity.sort.SortDirection;
import com.team.task_manager.service.task.entity.sort.TaskSortField;
import com.team.task_manager.service.task.entity.sort.TopNAlgorithm;
import com.team.task_manager.service.user.UserService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TaskService {
    private final TaskRepository taskRepository;
    private final TagService tagService;
    private final TaskMemberService taskMemberService;
    private final TaskFilter taskFilter;
    private final TaskSorter taskSorter;
    private final UserService userService;
    private final TaskAlgorithmSettingsService algorithmSettingsService;

    @Transactional(readOnly = true)
    public List<TaskDto> findAll() {
        return taskRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<TaskDto> findAll(
            Long userId
    ) {
        return taskRepository.findAllByUserId(userId);
    }

    @Transactional(readOnly = true)
    public List<TaskDto> findAll(
            Long currentUserId,
            TaskFilterCriteria filterCriteria,
            TaskSortField sortField,
            SortDirection sortDirection
    ) {
        UserDto user = userService.findById(currentUserId);
        SortAlgorithm algorithm = sortField == null
                ? null
                : algorithmSettingsService.find()
                        .sortAlgorithm();
        return filterAndSort(
                taskRepository.findAllByUserId(user.id()), filterCriteria, sortField, sortDirection,
                algorithm
        );
    }

    @Transactional(readOnly = true)
    public AlgorithmResult<List<TaskDto>> findAll(
            Long currentUserId,
            List<Long> userIds,
            TaskFilterCriteria filterCriteria,
            TaskSortField sortField,
            SortDirection sortDirection,
            SortAlgorithm sortAlgorithm
    ) {
        UserDto user = userService.findById(currentUserId);
        List<TaskDto> tasks = findAvailableTasks(user, userIds);
        List<TaskDto> filteredTasks = taskFilter.filter(tasks, filterCriteria);
        if (sortField == null) {
            return new AlgorithmResult<>(
                    filteredTasks,
                    null
            );
        }
        SortAlgorithm algorithm = user.role() == UserRole.ADMIN
                ? sortAlgorithm
                : algorithmSettingsService.find()
                        .sortAlgorithm();
        return AlgorithmTimer
                .measure(() -> taskSorter.sort(filteredTasks, algorithm, sortField, sortDirection));
    }

    private List<TaskDto> findAvailableTasks(
            UserDto user,
            List<Long> userIds
    ) {
        if (user.role() != UserRole.ADMIN) {
            return taskRepository.findAllByUserId(user.id());
        }
        return userIds == null || userIds.isEmpty()
                ? taskRepository.findAll()
                : taskRepository.findAllByUserIds(userIds);
    }

    private List<TaskDto> filterAndSort(
            List<TaskDto> tasks,
            TaskFilterCriteria filterCriteria,
            TaskSortField sortField,
            SortDirection sortDirection,
            SortAlgorithm algorithm
    ) {
        List<TaskDto> filteredTasks = taskFilter.filter(tasks, filterCriteria);
        if (sortField == null) {
            return filteredTasks;
        }
        return taskSorter.sort(filteredTasks, algorithm, sortField, sortDirection);
    }

    @Transactional(readOnly = true)
    public TaskDto findById(
            Long taskId,
            Long currentUserId
    ) {
        UserDto user = userService.findById(currentUserId);
        TaskDto task = requireTask(taskId);

        if (user.role() != UserRole.ADMIN) {
            taskMemberService.requireAccess(taskId, user.id());
        }

        return task;
    }

    @Transactional
    public void createAll(
            List<TaskDto> tasks,
            Long userId
    ) {
        if (tasks.isEmpty()) {
            return;
        }
        List<Long> taskIds = taskRepository.createAll(tasks, userId);
        taskMemberService.addOwners(taskIds, userId);
    }

    @Transactional
    public TaskDto create(
            TaskDto task,
            Long userId
    ) {
        userService.findById(userId);
        TaskDto createdTask = taskRepository.create(
                new TaskDto(
                        null,
                        userId,
                        task.name(),
                        task.description(),
                        task.priority(),
                        task.status(),
                        task.deadline(),
                        task.estimatedDurationMinutes(),
                        null,
                        null,
                        List.of(),
                        List.of()
                )
        );
        taskMemberService.addOwner(createdTask.id(), userId);

        return createdTask;
    }

    @Transactional
    public TaskDto update(
            Long taskId,
            TaskUpdateDto update,
            Long currentUserId
    ) {
        UserDto user = userService.findById(currentUserId);
        TaskDto task = requireTask(taskId);
        if (user.role() != UserRole.ADMIN) {
            taskMemberService.requireEditor(taskId, user.id());
        }
        if (update.status() == TaskStatus.completed && task.dependencies()
                .stream()
                .anyMatch(dependency -> dependency.status() != TaskStatus.completed)) {
            throw new TaskCompletionBlockedException(taskId);
        }

        return taskRepository.update(taskId, update)
                .map(
                        updatedTask -> updatedTask.withDependencies(task.dependencies())
                                .withTags(task.tags())
                )
                .orElseThrow(() -> new TaskNotFoundException(taskId));
    }

    @Transactional
    public void delete(
            Long taskId,
            Long currentUserId
    ) {
        if (!taskMemberService.checkDeletionAccess(taskId, currentUserId, TaskMemberRole.owner)) {
            return;
        }

        List<Long> dependencyIds = taskRepository.findDependencyIds(taskId);
        List<Long> dependentIds = taskRepository.findDependentIds(taskId);
        for (Long dependentTaskId : dependentIds) {
            for (Long dependencyId : dependencyIds) {
                if (!dependentTaskId.equals(dependencyId)) {
                    taskRepository.addDependencyIfAbsent(dependentTaskId, dependencyId);
                }
            }
        }

        taskRepository.deleteById(taskId);
    }

    @Transactional
    public void addDependency(
            Long taskId,
            Long dependencyTaskId,
            Long currentUserId
    ) {
        UserDto user = userService.findById(currentUserId);
        if (taskId.equals(dependencyTaskId)) {
            throw new TaskSelfDependencyException();
        }

        requireTask(taskId);
        if (user.role() != UserRole.ADMIN) {
            taskMemberService.requireEditor(taskId, user.id());
        }
        taskRepository.findById(dependencyTaskId)
                .orElseThrow(() -> new TaskNotFoundException(dependencyTaskId));
        if (user.role() != UserRole.ADMIN) {
            taskMemberService.requireAccess(dependencyTaskId, user.id());
        }

        if (taskRepository.dependencyExists(taskId, dependencyTaskId)) {
            throw new TaskDependencyAlreadyExistsException(
                    taskId,
                    dependencyTaskId
            );
        }

        AdjacencyMatrixGraph dependencyGraph = new AdjacencyMatrixGraph(
                taskRepository.findAllDependencyEdges()
        );
        if (dependencyGraph.hasPath(dependencyTaskId, taskId)) {
            throw new TaskDependencyCycleException(
                    taskId,
                    dependencyTaskId
            );
        }

        taskRepository.addDependency(taskId, dependencyTaskId);
    }

    @Transactional
    public void deleteDependency(
            Long taskId,
            Long dependencyTaskId,
            Long currentUserId
    ) {
        if (!taskMemberService.checkDeletionAccess(taskId, currentUserId, TaskMemberRole.editor)) {
            return;
        }

        taskRepository.deleteDependency(taskId, dependencyTaskId);
    }

    @Transactional
    public void addTag(
            Long taskId,
            Long tagId,
            Long userId
    ) {
        requireTaskEditor(taskId, userId);
        tagService.requireAssignable(tagId, userId);

        if (taskRepository.taskTagExists(taskId, tagId)) {
            throw new TaskTagAlreadyExistsException(
                    taskId,
                    tagId
            );
        }

        taskRepository.addTag(taskId, tagId);
    }

    @Transactional
    public void deleteTag(
            Long taskId,
            Long tagId,
            Long userId
    ) {
        if (!taskMemberService.checkDeletionAccess(taskId, userId, TaskMemberRole.editor)) {
            return;
        }

        taskRepository.deleteTag(taskId, tagId);
    }

    private TaskDto requireTaskEditor(
            Long taskId,
            Long userId
    ) {
        UserDto user = userService.findById(userId);
        TaskDto task = requireTask(taskId);

        if (user.role() != UserRole.ADMIN) {
            taskMemberService.requireEditor(taskId, user.id());
        }

        return task;
    }

    private TaskDto requireTask(
            Long taskId
    ) {
        return taskRepository.findById(taskId)
                .orElseThrow(() -> new TaskNotFoundException(taskId));
    }

    @Transactional(readOnly = true)
    public List<TaskDto> getTopNPriorityTasks(
            Long userId,
            int n
    ) {
        List<TaskDto> tasks = taskRepository.findAllByUserId(userId);
        return selectTopNPriorityTasks(
                tasks, n, algorithmSettingsService.find()
                        .topNAlgorithm()
        );
    }

    @Transactional(readOnly = true)
    public AlgorithmResult<List<TaskDto>> getTopNPriorityTasks(
            Long currentUserId,
            Long userId,
            int n,
            TopNAlgorithm algorithmType
    ) {
        UserDto user = userService.findById(currentUserId);
        Long participantUserId = user.role() == UserRole.ADMIN && userId != null
                ? userId
                : user.id();
        List<TaskDto> tasks = taskRepository.findAllByUserId(participantUserId);
        TopNAlgorithm algorithm = user.role() == UserRole.ADMIN
                ? algorithmType
                : algorithmSettingsService.find()
                        .topNAlgorithm();
        return AlgorithmTimer.measure(() -> selectTopNPriorityTasks(tasks, n, algorithm));
    }

    private List<TaskDto> selectTopNPriorityTasks(
            List<TaskDto> tasks,
            int n,
            TopNAlgorithm algorithmType
    ) {
        int limit = Math.min(n, tasks.size());

        Comparator<TaskDto> sortComparator = Comparator
                .comparing(TaskDto::priority, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(TaskDto::deadline, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(TaskDto::id, Comparator.nullsLast(Comparator.naturalOrder()));

        Comparator<TaskDto> bstComparator = Comparator
                .comparing(TaskDto::priority, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(TaskDto::deadline, Comparator.nullsFirst(Comparator.reverseOrder()))
                .thenComparing(TaskDto::id, Comparator.nullsFirst(Comparator.reverseOrder()));

        if (algorithmType == TopNAlgorithm.BST) {
            BinarySearchTree<TaskDto> bst = new BinarySearchTree<>(bstComparator);
            for (TaskDto task : tasks) {
                bst.insert(task);
            }
            return bst.getTopN(limit);
        } else {
            SortAlgorithm sortAlgorithm = switch (algorithmType) {
                case QUICK -> SortAlgorithm.QUICK;
                case MERGE -> SortAlgorithm.MERGE;
                case INSERTION -> SortAlgorithm.INSERTION;
                default -> throw new UnsupportedSortAlgorithmException(algorithmType.name());
            };

            List<TaskDto> sortedTasks = taskSorter.sort(tasks, sortAlgorithm, sortComparator);
            return sortedTasks.subList(0, limit);
        }
    }

    @Transactional(readOnly = true)
    public List<TaskDto> getRecommendedOrder(
            Long userId,
            List<Long> taskIds
    ) {
        List<TaskDto> allTasks = taskRepository.findAllByUserId(userId);
        if (taskIds == null) {
            return buildRecommendedOrder(allTasks);
        }
        Set<Long> selectedIds = new HashSet<>(taskIds);
        List<TaskDto> selectedTasks = allTasks.stream()
                .filter(task -> selectedIds.contains(task.id()))
                .toList();
        return buildRecommendedOrder(selectedTasks);
    }

    private List<TaskDto> buildRecommendedOrder(
            List<TaskDto> allTasks
    ) {
        List<TaskDto> activeTasks = allTasks.stream()
                .filter(
                        task -> task
                                .status() != com.team.task_manager.jooq.generated.enums.TaskStatus.completed
                )
                .toList();

        Map<Long, TaskDto> taskById = new HashMap<>();
        for (TaskDto task : activeTasks) {
            taskById.put(task.id(), task);
        }

        Map<Long, List<TaskDto>> adjList = new HashMap<>();
        Set<Long> blockedTasks = new HashSet<>();

        for (TaskDto task : activeTasks) {
            if (task.dependencies() != null) {
                for (TaskDependencyDto dep : task.dependencies()) {
                    adjList.computeIfAbsent(dep.id(), k -> new ArrayList<>())
                            .add(task);
                    if (!taskById.containsKey(dep.id()) && dep.status() != TaskStatus.completed) {
                        blockedTasks.add(task.id());
                    }
                }
            }
        }

        Queue<Long> blockQueue = new LinkedList<>(blockedTasks);
        while (!blockQueue.isEmpty()) {
            Long blockedId = blockQueue.poll();
            if (adjList.containsKey(blockedId)) {
                for (TaskDto dependent : adjList.get(blockedId)) {
                    if (blockedTasks.add(dependent.id())) {
                        blockQueue.add(dependent.id());
                    }
                }
            }
        }

        Map<Long, Integer> inDegree = new HashMap<>();
        for (TaskDto task : activeTasks) {
            if (!blockedTasks.contains(task.id())) {
                inDegree.put(task.id(), 0);
            }
        }

        for (TaskDto task : activeTasks) {
            if (blockedTasks.contains(task.id())) {
                continue;
            }
            if (task.dependencies() != null) {
                for (TaskDependencyDto dep : task.dependencies()) {
                    if (!blockedTasks.contains(dep.id()) && taskById.containsKey(dep.id())) {
                        inDegree.put(task.id(), inDegree.get(task.id()) + 1);
                    }
                }
            }
        }

        Comparator<TaskDto> bstComparator = Comparator
                .comparing(TaskDto::priority, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(TaskDto::deadline, Comparator.nullsFirst(Comparator.reverseOrder()))
                .thenComparing(
                        TaskDto::estimatedDurationMinutes,
                        Comparator.nullsFirst(Comparator.reverseOrder())
                )
                .thenComparing(TaskDto::id, Comparator.nullsFirst(Comparator.reverseOrder()));

        BinarySearchTree<TaskDto> availableTasks = new BinarySearchTree<>(bstComparator);
        List<TaskDto> recommendedOrder = new ArrayList<>();

        for (TaskDto task : activeTasks) {
            if (blockedTasks.contains(task.id())) {
                continue;
            }
            if (inDegree.get(task.id()) == 0) {
                availableTasks.insert(task);
            }
        }

        while (!availableTasks.isEmpty()) {
            TaskDto current = availableTasks.removeMax();
            recommendedOrder.add(current);

            if (adjList.containsKey(current.id())) {
                for (TaskDto dependentTask : adjList.get(current.id())) {
                    if (blockedTasks.contains(dependentTask.id())) {
                        continue;
                    }

                    int newDegree = inDegree.get(dependentTask.id()) - 1;
                    inDegree.put(dependentTask.id(), newDegree);

                    if (newDegree == 0) {
                        availableTasks.insert(dependentTask);
                    }
                }
            }
        }

        if (recommendedOrder.size() + blockedTasks.size() < activeTasks.size()) {
            throw new TaskDependencyCycleException(
                    null,
                    null
            );
        }
        return recommendedOrder;
    }

    @Transactional(readOnly = true)
    public List<TaskDto> searchTasks(
            Long userId,
            String query
    ) {
        List<TaskDto> tasks = taskRepository.findAllByUserId(userId);

        KMPMatcher matcher = new KMPMatcher(query);
        return tasks.stream()
                .filter(task -> matcher.contains(task.name()))
                .toList();
    }
}
