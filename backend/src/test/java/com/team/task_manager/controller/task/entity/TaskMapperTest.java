package com.team.task_manager.controller.task.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.team.task_manager.controller.task.entity.request.CreateTaskRequest;
import com.team.task_manager.controller.task.entity.request.UpdateTaskRequest;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.tag.entity.TagDto;
import com.team.task_manager.repository.task.entity.TaskDependencyDto;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.entity.TaskUpdateDto;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openapitools.jackson.nullable.JsonNullable;

class TaskMapperTest {
    private final TaskMapper mapper = new TaskMapper();

    // Проверяет преобразование статуса API в статус БД
    @Test
    void mapsApiStatusToDatabaseStatus() {
        UpdateTaskRequest request = new UpdateTaskRequest(
                JsonNullable.undefined(),
                JsonNullable.undefined(),
                JsonNullable.undefined(),
                JsonNullable.of(TaskApiStatus.started),
                JsonNullable.undefined(),
                JsonNullable.undefined()
        );

        TaskUpdateDto update = mapper.toUpdateDto(request);

        assertEquals(TaskStatus.started, update.status());
    }

    // Проверяет перенос переданного дедлайна в DTO обновления
    @Test
    void mapsSpecifiedDeadline() {
        OffsetDateTime deadline = OffsetDateTime.parse("2026-12-01T12:00:00Z");
        UpdateTaskRequest request = new UpdateTaskRequest(
                JsonNullable.undefined(),
                JsonNullable.undefined(),
                JsonNullable.undefined(),
                JsonNullable.undefined(),
                JsonNullable.of(deadline),
                JsonNullable.undefined()
        );

        TaskUpdateDto update = mapper.toUpdateDto(request);

        assertTrue(update.deadlineSpecified());
        assertEquals(deadline, update.deadline());
    }

    // Проверяет преобразование явного null для удаления дедлайна
    @Test
    void mapsExplicitNullDeadlineForClearing() {
        UpdateTaskRequest request = new UpdateTaskRequest(
                JsonNullable.undefined(),
                JsonNullable.undefined(),
                JsonNullable.undefined(),
                JsonNullable.undefined(),
                JsonNullable.of(null),
                JsonNullable.undefined()
        );

        TaskUpdateDto update = mapper.toUpdateDto(request);

        assertTrue(update.deadlineSpecified());
        assertNull(update.deadline());
    }

    // Проверяет преобразование статуса БД в статус API
    @Test
    void mapsDatabaseStatusToApiStatus() {
        TaskDto task = new TaskDto(
                1L,
                2L,
                "Task",
                "Description",
                5,
                TaskStatus.planned,
                null,
                OffsetDateTime.parse("2026-12-01T12:00:00Z"),
                OffsetDateTime.parse("2026-12-01T12:00:00Z")
        );

        assertEquals(
                TaskApiStatus.planned, mapper.toDetailsResponse(task)
                        .status()
        );
    }

    // Проверяет начальный статус и пустое описание новой задачи
    @Test
    void appliesDefaultsToCreatedTask() {
        TaskDto task = mapper.toCreateDto(
                new CreateTaskRequest(
                        "Task",
                        null,
                        5,
                        null,
                        null
                )
        );

        assertEquals("", task.description());
        assertEquals(TaskStatus.planned, task.status());
    }

    // Проверяет перенос зависимостей в ответ API
    @Test
    void mapsTaskDependenciesToApiResponse() {
        TaskDto task = new TaskDto(
                1L,
                2L,
                "Task",
                "Description",
                5,
                TaskStatus.planned,
                null,
                OffsetDateTime.parse("2026-12-01T12:00:00Z"),
                OffsetDateTime.parse("2026-12-01T12:00:00Z"),
                java.util.List.of(
                        new TaskDependencyDto(
                                3L,
                                "Dependency",
                                TaskStatus.completed
                        )
                )
        );

        var response = mapper.toDetailsResponse(task);

        assertEquals(
                1, response.dependencies()
                        .size()
        );
        assertEquals(
                3L, response.dependencies()
                        .getFirst()
                        .id()
        );
        assertEquals(
                TaskApiStatus.completed, response.dependencies()
                        .getFirst()
                        .status()
        );
    }

    // Проверяет владельца своего, чужого и общего тега в подробностях и списке
    // задач
    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {2, 3})
    void mapsTaskTagsToApiResponse(
            Long ownerUserId
    ) {
        TaskDto task = new TaskDto(
                1L,
                2L,
                "Task",
                "Description",
                5,
                TaskStatus.planned,
                null,
                null,
                OffsetDateTime.parse("2026-12-01T12:00:00Z"),
                OffsetDateTime.parse("2026-12-01T12:00:00Z"),
                java.util.List.of(),
                java.util.List.of(
                        new TagDto(
                                4L,
                                "Важное",
                                ownerUserId
                        )
                )
        );

        var response = mapper.toDetailsResponse(task);

        assertEquals(
                ownerUserId, response.tags()
                        .getFirst()
                        .ownerUserId()
        );

        assertEquals(
                1, response.tags()
                        .size()
        );
        assertEquals(
                4L, response.tags()
                        .getFirst()
                        .id()
        );
        assertEquals(
                "Важное", response.tags()
                        .getFirst()
                        .name()
        );
        assertEquals(
                response.tags(), mapper.toListItemResponse(task)
                        .tags()
        );
    }
}
