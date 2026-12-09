package com.team.task_manager.service.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.tag.entity.TagDto;
import com.team.task_manager.service.task.entity.filter.TaskFilterCriteria;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TaskFilterTest {
    private final TaskFilter filter = new TaskFilter();
    private final OffsetDateTime deadline = OffsetDateTime.parse("2026-12-10T12:00:00Z");
    private final TaskDto planned = new TaskDto(
            1L,
            10L,
            "Первая",
            "",
            5,
            TaskStatus.planned,
            deadline,
            null,
            null
    );
    private final TaskDto completed = new TaskDto(
            2L,
            10L,
            "Вторая",
            "",
            10,
            TaskStatus.completed,
            null,
            null,
            null
    );
    private final List<TaskDto> tasks = List.of(planned, completed);

    // Проверяет сохранение всех задач при отсутствии фильтров
    @Test
    void returnsAllTasksWithoutFilters() {
        var criteria = new TaskFilterCriteria(
                null,
                null,
                null,
                null
        );

        assertSame(tasks, filter.filter(tasks, criteria));
    }

    // Проверяет быстрый возврат исходного списка при пустом выборе тегов
    @Test
    void ignoresEmptyTagSelection() {
        var criteria = new TaskFilterCriteria(
                null,
                null,
                null,
                null,
                Set.of()
        );

        assertSame(tasks, filter.filter(tasks, criteria));
    }

    // Проверяет отбор по любому выбранному ID без дублей и смешивания одноимённых
    // тегов
    @Test
    void filtersByAnySelectedTagId() {
        TagDto firstTag = new TagDto(
                1L,
                "Работа",
                null
        );
        TagDto secondTag = new TagDto(
                2L,
                "Работа",
                null
        );
        TaskDto first = planned.withTags(List.of(firstTag, secondTag));
        TaskDto second = completed.withTags(List.of(secondTag));
        List<TaskDto> taggedTasks = List.of(first, second, planned);

        assertEquals(
                List.of(first), filter.filter(
                        taggedTasks, new TaskFilterCriteria(
                                null,
                                null,
                                null,
                                null,
                                Set.of(1L)
                        )
                )
        );
        assertEquals(
                List.of(first, second), filter.filter(
                        taggedTasks, new TaskFilterCriteria(
                                null,
                                null,
                                null,
                                null,
                                Set.of(1L, 2L)
                        )
                )
        );
        assertEquals(
                List.of(), filter.filter(
                        taggedTasks, new TaskFilterCriteria(
                                null,
                                null,
                                null,
                                null,
                                Set.of(999L)
                        )
                )
        );
        assertEquals(
                List.of(), filter.filter(
                        List.of(), new TaskFilterCriteria(
                                null,
                                null,
                                null,
                                null,
                                Set.of(1L)
                        )
                )
        );
    }

    // Проверяет поиск подстроки названия без учёта регистра
    @ParameterizedTest
    @ValueSource(strings = {"ерв", "ЕРВ"})
    void filtersByNameSubstring(
            String query
    ) {
        var criteria = new TaskFilterCriteria(
                null,
                null,
                null,
                null,
                null,
                query
        );

        assertEquals(List.of(planned), filter.filter(tasks, criteria));
    }

    // Проверяет пустой результат при отсутствии совпадений и при пустом списке
    // задач
    @Test
    void returnsEmptyWhenQueryDoesNotMatch() {
        var criteria = new TaskFilterCriteria(
                null,
                null,
                null,
                null,
                null,
                "Нет совпадений"
        );

        assertEquals(List.of(), filter.filter(tasks, criteria));
        assertEquals(List.of(), filter.filter(List.of(), criteria));
    }

    // Проверяет быстрый возврат исходного списка при пустом или пробельном query
    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void ignoresBlankQuery(
            String query
    ) {
        var criteria = new TaskFilterCriteria(
                null,
                null,
                null,
                null,
                null,
                query
        );

        assertSame(tasks, filter.filter(tasks, criteria));
    }

    // Проверяет отбор задач по статусу
    @Test
    void filtersByStatus() {
        var criteria = new TaskFilterCriteria(
                TaskStatus.completed,
                null,
                null,
                null
        );

        assertEquals(List.of(completed), filter.filter(tasks, criteria));
    }

    // Проверяет отбор задач по приоритету
    @Test
    void filtersByPriority() {
        var criteria = new TaskFilterCriteria(
                null,
                5,
                null,
                null
        );

        assertEquals(List.of(planned), filter.filter(tasks, criteria));
    }

    // Проверяет включение границ диапазона и исключение задач без дедлайна
    @Test
    void includesDeadlineAtRangeBoundaryAndExcludesMissingDeadline() {
        var criteria = new TaskFilterCriteria(
                null,
                null,
                deadline,
                deadline
        );

        assertEquals(List.of(planned), filter.filter(tasks, criteria));
    }

    // Проверяет исключение задач со сроком вне диапазона
    @Test
    void excludesDeadlinesOutsideRange() {
        var criteria = new TaskFilterCriteria(
                null,
                null,
                deadline.plusDays(1),
                deadline.plusDays(2)
        );

        assertEquals(List.of(), filter.filter(tasks, criteria));
    }

    // Проверяет совместное применение тегов, статуса, приоритета и диапазона дат
    @Test
    void combinesAllFilters() {
        var criteria = new TaskFilterCriteria(
                TaskStatus.planned,
                5,
                deadline.minusDays(1),
                deadline.plusDays(1),
                Set.of(1L)
        );
        TagDto tag = new TagDto(
                1L,
                "Курсовая",
                null
        );
        TaskDto taggedPlanned = planned.withTags(List.of(tag));
        TaskDto taggedCompleted = completed.withTags(List.of(tag));

        assertEquals(
                List.of(taggedPlanned),
                filter.filter(List.of(planned, taggedPlanned, taggedCompleted), criteria)
        );
    }
}
