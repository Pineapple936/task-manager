package com.team.task_manager.controller.task;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.team.task_manager.config.JacksonConfig;
import com.team.task_manager.controller.error.GlobalExceptionHandler;
import com.team.task_manager.controller.error.exception.task.TaskCompletionBlockedException;
import com.team.task_manager.controller.task.entity.TaskMapper;
import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.entity.TaskMemberDto;
import com.team.task_manager.repository.task.entity.TaskUpdateDto;
import com.team.task_manager.service.algorithm.AlgorithmResult;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.task.TaskMemberService;
import com.team.task_manager.service.task.TaskService;
import com.team.task_manager.service.task.TaskImportService;
import com.team.task_manager.service.task.entity.filter.TaskFilterCriteria;
import com.team.task_manager.service.task.entity.sort.SortDirection;
import com.team.task_manager.service.task.entity.sort.TaskSortField;
import com.team.task_manager.service.task.entity.sort.TopNAlgorithm;
import java.time.OffsetDateTime;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullSource;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class TaskControllerTest {
    private static final Long USER_ID = 10L;

    private TaskService taskService;
    private TaskMemberService taskMemberService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        taskService = mock(TaskService.class);
        taskMemberService = mock(TaskMemberService.class);
        TaskController controller = new TaskController(
                taskService,
                taskMemberService,
                new TaskMapper(),
                mock(TaskImportService.class)
        );
        JacksonConfig config = new JacksonConfig();
        var builder = JsonMapper.builder()
                .findAndAddModules();
        config.rejectFloatingPointIntegers()
                .customize(builder);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new JacksonJsonHttpMessageConverter(builder.build()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        AuthenticatedUser principal = new AuthenticatedUser(
                USER_ID,
                "egor",
                UserRole.USER
        );
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken
                                .authenticated(principal, null, java.util.List.of())
                );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // Проверяет ответ 400 для неверных параметров без вызова сервиса
    @Test
    void rejectsMalformedAndMissingRequestParametersWithoutCallingService() throws Exception {
        for (String url : new String[]{"/tasks?priority=abc", "/tasks?status=unknown",
                "/tasks?deadlineFrom=xxx", "/tasks/abc", "/tasks/search",
                "/tasks/top-priority?n=abc", "/tasks/recommended?taskIds=abc"}) {
            mockMvc.perform(get(url))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        }
        verifyNoInteractions(taskService);
    }

    // Проверяет, что Top N всегда использует BST независимо от параметра algorithm
    @ParameterizedTest
    @ValueSource(
            strings = {"/tasks/top-priority?n=3", "/tasks/top-priority?n=3&algorithm=QUICK",
                    "/tasks/top-priority?n=3&algorithm=unknown"}
    )
    void alwaysUsesBstForTopN(
            String url
    ) throws Exception {
        when(taskService.getTopNPriorityTasks(USER_ID, 3, TopNAlgorithm.BST)).thenReturn(
                new AlgorithmResult<>(
                        java.util.List.of(),
                        0
                )
        );

        mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").isEmpty());

        verify(taskService).getTopNPriorityTasks(USER_ID, 3, TopNAlgorithm.BST);
    }

    // Проверяет ответ 409 при завершении задачи с невыполненными зависимостями
    @Test
    void returnsConflictWhenTaskDependenciesAreIncomplete() throws Exception {
        when(taskService.update(eq(20L), any(), eq(USER_ID)))
                .thenThrow(new TaskCompletionBlockedException(20L));

        mockMvc.perform(
                put("/tasks/20").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Task\",\"priority\":5,\"status\":\"completed\"}")
        )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("TASK_COMPLETION_BLOCKED"))
                .andExpect(
                        jsonPath("$.message").value(
                                "Нельзя завершить задачу, пока не выполнены все её зависимости"
                        )
                );

        verifyNoInteractions(taskMemberService);
    }

    // Проверяет валидацию тела запроса до вызова сервиса
    @Test
    void validatesRequestBeforeCallingService() throws Exception {
        mockMvc.perform(
                post("/tasks").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"priority\":5}")
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));

        verifyNoInteractions(taskService);
    }

    // Проверяет отсутствие сортировки и стандартные значения параметров
    @ParameterizedTest
    @ValueSource(
            strings = {"/tasks", "/tasks?direction=&algorithm=", "/tasks?algorithm=QUICK",
                    "/tasks?algorithm=UNKNOWN", "/tasks?tagIds="}
    )
    void doesNotRequestSortingWhenSortFieldIsMissing(
            String url
    ) throws Exception {
        TaskFilterCriteria emptyFilter = new TaskFilterCriteria(
                null,
                null,
                null,
                null
        );
        when(taskService.findAll(USER_ID, emptyFilter, null, SortDirection.ASC)).thenReturn(
                new AlgorithmResult<>(
                        java.util.List.of(),
                        0
                )
        );

        mockMvc.perform(get(url))
                .andExpect(status().isOk());

        verify(taskService).findAll(USER_ID, emptyFilter, null, SortDirection.ASC);
    }

    // Проверяет передачу фильтров и сортировки из запроса в сервис
    @Test
    void passesFiltersAndSortingToService() throws Exception {
        OffsetDateTime deadlineFrom = OffsetDateTime.parse("2026-10-01T00:00:00Z");
        OffsetDateTime deadlineTo = OffsetDateTime.parse("2026-10-31T23:59:59Z");

        when(
                taskService.findAll(
                        USER_ID, new TaskFilterCriteria(
                                TaskStatus.planned,
                                3,
                                deadlineFrom,
                                deadlineTo,
                                Set.of(1L, 2L)
                        ), TaskSortField.DEADLINE, SortDirection.DESC
                )
        ).thenReturn(
                new AlgorithmResult<>(
                        java.util.List.of(),
                        0
                )
        );

        mockMvc.perform(
                get("/tasks").queryParam("status", "planned")
                        .queryParam("priority", "3")
                        .queryParam("deadlineFrom", deadlineFrom.toString())
                        .queryParam("deadlineTo", deadlineTo.toString())
                        .queryParam("tagIds", "1", "2", "2")
                        .queryParam("sortBy", "DEADLINE")
                        .queryParam("direction", "DESC")
                        .queryParam("algorithm", "QUICK")
        )
                .andExpect(status().isOk());

        verify(taskService).findAll(
                USER_ID, new TaskFilterCriteria(
                        TaskStatus.planned,
                        3,
                        deadlineFrom,
                        deadlineTo,
                        Set.of(1L, 2L)
                ), TaskSortField.DEADLINE, SortDirection.DESC
        );
    }

    // Проверяет отказ при обратном диапазоне дат
    @Test
    void rejectsInvalidDeadlineRange() throws Exception {
        mockMvc.perform(
                get("/tasks").queryParam("deadlineFrom", "2026-10-31T00:00:00Z")
                        .queryParam("deadlineTo", "2026-10-01T00:00:00Z")
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_TASK_FILTER"));

        verifyNoInteractions(taskService);
    }

    // Проверяет отказ при приоритете фильтра вне диапазона от 0 до 10
    @Test
    void rejectsPriorityFilterOutsideAllowedRange() throws Exception {
        mockMvc.perform(get("/tasks").queryParam("priority", "11"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_TASK_FILTER"));

        verifyNoInteractions(taskService);
    }

    // Проверяет ответ 201 с созданной задачей и её участниками
    @ParameterizedTest
    @NullSource
    @ValueSource(ints = {1, 90, 2147483647})
    void createsTaskForAuthenticatedUserAndReturnsApiResponse(
            Integer duration
    ) throws Exception {
        OffsetDateTime createdAt = OffsetDateTime.parse("2026-10-23T00:00:00+03:00");
        TaskDto createdTask = new TaskDto(
                1L,
                USER_ID,
                "Task",
                "Description",
                0,
                TaskStatus.planned,
                null,
                duration,
                createdAt,
                createdAt,
                java.util.List.of(),
                java.util.List.of()
        );
        when(taskService.create(any(), eq(USER_ID))).thenReturn(createdTask);
        when(taskMemberService.findAll(1L, USER_ID)).thenReturn(
                java.util.List.of(
                        new TaskMemberDto(
                                1L,
                                USER_ID,
                                "egor",
                                TaskMemberRole.owner
                        )
                )
        );

        mockMvc.perform(
                post("/tasks").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Task","description":"Description","priority":0,
                                 "estimatedDurationMinutes":%s}
                                """.formatted(duration))
        )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.name").value("Task"))
                .andExpect(jsonPath("$.priority").value(0))
                .andExpect(jsonPath("$.status").value("planned"))
                .andExpect(jsonPath("$.description").value("Description"))
                .andExpect(jsonPath("$.estimatedDurationMinutes").value(duration))
                .andExpect(jsonPath("$.members[0].userId").value(USER_ID))
                .andExpect(jsonPath("$.members[0].username").value("egor"))
                .andExpect(jsonPath("$.members[0].role").value("owner"));

        verify(taskService)
                .create(
                        argThat(
                                task -> java.util.Objects
                                        .equals(task.estimatedDurationMinutes(), duration)
                        ), eq(USER_ID)
                );
        verify(taskMemberService).findAll(1L, USER_ID);
    }

    // Проверяет ответ 204 без тела после изменения задачи
    @Test
    void updatesTaskWithoutResponseBody() throws Exception {
        mockMvc.perform(
                put("/tasks/20").contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"name\":\"Updated task\",\"priority\":0,\"status\":\"planned\"}"
                        )
        )
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(taskService).update(
                20L, new TaskUpdateDto(
                        "Updated task",
                        "",
                        0,
                        TaskStatus.planned,
                        null,
                        null
                ), USER_ID
        );
        verifyNoInteractions(taskMemberService);
    }

    // Проверяет передачу всех полей полной замены в сервис
    @Test
    void passesAllReplacementFieldsToService() throws Exception {
        mockMvc.perform(
                put("/tasks/20").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Changed","description":"New description","priority":10,
                                 "status":"started","deadline":"2026-12-15T12:00:00Z",
                                 "estimatedDurationMinutes":90}
                                """)
        )
                .andExpect(status().isNoContent());
        verify(taskService).update(
                20L, new TaskUpdateDto(
                        "Changed",
                        "New description",
                        10,
                        TaskStatus.started,
                        OffsetDateTime.parse("2026-12-15T12:00:00Z"),
                        90
                ), USER_ID
        );
    }

    // Проверяет очистку необязательных полей при явном null
    @Test
    void clearsOptionalFieldsWithExplicitNull() throws Exception {
        mockMvc.perform(
                put("/tasks/20").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Task","priority":5,"status":"planned",
                                 "description":null,"deadline":null,"estimatedDurationMinutes":null}
                                """)
        )
                .andExpect(status().isNoContent());
        verify(taskService).update(
                20L, new TaskUpdateDto(
                        "Task",
                        "",
                        5,
                        TaskStatus.planned,
                        null,
                        null
                ), USER_ID
        );
    }

    // Проверяет отказ при отсутствии обязательных полей полной замены
    @ParameterizedTest
    @ValueSource(
            strings = {"{}", "{\"priority\":5,\"status\":\"planned\"}",
                    "{\"name\":\"Task\",\"status\":\"planned\"}",
                    "{\"name\":\"Task\",\"priority\":5}",
                    "{\"name\":\" \",\"priority\":5,\"status\":\"planned\"}",
                    "{\"name\":null,\"priority\":5,\"status\":\"planned\"}",
                    "{\"name\":\"Task\",\"priority\":null,\"status\":\"planned\"}",
                    "{\"name\":\"Task\",\"priority\":5,\"status\":null}"}
    )
    void rejectsIncompleteReplacement(
            String body
    ) throws Exception {
        mockMvc.perform(
                put("/tasks/20").contentType(MediaType.APPLICATION_JSON)
                        .content(body)
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        verifyNoInteractions(taskService, taskMemberService);
    }

    // Проверяет отсутствие прежней ручки частичного изменения задачи
    @Test
    void rejectsPatchForTask() throws Exception {
        mockMvc.perform(
                patch("/tasks/20").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Task\",\"priority\":5,\"status\":\"planned\"}")
        )
                .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(taskService, taskMemberService);
    }

    // Проверяет валидацию длительности при создании и изменении без вызова сервиса
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "2147483648", "\"abc\"", "true"})
    void rejectsInvalidEstimatedDuration(
            String duration
    ) throws Exception {
        String body = """
                {"name":"Task","priority":5,"estimatedDurationMinutes":%s}
                """.formatted(duration);
        mockMvc.perform(
                post("/tasks").contentType(MediaType.APPLICATION_JSON)
                        .content(body)
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        mockMvc.perform(
                put("/tasks/20").contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                                        {"name":"Task","priority":5,"status":"planned","estimatedDurationMinutes":%s}
                                        """
                                        .formatted(duration)
                        )
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        verifyNoInteractions(taskService, taskMemberService);
    }

    // Проверяет наличие участников в подробном ответе о задаче
    @Test
    void returnsMembersOnlyInDetailedTaskResponse() throws Exception {
        OffsetDateTime createdAt = OffsetDateTime.parse("2026-10-23T00:00:00+03:00");
        TaskDto task = new TaskDto(
                20L,
                USER_ID,
                "Task",
                "Description",
                0,
                TaskStatus.planned,
                null,
                createdAt,
                createdAt
        );
        when(taskService.findById(20L, USER_ID)).thenReturn(task);
        when(taskMemberService.findAll(20L, USER_ID)).thenReturn(
                java.util.List.of(
                        new TaskMemberDto(
                                20L,
                                USER_ID,
                                "egor",
                                TaskMemberRole.owner
                        )
                )
        );

        mockMvc.perform(get("/tasks/20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members[0].username").value("egor"))
                .andExpect(jsonPath("$.members[0].role").value("owner"));
    }

    // Проверяет HTTP-запрос добавления зависимости от имени пользователя
    @Test
    void addsTaskDependencyForAuthenticatedUser() throws Exception {
        mockMvc.perform(post("/tasks/20/dependencies/30"))
                .andExpect(status().isNoContent());

        verify(taskService).addDependency(20L, 30L, USER_ID);
    }

    // Проверяет HTTP-запрос удаления зависимости от имени пользователя
    @Test
    void deletesTaskDependencyForAuthenticatedUser() throws Exception {
        mockMvc.perform(delete("/tasks/20/dependencies/30"))
                .andExpect(status().isNoContent());

        verify(taskService).deleteDependency(20L, 30L, USER_ID);
    }

    // Проверяет HTTP-запрос добавления тега от имени пользователя
    @Test
    void addsTaskTagForAuthenticatedUser() throws Exception {
        mockMvc.perform(post("/tasks/20/tags/1"))
                .andExpect(status().isNoContent());

        verify(taskService).addTag(20L, 1L, USER_ID);
    }

    // Проверяет HTTP-запрос удаления тега от имени пользователя
    @Test
    void deletesTaskTagForAuthenticatedUser() throws Exception {
        mockMvc.perform(delete("/tasks/20/tags/1"))
                .andExpect(status().isNoContent());

        verify(taskService).deleteTag(20L, 1L, USER_ID);
    }

    // Проверяет HTTP-ответ со списком участников задачи
    @Test
    void returnsTaskMembersForAuthenticatedUser() throws Exception {
        when(taskMemberService.findAll(20L, USER_ID)).thenReturn(
                java.util.List.of(
                        new TaskMemberDto(
                                20L,
                                USER_ID,
                                "egor",
                                TaskMemberRole.owner
                        )
                )
        );

        mockMvc.perform(get("/tasks/20/members"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].userId").value(USER_ID))
                .andExpect(jsonPath("$[0].username").value("egor"))
                .andExpect(jsonPath("$[0].role").value("owner"));
    }

    // Проверяет передачу ID и роли при добавлении участника через HTTP
    @Test
    void addsTaskMemberForAuthenticatedOwner() throws Exception {
        mockMvc.perform(
                post("/tasks/20/members").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":30,\"role\":\"editor\"}")
        )
                .andExpect(status().isCreated());

        verify(taskMemberService).add(20L, 30L, TaskMemberRole.editor, USER_ID);
    }

    // Проверяет HTTP-запрос изменения роли участника
    @Test
    void changesTaskMemberRoleForAuthenticatedOwner() throws Exception {
        mockMvc.perform(
                patch("/tasks/20/members/30").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"viewer\"}")
        )
                .andExpect(status().isNoContent());

        verify(taskMemberService).updateRole(20L, 30L, TaskMemberRole.viewer, USER_ID);
    }

    // Проверяет HTTP-запрос удаления участника
    @Test
    void deletesTaskMemberForAuthenticatedOwner() throws Exception {
        mockMvc.perform(delete("/tasks/20/members/30"))
                .andExpect(status().isNoContent());

        verify(taskMemberService).delete(20L, 30L, USER_ID);
    }

    // Проверяет ответ 204 без тела после удаления задачи
    @Test
    void deletesTaskWithoutResponseBody() throws Exception {
        mockMvc.perform(delete("/tasks/20"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(taskService).delete(20L, USER_ID);
    }

    // Проверяет список задач и время во всех четырёх ответах без описания и
    // участников
    @Test
    void returnsTaskListWithoutLongDescription() throws Exception {
        TaskDto task = new TaskDto(
                20L,
                USER_ID,
                "Task",
                "Long description",
                5,
                TaskStatus.planned,
                null,
                90,
                null,
                null,
                java.util.List.of(),
                java.util.List.of()
        );
        when(taskService.findAll(eq(USER_ID), any(), any(), any())).thenReturn(
                new AlgorithmResult<>(
                        java.util.List.of(task),
                        1.42
                )
        );

        var timedTasks = new AlgorithmResult<>(
                java.util.List.of(task),
                1.42
        );
        when(taskService.searchTasks(USER_ID, "Task")).thenReturn(timedTasks);
        when(taskService.getTopNPriorityTasks(USER_ID, 5, TopNAlgorithm.BST))
                .thenReturn(timedTasks);
        when(taskService.getRecommendedOrder(USER_ID, null)).thenReturn(timedTasks);
        when(taskMemberService.findAllByTaskIds(java.util.List.of(20L), USER_ID)).thenReturn(
                java.util.Map.of(
                        20L, java.util.List.of(
                                new TaskMemberDto(
                                        20L,
                                        USER_ID,
                                        "egor",
                                        TaskMemberRole.owner
                                )
                        )
                )
        );

        for (String url : new String[]{"/tasks", "/tasks/search?name=Task", "/tasks/top-priority",
                "/tasks/recommended"}) {
            mockMvc.perform(get(url))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result[0].id").value(20))
                    .andExpect(jsonPath("$.result[0].name").value("Task"))
                    .andExpect(jsonPath("$.result[0].estimatedDurationMinutes").value(90))
                    .andExpect(jsonPath("$.result[0].description").doesNotExist())
                    .andExpect(jsonPath("$.result[0].members").doesNotExist())
                    .andExpect(jsonPath("$.result[0].owner.id").value(USER_ID))
                    .andExpect(jsonPath("$.result[0].owner.username").value("egor"))
                    .andExpect(jsonPath("$.result[0].owner.passwordHash").doesNotExist())
                    .andExpect(jsonPath("$.result[0].currentUserRole").value("owner"))
                    .andExpect(jsonPath("$.result[0].memberCount").value(1))
                    .andExpect(jsonPath("$.executionTimeMs").value(1.42));
        }
        verify(taskMemberService, times(4)).findAllByTaskIds(java.util.List.of(20L), USER_ID);
    }

    // Проверяет передачу выбранных ID задач в сервис рекомендаций
    @ParameterizedTest
    @ValueSource(strings = {"taskIds=20,21", "taskIds=20&taskIds=21"})
    void passesSelectedTasksToRecommendations(
            String query
    ) throws Exception {
        when(taskService.getRecommendedOrder(USER_ID, java.util.List.of(20L, 21L))).thenReturn(
                new AlgorithmResult<>(
                        java.util.List.of(),
                        0
                )
        );

        mockMvc.perform(get("/tasks/recommended?" + query))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").isEmpty());

        verify(taskService).getRecommendedOrder(USER_ID, java.util.List.of(20L, 21L));
    }

    // Проверяет, что пустой список ID не заменяется отсутствующим параметром
    @Test
    void passesEmptySelectionToRecommendations() throws Exception {
        when(taskService.getRecommendedOrder(USER_ID, java.util.List.of())).thenReturn(
                new AlgorithmResult<>(
                        java.util.List.of(),
                        0
                )
        );

        mockMvc.perform(get("/tasks/recommended?taskIds="))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").isEmpty());

        verify(taskService).getRecommendedOrder(USER_ID, java.util.List.of());
    }

    // Проверяет отказ при дробном приоритете до вызова сервиса
    @Test
    void rejectsFloatingPointPriorityBeforeCallingService() throws Exception {
        for (String priority : new String[]{"5.9", "0.5", "10.1", "5.0", "5e0"}) {
            mockMvc.perform(
                    post("/tasks").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Task\",\"priority\":" + priority + "}")
            )
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
            mockMvc.perform(
                    put("/tasks/20").contentType(MediaType.APPLICATION_JSON)
                            .content(
                                    "{\"name\":\"Task\",\"status\":\"planned\",\"priority\":"
                                            + priority + "}"
                            )
            )
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        }
        verifyNoInteractions(taskService, taskMemberService);
    }
}
