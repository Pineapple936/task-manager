package com.team.task_manager.service.task;

import static com.team.task_manager.jooq.generated.Tables.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.team.task_manager.controller.task.entity.TaskMapper;
import com.team.task_manager.controller.task.entity.request.CreateTaskRequest;
import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.TaskRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
    @MockitoSpyBean
    private TaskRepository taskRepository;
    private Long userId;
    private Long otherUserId;

    @BeforeEach
    void createUser() {
        userId = dsl.insertInto(USERS)
                .set(USERS.USERNAME, "import-test-" + UUID.randomUUID())
                .returning(USERS.ID)
                .fetchSingle(USERS.ID);
        otherUserId = dsl.insertInto(USERS)
                .set(USERS.USERNAME, "import-test-" + UUID.randomUUID())
                .returning(USERS.ID)
                .fetchSingle(USERS.ID);
    }

    @AfterEach
    void cleanUp() {
        for (Long id : new Long[]{userId, otherUserId}) {
            if (id != null) {
                dsl.deleteFrom(TASKS)
                        .where(TASKS.CREATED_BY_USER_ID.eq(id))
                        .execute();
                dsl.deleteFrom(USERS)
                        .where(USERS.ID.eq(id))
                        .execute();
            }
        }
    }

    // Проверяет откат задач и владельцев при ошибке участников или связей
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rollsBackAllOwnersWhenImportFails(
            boolean withDependencies
    ) {
        if (withDependencies) {
            doThrow(new IllegalStateException("Ошибка добавления связи")).when(taskRepository)
                    .addDependency(anyLong(), anyLong());
        } else {
            doThrow(new IllegalStateException("Ошибка добавления владельцев"))
                    .when(taskMemberService)
                    .addOwners(anyList(), eq(otherUserId));
        }

        assertThrows(
                IllegalStateException.class,
                () -> taskImportService.importTasksForUsers(adminImportFile(withDependencies))
        );

        if (withDependencies) {
            verify(taskMemberService).addOwner(anyLong(), eq(userId));
            verify(taskMemberService).addOwner(anyLong(), eq(otherUserId));
        } else {
            verify(taskMemberService).addOwners(anyList(), eq(userId));
        }
        for (Long id : List.of(userId, otherUserId)) {
            assertEquals(0, dsl.fetchCount(TASKS, TASKS.CREATED_BY_USER_ID.eq(id)));
            assertEquals(0, dsl.fetchCount(TASK_MEMBERS, TASK_MEMBERS.USER_ID.eq(id)));
        }
    }

    // Проверяет сохранение задач разных владельцев с зависимостями и без них
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void commitsTasksForDifferentOwners(
            boolean withDependencies
    ) {
        taskImportService.importTasksForUsers(adminImportFile(withDependencies));

        for (Long id : List.of(userId, otherUserId)) {
            var task = dsl.selectFrom(TASKS)
                    .where(TASKS.CREATED_BY_USER_ID.eq(id))
                    .fetchSingle();
            assertEquals(id.equals(userId) ? "Первая" : "Вторая", task.getName());
            assertEquals(
                    1, dsl.fetchCount(
                            TASK_MEMBERS, TASK_MEMBERS.TASK_ID.eq(task.getId())
                                    .and(TASK_MEMBERS.USER_ID.eq(id))
                                    .and(TASK_MEMBERS.ROLE.eq(TaskMemberRole.owner))
                    )
            );
        }
        Long firstId = dsl.select(TASKS.ID)
                .from(TASKS)
                .where(TASKS.CREATED_BY_USER_ID.eq(userId))
                .fetchSingle(TASKS.ID);
        Long secondId = dsl.select(TASKS.ID)
                .from(TASKS)
                .where(TASKS.CREATED_BY_USER_ID.eq(otherUserId))
                .fetchSingle(TASKS.ID);
        assertEquals(
                withDependencies ? 1 : 0,
                dsl.fetchCount(
                        TASK_DEPENDENCIES, TASK_DEPENDENCIES.TASK_ID.eq(secondId)
                                .and(TASK_DEPENDENCIES.DEPENDS_ON_TASK_ID.eq(firstId))
                )
        );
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
    private MockMultipartFile adminImportFile(
            boolean withDependencies
    ) {
        return new MockMultipartFile(
                "file",
                "tasks.json",
                "application/json",
                """
                        [{"ownerUserId":%d,"name":"Первая","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null%s},
                         {"ownerUserId":%d,"name":"Вторая","description":null,"priority":2,"deadline":null,"estimatedDurationMinutes":null%s}]
                        """
                        .formatted(
                                userId,
                                withDependencies ? ",\"taskKey\":\"A\",\"dependencyKeys\":[]" : "",
                                otherUserId,
                                withDependencies
                                        ? ",\"taskKey\":\"B\",\"dependencyKeys\":[\"A\"]"
                                        : ""
                        )
                        .getBytes(StandardCharsets.UTF_8)
        );
    }
}
