package com.team.task_manager.service.task;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.team.task_manager.controller.error.exception.task.TaskDependencyCycleException;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.repository.task.entity.TaskDependencyDto;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.tag.TagService;
import com.team.task_manager.service.user.UserService;
import com.team.task_manager.service.task.entity.sort.TopNAlgorithm;
import com.team.task_manager.service.task.entity.sort.SortAlgorithm;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class TaskPlanningTest {
    private final TaskRepository repository = mock(TaskRepository.class);
    private final UserService userService = mock(UserService.class);
    private final TaskSorter taskSorter = spy(new TaskSorter());
    private final TaskService service = new TaskService(
            repository,
            mock(TagService.class),
            mock(TaskMemberService.class),
            new TaskFilter(),
            taskSorter,
            userService
    );

    // Проверяет выдачу N задач с наибольшим приоритетом
    @Test
    void topNReturnsHighestPriorities() {
        TaskDto low = task(1L, 1);
        TaskDto high = task(2L, 10);
        TaskDto medium = task(3L, 5);
        when(repository.findAllByUserId(10L)).thenReturn(List.of(low, high, medium));

        var result = service.getTopNPriorityTasks(10L, 2, TopNAlgorithm.BST);

        assertEquals(List.of(high, medium), result.result());
        assertTrue(result.executionTimeMs() >= 0);
    }

    // Проверяет запуск выбранной администратором сортировки для Top N
    @ParameterizedTest
    @EnumSource(
            value = TopNAlgorithm.class,
            names = {"QUICK", "MERGE", "INSERTION"}
    )
    void adminTopNUsesSelectedSortAlgorithm(
            TopNAlgorithm algorithm
    ) {
        when(userService.findById(10L)).thenReturn(
                new UserDto(
                        10L,
                        "admin",
                        "hash",
                        UserRole.ADMIN,
                        null
                )
        );
        TaskDto low = task(1L, 1);
        TaskDto high = task(2L, 10);
        when(repository.findAll()).thenReturn(List.of(low, high));

        var result = service.getTopNPriorityTasks(10L, null, 1, algorithm);

        assertEquals(List.of(high), result.result());
        verify(taskSorter).sort(anyList(), eq(SortAlgorithm.valueOf(algorithm.name())), any());
        verify(repository, never()).findAllByUserId(any());
    }

    // Проверяет, что обычный пользователь получает только свои задачи через BST
    @Test
    void ordinaryUserCannotOverrideTopNScopeOrAlgorithm() {
        when(userService.findById(10L)).thenReturn(
                new UserDto(
                        10L,
                        "user",
                        "hash",
                        UserRole.USER,
                        null
                )
        );
        TaskDto task = task(1L, 5);
        when(repository.findAllByUserId(10L)).thenReturn(List.of(task));

        var result = service.getTopNPriorityTasks(10L, 20L, 1, TopNAlgorithm.QUICK);

        assertEquals(List.of(task), result.result());
        verify(repository, never()).findAll();
        verify(repository, never()).findAllByUserId(20L);
        verifyNoInteractions(taskSorter);
    }

    // Проверяет одинаковый порядок Top N без учёта длительности для всех алгоритмов
    @Test
    void allTopNAlgorithmsUseSameOrder() {
        OffsetDateTime deadline = OffsetDateTime.parse("2026-12-10T12:00:00Z");
        TaskDto withoutDeadline = task(1L, 5);
        TaskDto withDeadline = task(2L, 5, deadline, 120);
        TaskDto sameDeadline = task(3L, 5, deadline, 15);
        when(repository.findAllByUserId(10L))
                .thenReturn(List.of(withoutDeadline, sameDeadline, withDeadline));
        List<TaskDto> expected = List.of(withDeadline, sameDeadline, withoutDeadline);

        assertEquals(
                expected, service.getTopNPriorityTasks(10L, 10, TopNAlgorithm.BST)
                        .result()
        );
        assertEquals(
                expected, service.getTopNPriorityTasks(10L, 10, TopNAlgorithm.QUICK)
                        .result()
        );
        assertEquals(
                expected, service.getTopNPriorityTasks(10L, 10, TopNAlgorithm.MERGE)
                        .result()
        );
        assertEquals(
                expected, service.getTopNPriorityTasks(10L, 10, TopNAlgorithm.INSERTION)
                        .result()
        );
    }

    // Проверяет длительность, null и ID для всех задач и выбранного набора
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void recommendationsOrderByDurationAndId(
            boolean selectedTasksOnly
    ) {
        TaskDto unestimated = task(1L, 5);
        TaskDto longTask = task(2L, 5, null, 120);
        TaskDto shortTask = task(3L, 5, null, 15);
        TaskDto sameDuration = task(4L, 5, null, 15);
        TaskDto alsoUnestimated = task(5L, 5);
        TaskDto unselected = task(6L, 5, null, 60);
        when(repository.findAllByUserId(10L)).thenReturn(
                List.of(alsoUnestimated, sameDuration, unselected, longTask, unestimated, shortTask)
        );
        List<Long> taskIds = selectedTasksOnly ? List.of(5L, 4L, 3L, 2L, 1L, 5L, 999L) : null;
        List<TaskDto> expected = selectedTasksOnly
                ? List.of(shortTask, sameDuration, longTask, unestimated, alsoUnestimated)
                : List.of(
                        shortTask, sameDuration, unselected, longTask, unestimated, alsoUnestimated
                );

        var result = service.getRecommendedOrder(10L, taskIds);

        assertEquals(expected, result.result());
        assertTrue(result.executionTimeMs() >= 0);
    }

    // Проверяет, что приоритет и дедлайн важнее длительности
    @Test
    void recommendationsComparePriorityAndDeadlineBeforeDuration() {
        OffsetDateTime deadline = OffsetDateTime.parse("2026-12-10T12:00:00Z");
        TaskDto highPriority = task(1L, 10);
        TaskDto laterUnestimated = task(2L, 5, deadline.plusDays(1), null);
        TaskDto laterShort = task(3L, 5, deadline.plusDays(1), 15);
        TaskDto earlierLong = task(4L, 5, deadline, 120);
        TaskDto withoutDeadline = task(5L, 5, null, 1);
        TaskDto lowPriority = task(6L, 1, deadline, 1);
        when(repository.findAllByUserId(10L)).thenReturn(
                List.of(
                        lowPriority, withoutDeadline, laterUnestimated, laterShort, earlierLong,
                        highPriority
                )
        );

        assertEquals(
                List.of(
                        highPriority, earlierLong, laterShort, laterUnestimated, withoutDeadline,
                        lowPriority
                ),
                service.getRecommendedOrder(10L, null)
                        .result()
        );
    }

    // Проверяет зависимости и выбор короткой задачи сразу после её разблокировки
    @Test
    void recommendationsChooseShorterTaskAfterItsDependency() {
        TaskDto longIndependent = task(1L, 5, null, 240);
        TaskDto dependency = task(4L, 5, null, 90);
        TaskDto dependent = task(2L, 5, null, 1).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                dependency.id(),
                                "Dependency",
                                TaskStatus.planned
                        )
                )
        );
        TaskDto shortIndependent = task(3L, 5, null, 15);
        when(repository.findAllByUserId(10L))
                .thenReturn(List.of(dependent, longIndependent, dependency, shortIndependent));

        assertEquals(
                List.of(shortIndependent, dependency, dependent, longIndependent),
                service.getRecommendedOrder(10L, null)
                        .result()
        );
    }

    // Проверяет, что зависимость идёт раньше задачи независимо от приоритета
    @Test
    void recommendationsRespectDependenciesBeforePriority() {
        TaskDto dependency = task(1L, 1);
        TaskDto dependent = task(2L, 10).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                1L,
                                "Dependency",
                                TaskStatus.planned
                        )
                )
        );
        TaskDto independent = task(3L, 5);
        when(repository.findAllByUserId(10L))
                .thenReturn(List.of(dependent, dependency, independent));

        var result = service.getRecommendedOrder(10L, null);

        assertEquals(List.of(independent, dependency, dependent), result.result());
        assertTrue(result.executionTimeMs() >= 0);
    }

    // Проверяет выбор открывшейся задачи с высоким приоритетом на следующем шаге
    @Test
    void newlyAvailableHighPriorityTaskGoesNext() {
        TaskDto dependency = task(1L, 5);
        TaskDto dependent = task(2L, 10).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                1L,
                                "Dependency",
                                TaskStatus.planned
                        )
                )
        );
        TaskDto independent = task(3L, 1);
        when(repository.findAllByUserId(10L))
                .thenReturn(List.of(dependent, independent, dependency));

        assertEquals(
                List.of(dependency, dependent, independent), service.getRecommendedOrder(10L, null)
                        .result()
        );
    }

    // Проверяет исключение завершённых задач из рекомендаций
    @Test
    void recommendationsExcludeCompletedTasks() {
        TaskDto completed = new TaskDto(
                1L,
                10L,
                "Done",
                "",
                10,
                TaskStatus.completed,
                null,
                null,
                null
        );
        TaskDto active = task(2L, 1);
        when(repository.findAllByUserId(10L)).thenReturn(List.of(completed, active));

        assertEquals(
                List.of(active), service.getRecommendedOrder(10L, null)
                        .result()
        );
    }

    // Проверяет блокировку задачи и её потомка скрытой невыполненной зависимостью
    @Test
    void hiddenUnfinishedDependencyBlocksTaskAndItsDependent() {
        TaskDto blocked = task(1L, 10, null, 1).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                999L,
                                "Hidden",
                                TaskStatus.started
                        )
                )
        );
        TaskDto dependent = task(2L, 5).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                1L,
                                "Blocked",
                                TaskStatus.planned
                        )
                )
        );
        TaskDto independent = task(3L, 1);
        when(repository.findAllByUserId(10L)).thenReturn(List.of(blocked, dependent, independent));

        assertEquals(
                List.of(independent), service.getRecommendedOrder(10L, null)
                        .result()
        );
    }

    // Проверяет отсутствие блокировки при завершённой скрытой зависимости
    @Test
    void completedHiddenDependencyDoesNotBlockTask() {
        TaskDto active = task(1L, 5).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                999L,
                                "Hidden",
                                TaskStatus.completed
                        )
                )
        );
        when(repository.findAllByUserId(10L)).thenReturn(List.of(active));

        assertEquals(
                List.of(active), service.getRecommendedOrder(10L, null)
                        .result()
        );
    }

    // Проверяет исключение при цикле в рекомендациях
    @Test
    void rejectsCycleInRecommendations() {
        TaskDto first = task(1L, 5).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                2L,
                                "Second",
                                TaskStatus.planned
                        )
                )
        );
        TaskDto second = task(2L, 5).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                1L,
                                "First",
                                TaskStatus.planned
                        )
                )
        );
        when(repository.findAllByUserId(10L)).thenReturn(List.of(first, second));

        assertThrows(
                TaskDependencyCycleException.class, () -> service.getRecommendedOrder(10L, null)
                        .result()
        );
    }

    // Проверяет пустые рекомендации и Top N при отсутствии задач
    @Test
    void emptyTaskListGivesEmptyRecommendationsAndTopN() {
        when(repository.findAllByUserId(10L)).thenReturn(List.of());

        assertEquals(
                List.of(), service.getRecommendedOrder(10L, null)
                        .result()
        );
        assertEquals(
                List.of(), service.getTopNPriorityTasks(10L, 3, TopNAlgorithm.BST)
                        .result()
        );
    }

    // Проверяет рекомендации только по выбранным доступным задачам без дублей
    @Test
    void recommendsOnlySelectedAvailableTasks() {
        TaskDto dependency = task(1L, 1);
        TaskDto dependent = task(2L, 10).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                1L,
                                "Dependency",
                                TaskStatus.planned
                        )
                )
        );
        TaskDto unselected = task(3L, 9);
        when(repository.findAllByUserId(10L))
                .thenReturn(List.of(unselected, dependent, dependency));

        var result = service.getRecommendedOrder(10L, List.of(2L, 1L, 2L, 999L));

        assertEquals(List.of(dependency, dependent), result.result());
        assertTrue(result.executionTimeMs() >= 0);
        verify(repository, never()).findAll();
        verify(repository, never()).findById(any());
    }

    // Проверяет пустые рекомендации при явно пустом списке ID
    @Test
    void emptySelectionGivesEmptyRecommendations() {
        when(repository.findAllByUserId(10L)).thenReturn(List.of(task(1L, 5)));

        assertEquals(
                List.of(), service.getRecommendedOrder(10L, List.of())
                        .result()
        );
    }

    // Проверяет блокировку цепочки незавершённой зависимостью вне выбранного списка
    @Test
    void unselectedUnfinishedDependencyBlocksSelectedChain() {
        TaskDto dependency = task(1L, 1);
        TaskDto blocked = task(2L, 10, null, 1).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                1L,
                                "Dependency",
                                TaskStatus.planned
                        )
                )
        );
        TaskDto dependent = task(3L, 5).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                2L,
                                "Blocked",
                                TaskStatus.planned
                        )
                )
        );
        TaskDto independent = task(4L, 1);
        when(repository.findAllByUserId(10L))
                .thenReturn(List.of(dependency, blocked, dependent, independent));

        assertEquals(
                List.of(independent), service.getRecommendedOrder(10L, List.of(2L, 3L, 4L))
                        .result()
        );
    }

    // Проверяет, что завершённая зависимость вне списка не блокирует выбранную
    // задачу
    @Test
    void completedDependencyOutsideSelectionDoesNotBlockTask() {
        TaskDto active = task(1L, 5).withDependencies(
                List.of(
                        new TaskDependencyDto(
                                999L,
                                "Completed",
                                TaskStatus.completed
                        )
                )
        );
        when(repository.findAllByUserId(10L)).thenReturn(List.of(active, task(2L, 10)));

        assertEquals(
                List.of(active), service.getRecommendedOrder(10L, List.of(1L))
                        .result()
        );
    }

    // Проверяет поиск подстроки без учёта регистра среди доступных задач
    @ParameterizedTest
    @ValueSource(strings = {"отч", "чёт", "ЧЁТ", "Подготовить отчёт"})
    void searchesUserTasksByName(
            String query
    ) {
        TaskDto report = new TaskDto(
                1L,
                10L,
                "Подготовить отчёт",
                "",
                5,
                TaskStatus.planned,
                null,
                null,
                null
        );
        when(repository.findAllByUserId(10L)).thenReturn(List.of(report, task(2L, 5)));

        var result = service.searchTasks(10L, query);

        assertEquals(List.of(report), result.result());
        assertTrue(result.executionTimeMs() >= 0);
        verify(repository).findAllByUserId(10L);
        verify(repository, never()).findAll();
    }

    // Проверяет пустой измеренный результат при отсутствии совпадений
    @Test
    void missingSearchReturnsEmptyMeasuredResult() {
        when(repository.findAllByUserId(10L)).thenReturn(List.of(task(1L, 5)));

        var result = service.searchTasks(10L, "письмо");

        assertEquals(List.of(), result.result());
        assertTrue(result.executionTimeMs() >= 0);
        verify(repository).findAllByUserId(10L);
    }

    private static TaskDto task(
            Long id,
            int priority
    ) {
        return task(id, priority, null, null);
    }

    private static TaskDto task(
            Long id,
            int priority,
            OffsetDateTime deadline,
            Integer estimatedDurationMinutes
    ) {
        return new TaskDto(
                id,
                10L,
                "Task",
                "",
                priority,
                TaskStatus.planned,
                deadline,
                estimatedDurationMinutes,
                null,
                null,
                List.of(),
                List.of()
        );
    }
}
