package com.team.task_manager.service.task;

import static com.team.task_manager.jooq.generated.Tables.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import com.team.task_manager.controller.task.entity.TaskMapper;
import com.team.task_manager.controller.task.entity.request.CreateTaskRequest;
import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.mock.web.MockMultipartFile;

@SpringBootTest
class TaskImportTransactionTest {
    @Autowired
    private TaskService taskService;
    @Autowired
    private TaskImportService taskImportService;
    @Autowired
    private TaskMapper taskMapper;
    @Autowired
    private DSLContext dsl;
    @MockitoSpyBean
    private TaskMemberService taskMemberService;
    private Long userId;

    @BeforeEach
    void createUser() {
        userId = dsl.insertInto(USERS)
                .set(USERS.USERNAME, "import-test-" + UUID.randomUUID())
                .set(USERS.PASSWORD_HASH, "test-hash")
                .returning(USERS.ID)
                .fetchSingle(USERS.ID);
    }

    @AfterEach
    void cleanUp() {
        if (userId != null) {
            dsl.deleteFrom(TASKS)
                    .where(TASKS.CREATED_BY_USER_ID.eq(userId))
                    .execute();
            dsl.deleteFrom(USERS)
                    .where(USERS.ID.eq(userId))
                    .execute();
        }
    }

    // Проверяет сохранение всех импортированных задач и владельцев в БД
    @Test
    void savesAllTasksAndTheirOwners() {
        taskImportService.importTasks(
                new MockMultipartFile(
                        "file",
                        "tasks.json",
                        "application/json",
                        """
                                [{"name":"Первая","description":null,"priority":0,"deadline":null,"estimatedDurationMinutes":90},
                                 {"name":"Вторая","description":null,"priority":10,"deadline":null,"estimatedDurationMinutes":null}]
                                """
                                .getBytes(StandardCharsets.UTF_8)
                ), userId
        );

        var tasks = dsl.selectFrom(TASKS)
                .where(TASKS.CREATED_BY_USER_ID.eq(userId))
                .fetch();
        assertEquals(2, tasks.size());
        assertEquals(
                90, tasks.stream()
                        .filter(
                                task -> task.getName()
                                        .equals("Первая")
                        )
                        .findFirst()
                        .orElseThrow()
                        .getEstimatedDurationMinutes()
        );
        assertNull(
                tasks.stream()
                        .filter(
                                task -> task.getName()
                                        .equals("Вторая")
                        )
                        .findFirst()
                        .orElseThrow()
                        .getEstimatedDurationMinutes()
        );
        assertTrue(
                tasks.stream()
                        .allMatch(task -> task.getStatus() == TaskStatus.planned)
        );
        assertEquals(
                2, dsl.fetchCount(
                        TASK_MEMBERS, TASK_MEMBERS.USER_ID.eq(userId)
                                .and(TASK_MEMBERS.ROLE.eq(TaskMemberRole.owner))
                )
        );
    }

    // Проверяет откат всего импорта при недопустимом приоритете
    @Test
    void rejectsEntireTaskInsertWhenOnePriorityIsInvalid() {
        var valid = taskMapper.toCreateDto(
                new CreateTaskRequest(
                        "Первая",
                        null,
                        1,
                        null,
                        null
                )
        );
        var invalid = taskMapper.toCreateDto(
                new CreateTaskRequest(
                        "Вторая",
                        null,
                        11,
                        null,
                        null
                )
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> taskService.createAll(List.of(valid, invalid), userId)
        );

        assertEquals(0, dsl.fetchCount(TASKS, TASKS.CREATED_BY_USER_ID.eq(userId)));
        assertEquals(0, dsl.fetchCount(TASK_MEMBERS, TASK_MEMBERS.USER_ID.eq(userId)));
    }

    // Проверяет откат задач при ошибке добавления владельцев
    @Test
    void rollsBackTasksWhenAddingOwnersFails() {
        var first = taskMapper.toCreateDto(
                new CreateTaskRequest(
                        "Первая",
                        null,
                        1,
                        null,
                        null
                )
        );
        var second = taskMapper.toCreateDto(
                new CreateTaskRequest(
                        "Вторая",
                        null,
                        2,
                        null,
                        null
                )
        );
        doThrow(new IllegalStateException("Ошибка добавления владельцев")).when(taskMemberService)
                .addOwners(anyList(), eq(userId));

        assertThrows(
                IllegalStateException.class,
                () -> taskService.createAll(List.of(first, second), userId)
        );

        assertEquals(0, dsl.fetchCount(TASKS, TASKS.CREATED_BY_USER_ID.eq(userId)));
        assertEquals(0, dsl.fetchCount(TASK_MEMBERS, TASK_MEMBERS.USER_ID.eq(userId)));
    }
}
