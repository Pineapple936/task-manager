package com.team.task_manager.controller.task;

import static com.team.task_manager.jooq.generated.Tables.TAGS;
import static com.team.task_manager.jooq.generated.Tables.USERS;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.tag.TagRepository;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.member.TaskMemberRepository;
import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import com.team.task_manager.service.task.TaskService;
import com.team.task_manager.service.task.TaskSorter;
import com.team.task_manager.service.task.entity.sort.SortAlgorithm;
import com.team.task_manager.service.task.entity.sort.SortDirection;
import com.team.task_manager.service.task.entity.sort.TaskSortField;
import jakarta.servlet.Filter;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Transactional
class AdminTaskControllerTest {
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private UserRepository users;
    @Autowired
    private TaskRepository tasks;
    @Autowired
    private TagRepository tags;
    @Autowired
    private TaskMemberRepository members;
    @Autowired
    private TaskService taskService;
    @MockitoSpyBean
    private TaskSorter taskSorter;
    @Autowired
    private DSLContext dsl;
    @Autowired
    private ObjectMapper mapper;

    private MockMvc mvc;
    private MockHttpSession adminSession;
    private UserDto admin;
    private UserDto owner;
    private UserDto otherOwner;

    @BeforeEach
    void setUp() {
        UserDto createdAdmin = users.create("admin-" + UUID.randomUUID());
        dsl.update(USERS)
                .set(USERS.ROLE, com.team.task_manager.jooq.generated.enums.UserRole.ADMIN)
                .where(USERS.ID.eq(createdAdmin.id()))
                .execute();
        admin = users.findById(createdAdmin.id())
                .orElseThrow();
        adminSession = session(admin);
        owner = users.create("owner-" + UUID.randomUUID());
        otherOwner = users.create("other-" + UUID.randomUUID());
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // Проверяет владельца, свою роль и число участников во всех вариантах списка
    // задач
    @ParameterizedTest
    @EnumSource(TaskMemberRole.class)
    void listsOwnershipAndMembership(
            TaskMemberRole role
    ) throws Exception {
        UserDto taskOwner = role == TaskMemberRole.owner ? owner : otherOwner;
        TaskDto task = createTask(taskOwner, "Совместная задача", 5, null);
        if (role != TaskMemberRole.owner) {
            members.add(task.id(), owner.id(), role);
        }
        members.add(task.id(), admin.id(), TaskMemberRole.viewer);
        int memberCount = role == TaskMemberRole.owner ? 2 : 3;

        for (String url : List.of(
                "/tasks", "/tasks/search?name=задача", "/tasks/top-priority", "/tasks/recommended"
        )) {
            mvc.perform(get(url).session(session(owner)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].owner.id").value(taskOwner.id()))
                    .andExpect(jsonPath("$[0].owner.username").value(taskOwner.username()))
                    .andExpect(jsonPath("$[0].currentUserRole").value(role.getLiteral()))
                    .andExpect(jsonPath("$[0].memberCount").value(memberCount))
                    .andExpect(jsonPath("$[0].members").doesNotExist());
        }
        for (String url : List.of("/admin/tasks", "/admin/tasks/top-priority")) {
            mvc.perform(
                    get(url).session(adminSession)
                            .param(
                                    "userIds", owner.id()
                                            .toString()
                            )
            )
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result[0].owner.id").value(taskOwner.id()))
                    .andExpect(jsonPath("$.result[0].currentUserRole").value("viewer"))
                    .andExpect(jsonPath("$.result[0].memberCount").value(memberCount));
        }

        members.delete(task.id(), admin.id());
        mvc.perform(get("/admin/tasks").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result[0].owner.username").value(taskOwner.username()))
                .andExpect(jsonPath("$.result[0]", org.hamcrest.Matchers.hasKey("currentUserRole")))
                .andExpect(jsonPath("$.result[0].currentUserRole").value(nullValue()))
                .andExpect(jsonPath("$.result[0].memberCount").value(memberCount - 1));
    }

    // Проверяет поиск подстроки только среди своих и доступных совместных задач
    @ParameterizedTest
    @EnumSource(
            value = TaskMemberRole.class,
            names = {"editor", "viewer"}
    )
    void searchesOnlyAccessibleTasks(
            TaskMemberRole role
    ) throws Exception {
        TaskDto own = createTask(owner, "Подготовить отчёт", 5, null);
        TaskDto shared = createTask(otherOwner, "Проверить отчёт", 5, null);
        createTask(otherOwner, "Закрытый отчёт", 5, null);
        members.add(shared.id(), owner.id(), role);

        mvc.perform(
                get("/tasks/search").param("name", "ЧЁТ")
                        .session(session(owner))
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(
                        jsonPath("$[*].id").value(
                                hasItems(
                                        own.id()
                                                .intValue(),
                                        shared.id()
                                                .intValue()
                                )
                        )
                );
    }

    // Проверяет поиск «ест» в названии «тест 1» с учётом доступа пользователя и
    // администратора
    @ParameterizedTest
    @ValueSource(strings = {"ест", "ЕСТ"})
    void findsSubstringInsideTaskName(
            String query
    ) throws Exception {
        TaskDto own = createTask(owner, "тест 1", 5, null);
        TaskDto shared = createTask(otherOwner, "ТЕСТ 2", 5, null);
        TaskDto hidden = createTask(otherOwner, "тест 3", 5, null);
        createTask(owner, "Другая задача", 5, null);
        members.add(shared.id(), owner.id(), TaskMemberRole.viewer);

        mvc.perform(
                get("/tasks/search").param("name", query)
                        .session(session(owner))
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(
                        jsonPath(
                                "$[*].id", hasItems(
                                        own.id()
                                                .intValue(),
                                        shared.id()
                                                .intValue()
                                )
                        )
                )
                .andExpect(jsonPath("$[*].name", hasItems("тест 1", "ТЕСТ 2")));
        mvc.perform(
                get("/admin/tasks").param("query", query)
                        .session(adminSession)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(3))
                .andExpect(
                        jsonPath(
                                "$.result[*].id", hasItems(
                                        own.id()
                                                .intValue(),
                                        shared.id()
                                                .intValue(),
                                        hidden.id()
                                                .intValue()
                                )
                        )
                );
        mvc.perform(
                get("/admin/tasks").param("query", query)
                        .param(
                                "userIds", owner.id()
                                        .toString()
                        )
                        .session(adminSession)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(2))
                .andExpect(
                        jsonPath(
                                "$.result[*].id", hasItems(
                                        own.id()
                                                .intValue(),
                                        shared.id()
                                                .intValue()
                                )
                        )
                );
    }

    // Проверяет отказ для пустого поискового запроса в обычном контроллере задач
    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void rejectsBlankTaskSearch(
            String query
    ) throws Exception {
        mvc.perform(
                get("/tasks/search").param("name", query)
                        .session(session(owner))
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    // Проверяет создание задачи выбранному владельцу, чтение, изменение и повторное
    // удаление
    @Test
    void adminCanManageAnotherUsersTask() throws Exception {
        var response = mvc.perform(
                post("/admin/tasks").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                                        {"ownerUserId":%d,"name":"Новая задача","description":"Текст",
                                         "priority":5,"deadline":"2026-12-10T12:00:00Z","estimatedDurationMinutes":90}
                                        """
                                        .formatted(owner.id())
                        )
        )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Новая задача"))
                .andExpect(jsonPath("$.status").value("planned"))
                .andExpect(jsonPath("$.estimatedDurationMinutes").value(90))
                .andExpect(jsonPath("$.members.length()").value(1))
                .andExpect(jsonPath("$.members[0].userId").value(owner.id()))
                .andExpect(jsonPath("$.members[0].role").value("owner"))
                .andReturn()
                .getResponse();
        long id = mapper.readTree(response.getContentAsString())
                .path("id")
                .asLong();
        assertEquals(
                owner.id(), tasks.findById(id)
                        .orElseThrow()
                        .createdByUserId()
        );

        mvc.perform(get("/admin/tasks/{id}", id).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estimatedDurationMinutes").value(90))
                .andExpect(jsonPath("$.description").value("Текст"))
                .andExpect(jsonPath("$.members[0].username").value(owner.username()));
        mvc.perform(get("/tasks/{id}", id).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.estimatedDurationMinutes").value(90));
        mvc.perform(
                get("/admin/tasks").param(
                        "userIds", owner.id()
                                .toString()
                )
                        .session(adminSession)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result[0].estimatedDurationMinutes").value(90));
        mvc.perform(get("/tasks").session(session(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].estimatedDurationMinutes").value(90));
        mvc.perform(get("/tasks").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        mvc.perform(
                put("/admin/tasks/{id}", id).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Изменённая задача","description":"Новое описание",
                                 "priority":8,"status":"started","deadline":null,
                                 "estimatedDurationMinutes":120}
                                """)
        )
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        TaskDto saved = tasks.findById(id)
                .orElseThrow();
        assertEquals("Изменённая задача", saved.name());
        assertEquals(TaskStatus.started, saved.status());
        assertEquals("Новое описание", saved.description());
        assertEquals(8, saved.priority());
        assertNull(saved.deadline());
        assertEquals(120, saved.estimatedDurationMinutes());

        mvc.perform(
                put("/admin/tasks/{id}", id).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"name\":\"Очищенная задача\",\"priority\":0,\"status\":\"planned\"}"
                        )
        )
                .andExpect(status().isNoContent());
        TaskDto cleared = tasks.findById(id)
                .orElseThrow();
        assertEquals("Очищенная задача", cleared.name());
        assertEquals("", cleared.description());
        assertEquals(0, cleared.priority());
        assertEquals(TaskStatus.planned, cleared.status());
        assertNull(cleared.deadline());
        assertNull(cleared.estimatedDurationMinutes());
        assertEquals(saved.createdByUserId(), cleared.createdByUserId());
        assertEquals(saved.createdAt(), cleared.createdAt());

        mvc.perform(delete("/admin/tasks/{id}", id).session(adminSession))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/admin/tasks/{id}", id).session(adminSession))
                .andExpect(status().isNoContent());
        assertTrue(
                tasks.findById(id)
                        .isEmpty()
        );
        assertTrue(
                members.findAll(id)
                        .isEmpty()
        );
    }

    // Проверяет доступ администратора через обычные ручки и личную выдачу списка
    @Test
    void adminCanManageTasksThroughRegularEndpoints() throws Exception {
        TaskDto task = createTask(owner, "Other user's task", 5, null);
        mvc.perform(get("/tasks").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        mvc.perform(get("/tasks/{id}", task.id()).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(task.id()))
                .andExpect(jsonPath("$.members[0].userId").value(owner.id()));
        mvc.perform(get("/tasks/{id}/members", task.id()).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].userId").value(owner.id()));
        mvc.perform(
                put("/tasks/{id}", task.id()).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"name\":\"Changed by admin\",\"priority\":5,\"status\":\"planned\"}"
                        )
        )
                .andExpect(status().isNoContent());
        assertEquals(
                "Changed by admin", tasks.findById(task.id())
                        .orElseThrow()
                        .name()
        );
        assertEquals(
                List.of(owner.id()), members.findAll(task.id())
                        .stream()
                        .map(member -> member.userId())
                        .toList()
        );
        mvc.perform(delete("/tasks/{id}", task.id()).session(adminSession))
                .andExpect(status().isNoContent());
        assertTrue(
                tasks.findById(task.id())
                        .isEmpty()
        );
    }

    // Проверяет полную замену и очистку полей с сохранением связей и прав
    // участников
    @ParameterizedTest
    @EnumSource(TaskMemberRole.class)
    void replacesTaskFieldsAndPreservesRelations(
            TaskMemberRole role
    ) throws Exception {
        TaskDto task = createTask(owner, "Old task", 3, "2026-12-11T12:00:00Z");
        TaskDto dependency = createTask(owner, "Dependency", 5, null);
        var tag = tags.create("Tag", owner.id())
                .orElseThrow();
        tasks.addDependency(task.id(), dependency.id());
        tasks.addTag(task.id(), tag.id());
        UserDto actor = role == TaskMemberRole.owner ? owner : otherOwner;
        if (role != TaskMemberRole.owner) {
            members.add(task.id(), actor.id(), role);
        }
        TaskDto before = tasks.findById(task.id())
                .orElseThrow();
        var membersBefore = members.findAll(task.id());
        var request = put("/tasks/{id}", task.id()).session(session(actor))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name":"New task","description":"New description","priority":10,
                         "status":"started","deadline":"2026-12-15T12:00:00Z",
                         "estimatedDurationMinutes":90}
                        """);

        if (role == TaskMemberRole.viewer) {
            mvc.perform(request)
                    .andExpect(status().isForbidden());
            assertEquals(
                    before, tasks.findById(task.id())
                            .orElseThrow()
            );
            assertEquals(membersBefore, members.findAll(task.id()));
            return;
        }

        mvc.perform(request)
                .andExpect(status().isNoContent());
        TaskDto replaced = tasks.findById(task.id())
                .orElseThrow();
        assertEquals("New task", replaced.name());
        assertEquals("New description", replaced.description());
        assertEquals(10, replaced.priority());
        assertEquals(TaskStatus.started, replaced.status());
        assertEquals(
                OffsetDateTime.parse("2026-12-15T12:00:00Z")
                        .toInstant(),
                replaced.deadline()
                        .toInstant()
        );
        assertEquals(90, replaced.estimatedDurationMinutes());

        mvc.perform(
                put("/tasks/{id}", task.id()).session(session(actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Cleared\",\"priority\":0,\"status\":\"planned\"}")
        )
                .andExpect(status().isNoContent());
        TaskDto cleared = tasks.findById(task.id())
                .orElseThrow();
        assertEquals("Cleared", cleared.name());
        assertEquals(0, cleared.priority());
        assertEquals(TaskStatus.planned, cleared.status());
        assertEquals("", cleared.description());
        assertNull(cleared.deadline());
        assertNull(cleared.estimatedDurationMinutes());
        assertEquals(before.createdByUserId(), cleared.createdByUserId());
        assertEquals(before.createdAt(), cleared.createdAt());
        assertEquals(before.dependencies(), cleared.dependencies());
        assertEquals(before.tags(), cleared.tags());
        assertEquals(membersBefore, members.findAll(task.id()));
    }

    // Проверяет права доступа и валидацию списка задач в рекомендациях
    @Test
    void selectedRecommendationsRespectAccessAndValidateIds() throws Exception {
        TaskDto ownTask = createTask(owner, "Own", 2, null);
        TaskDto shared = createTask(otherOwner, "Shared", 9, null);
        TaskDto hidden = createTask(otherOwner, "Hidden", 10, null);
        members.add(shared.id(), owner.id(), TaskMemberRole.viewer);
        MockHttpSession userSession = session(owner);

        mvc.perform(
                get("/tasks/recommended").session(userSession)
                        .param(
                                "taskIds", ownTask.id()
                                        .toString(),
                                shared.id()
                                        .toString(),
                                hidden.id()
                                        .toString(),
                                "999999999", shared.id()
                                        .toString()
                        )
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(shared.id()))
                .andExpect(jsonPath("$[1].id").value(ownTask.id()));

        for (String ids : List.of("0", "-1", "abc")) {
            mvc.perform(
                    get("/tasks/recommended").session(userSession)
                            .param("taskIds", ids)
            )
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        }
    }

    // Проверяет выдачу без дублей, все роли участия пользователя и три сортировки
    @Test
    void listsFiltersAndSortsTasks() throws Exception {
        TaskDto first = createTask(owner, "Alpha", 2, "2026-12-10T12:00:00Z");
        TaskDto second = createTask(owner, "Beta", 9, "2026-12-11T12:00:00Z");
        TaskDto shared = createTask(otherOwner, "Gamma", 5, null);
        createTask(admin, "Не входит в выборку участников", 1, null);
        members.add(shared.id(), owner.id(), TaskMemberRole.viewer);
        members.add(second.id(), otherOwner.id(), TaskMemberRole.editor);

        mvc.perform(get("/admin/tasks").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(4))
                .andExpect(jsonPath("$").value(org.hamcrest.Matchers.hasKey("executionTimeMs")))
                .andExpect(jsonPath("$.executionTimeMs").value(nullValue()));
        for (String algorithm : List.of("MERGE", "QUICK", "INSERTION")) {
            mvc.perform(
                    get("/admin/tasks").session(adminSession)
                            .param(
                                    "userIds", owner.id()
                                            .toString()
                            )
                            .param("sortBy", "PRIORITY")
                            .param("direction", "DESC")
                            .param("algorithm", algorithm)
            )
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.length()").value(3))
                    .andExpect(jsonPath("$.result[0].id").value(second.id()))
                    .andExpect(jsonPath("$.result[1].id").value(shared.id()))
                    .andExpect(jsonPath("$.result[2].id").value(first.id()))
                    .andExpect(jsonPath("$.executionTimeMs").isNumber())
                    .andExpect(
                            jsonPath("$.executionTimeMs")
                                    .value(org.hamcrest.Matchers.greaterThanOrEqualTo(0.0))
                    );
        }
        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param(
                                "userIds", otherOwner.id()
                                        .toString()
                        )
                        .param("sortBy", "NAME")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(2))
                .andExpect(jsonPath("$.result[0].id").value(second.id()))
                .andExpect(jsonPath("$.result[1].id").value(shared.id()));
        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("status", "planned")
                        .param("priority", "9")
                        .param("deadlineFrom", "2026-12-11T12:00:00Z")
                        .param("deadlineTo", "2026-12-11T12:00:00Z")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(1))
                .andExpect(jsonPath("$.result[0].id").value(second.id()));
        for (String query : List.of(
                "userIds=" + owner.id() + "," + otherOwner.id() + "," + owner.id(),
                "userIds=" + owner.id() + "&userIds=" + otherOwner.id()
        )) {
            mvc.perform(get("/admin/tasks?" + query).session(adminSession))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.length()").value(3))
                    .andExpect(jsonPath("$.result[0].id").value(first.id()))
                    .andExpect(jsonPath("$.result[1].id").value(second.id()))
                    .andExpect(jsonPath("$.result[2].id").value(shared.id()));
        }
        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("userIds", "")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(4));
        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("status", "started")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").isEmpty());
        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("userIds", "999999999")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").isEmpty());
    }

    // Проверяет поиск подстроки во всех задачах и среди задач участника с любой
    // ролью
    @ParameterizedTest
    @EnumSource(
            value = TaskMemberRole.class,
            names = {"editor", "viewer"}
    )
    void searchesAdminTasksByNameAndParticipant(
            TaskMemberRole role
    ) throws Exception {
        TaskDto own = createTask(owner, "Подготовить отчёт", 5, null);
        TaskDto shared = createTask(otherOwner, "ОТЧЁТ по практике", 7, null);
        TaskDto foreign = createTask(otherOwner, "Проверить отчёт", 9, null);
        createTask(owner, "Другая задача", 10, null);
        members.add(shared.id(), owner.id(), role);

        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("query", "отчёт")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(3))
                .andExpect(
                        jsonPath(
                                "$.result[*].id", hasItems(
                                        own.id()
                                                .intValue(),
                                        shared.id()
                                                .intValue(),
                                        foreign.id()
                                                .intValue()
                                )
                        )
                );
        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("query", "отчёт")
                        .param(
                                "userIds", owner.id()
                                        .toString()
                        )
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(2))
                .andExpect(
                        jsonPath(
                                "$.result[*].id", hasItems(
                                        own.id()
                                                .intValue(),
                                        shared.id()
                                                .intValue()
                                )
                        )
                );
        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("query", "не найдено")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").isEmpty());
        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("query", "отчёт")
                        .param("userIds", "999999999")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").isEmpty());
    }

    // Проверяет совместную работу поиска, фильтров и выбранного алгоритма
    // сортировки
    @ParameterizedTest
    @ValueSource(strings = {"MERGE", "QUICK", "INSERTION"})
    void searchesFiltersAndSortsAdminTasks(
            String algorithm
    ) throws Exception {
        TaskDto first = createTask(owner, "Отчёт первый", 5, "2026-12-10T12:00:00Z");
        TaskDto second = createTask(owner, "Второй ОТЧЁТ", 9, "2026-12-11T12:00:00Z");
        createTask(owner, "Отчёт без срока", 10, null);
        createTask(owner, "Другой документ", 10, "2026-12-10T12:00:00Z");

        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("query", "отчёт")
                        .param("status", "planned")
                        .param("deadlineFrom", "2026-12-10T12:00:00Z")
                        .param("deadlineTo", "2026-12-11T12:00:00Z")
                        .param("sortBy", "PRIORITY")
                        .param("direction", "DESC")
                        .param("algorithm", algorithm)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(2))
                .andExpect(jsonPath("$.result[0].id").value(second.id()))
                .andExpect(jsonPath("$.result[1].id").value(first.id()));
    }

    // Проверяет отсутствие поиска при пустом или пробельном необязательном query
    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void ignoresBlankAdminSearch(
            String query
    ) throws Exception {
        TaskDto task = createTask(owner, "Любая задача", 5, null);

        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param("query", query)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(1))
                .andExpect(jsonPath("$.result[0].id").value(task.id()));
    }

    // Проверяет Top N по своим задачам и задачам выбранного участника
    @ParameterizedTest
    @ValueSource(strings = {"BST", "QUICK", "MERGE", "INSERTION"})
    void adminCanSelectTopNAlgorithmAndParticipant(
            String algorithm
    ) throws Exception {
        TaskDto first = createTask(owner, "First", 10, "2026-12-10T12:00:00Z");
        TaskDto second = createTask(otherOwner, "Second", 10, null);
        TaskDto ownTask = createTask(admin, "Own", 5, null);
        members.add(first.id(), admin.id(), TaskMemberRole.viewer);

        mvc.perform(
                get("/admin/tasks/top-priority").session(adminSession)
                        .param("n", "2")
                        .param("algorithm", algorithm)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executionTimeMs").isNumber())
                .andExpect(
                        jsonPath("$.executionTimeMs")
                                .value(org.hamcrest.Matchers.greaterThanOrEqualTo(0.0))
                )
                .andExpect(jsonPath("$.result.length()").value(2))
                .andExpect(jsonPath("$.result[0].id").value(first.id()))
                .andExpect(jsonPath("$.result[1].id").value(ownTask.id()));

        mvc.perform(
                get("/admin/tasks/top-priority").session(adminSession)
                        .param(
                                "userId", admin.id()
                                        .toString()
                        )
                        .param("algorithm", algorithm)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(2))
                .andExpect(jsonPath("$.result[0].id").value(first.id()))
                .andExpect(jsonPath("$.result[1].id").value(ownTask.id()));

        mvc.perform(
                get("/admin/tasks/top-priority").session(adminSession)
                        .param(
                                "userId", otherOwner.id()
                                        .toString()
                        )
                        .param("algorithm", algorithm)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(1))
                .andExpect(jsonPath("$.result[0].id").value(second.id()));
    }

    // Проверяет настройку алгоритмов пользователей и отдельный выбор администратора
    @ParameterizedTest
    @ValueSource(strings = {"MERGE", "QUICK", "INSERTION"})
    void adminCanSortOwnTasks(
            String algorithm
    ) throws Exception {
        mvc.perform(get("/admin/settings/algorithms").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sortAlgorithm").value("MERGE"))
                .andExpect(jsonPath("$.topNAlgorithm").value("BST"));
        mvc.perform(
                put("/admin/settings/algorithms").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"sortAlgorithm\":\"" + algorithm + "\",\"topNAlgorithm\":\""
                                        + algorithm + "\"}"
                        )
        )
                .andExpect(status().isNoContent());
        mvc.perform(get("/admin/settings/algorithms").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sortAlgorithm").value(algorithm))
                .andExpect(jsonPath("$.topNAlgorithm").value(algorithm));

        TaskDto ownTask = createTask(admin, "Own", 2, null);
        TaskDto shared = createTask(owner, "Shared", 9, null);
        createTask(otherOwner, "Other", 10, null);
        members.add(shared.id(), admin.id(), TaskMemberRole.editor);

        MockHttpSession userSession = session(owner);
        mvc.perform(
                get("/tasks").session(userSession)
                        .param("sortBy", "PRIORITY")
                        .param("direction", "DESC")
                        .param("algorithm", "ignored")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(shared.id()));
        verify(taskSorter).sort(
                anyList(), eq(SortAlgorithm.valueOf(algorithm)), eq(TaskSortField.PRIORITY),
                eq(SortDirection.DESC)
        );
        mvc.perform(
                get("/tasks/top-priority").session(userSession)
                        .param("algorithm", "ignored")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(shared.id()));
        verify(taskSorter, times(2)).sort(
                anyList(), eq(SortAlgorithm.valueOf(algorithm)), any(java.util.Comparator.class)
        );

        mvc.perform(
                put("/admin/settings/algorithms").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sortAlgorithm\":\"MERGE\",\"topNAlgorithm\":\"BST\"}")
        )
                .andExpect(status().isNoContent());

        mvc.perform(
                get("/admin/tasks").session(adminSession)
                        .param(
                                "userIds", admin.id()
                                        .toString()
                        )
                        .param("sortBy", "PRIORITY")
                        .param("direction", "DESC")
                        .param("algorithm", algorithm)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(2))
                .andExpect(jsonPath("$.result[0].id").value(shared.id()))
                .andExpect(jsonPath("$.result[1].id").value(ownTask.id()));
        verify(taskSorter, times(2)).sort(
                anyList(), eq(SortAlgorithm.valueOf(algorithm)), eq(TaskSortField.PRIORITY),
                eq(SortDirection.DESC)
        );
    }

    // Проверяет пустой Top N без задач и при отсутствии выбранного пользователя
    @Test
    void returnsEmptyTopN() throws Exception {
        mvc.perform(get("/admin/tasks/top-priority").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executionTimeMs").isNumber())
                .andExpect(jsonPath("$.result").isEmpty());

        createTask(owner, "Task", 5, null);
        mvc.perform(
                get("/admin/tasks/top-priority").session(adminSession)
                        .param("userId", "999999999")
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").isEmpty());
    }

    // Проверяет валидацию размера Top N, участника и алгоритма
    @Test
    void rejectsInvalidTopNParameters() throws Exception {
        for (String query : List
                .of("n=0", "n=-1", "n=abc", "userId=0", "userId=bad", "algorithm=UNKNOWN")) {
            mvc.perform(get("/admin/tasks/top-priority?" + query).session(adminSession))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        }
    }

    // Проверяет пустую выдачу при отсутствии задач
    @Test
    void returnsEmptyTaskList() throws Exception {
        mvc.perform(get("/admin/tasks").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(org.hamcrest.Matchers.hasKey("executionTimeMs")))
                .andExpect(jsonPath("$.executionTimeMs").value(nullValue()))
                .andExpect(jsonPath("$.result").isEmpty());
    }

    // Проверяет запрет завершения до выполнения зависимости даже для администратора
    @ParameterizedTest
    @ValueSource(strings = {"/admin/tasks", "/tasks"})
    void requiresCompletedDependencies(
            String path
    ) throws Exception {
        TaskDto dependency = createTask(otherOwner, "Dependency", 5, null);
        TaskDto task = createTask(owner, "Task", 5, null);
        tasks.addDependency(task.id(), dependency.id());

        mvc.perform(
                put(path + "/{id}", task.id()).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Task\",\"priority\":5,\"status\":\"completed\"}")
        )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("TASK_COMPLETION_BLOCKED"));
        assertEquals(
                TaskStatus.planned, tasks.findById(task.id())
                        .orElseThrow()
                        .status()
        );
        mvc.perform(get(path + "/{id}", task.id()).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dependencies[0].id").value(dependency.id()));

        for (Long id : List.of(dependency.id(), task.id())) {
            mvc.perform(
                    put(path + "/{id}", id).session(adminSession)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Task\",\"priority\":5,\"status\":\"completed\"}")
            )
                    .andExpect(status().isNoContent());
            assertEquals(
                    TaskStatus.completed, tasks.findById(id)
                            .orElseThrow()
                            .status()
            );
        }
    }

    // Проверяет управление чужими зависимостями админом и запрет циклов
    @Test
    void adminCanManageDependenciesWithoutMembership() throws Exception {
        TaskDto task = createTask(owner, "Task", 5, null);
        TaskDto dependency = createTask(otherOwner, "Dependency", 5, null);

        mvc.perform(
                post("/tasks/{id}/dependencies/{dependencyId}", task.id(), dependency.id())
                        .session(adminSession)
        )
                .andExpect(status().isNoContent());
        assertTrue(tasks.dependencyExists(task.id(), dependency.id()));

        mvc.perform(
                post("/tasks/{id}/dependencies/{dependencyId}", task.id(), dependency.id())
                        .session(adminSession)
        )
                .andExpect(status().isConflict());
        mvc.perform(
                post("/tasks/{id}/dependencies/{dependencyId}", dependency.id(), task.id())
                        .session(adminSession)
        )
                .andExpect(status().isConflict());
        assertFalse(tasks.dependencyExists(dependency.id(), task.id()));
        mvc.perform(
                post("/tasks/{id}/dependencies/{dependencyId}", task.id(), task.id())
                        .session(adminSession)
        )
                .andExpect(status().isBadRequest());
        mvc.perform(post("/tasks/{id}/dependencies/999999999", task.id()).session(adminSession))
                .andExpect(status().isNotFound());

        mvc.perform(
                delete("/tasks/{id}/dependencies/{dependencyId}", task.id(), dependency.id())
                        .session(adminSession)
        )
                .andExpect(status().isNoContent());
        assertFalse(tasks.dependencyExists(task.id(), dependency.id()));
        mvc.perform(
                delete("/tasks/{id}/dependencies/{dependencyId}", task.id(), dependency.id())
                        .session(adminSession)
        )
                .andExpect(status().isNoContent());
        mvc.perform(
                post("/tasks/999999999/dependencies/{dependencyId}", dependency.id())
                        .session(adminSession)
        )
                .andExpect(status().isNotFound());
    }

    // Проверяет добавление и повторное удаление тега админом у чужой задачи
    @Test
    void adminCanManageTagsWithoutMembership() throws Exception {
        TaskDto task = createTask(owner, "Task", 5, null);
        Long tagId = tags.findAll(admin.id())
                .getFirst()
                .id();

        mvc.perform(post("/tasks/{id}/tags/{tagId}", task.id(), tagId).session(adminSession))
                .andExpect(status().isNoContent());
        assertTrue(tasks.taskTagExists(task.id(), tagId));

        mvc.perform(post("/tasks/{id}/tags/{tagId}", task.id(), tagId).session(adminSession))
                .andExpect(status().isConflict());

        mvc.perform(delete("/tasks/{id}/tags/{tagId}", task.id(), tagId).session(adminSession))
                .andExpect(status().isNoContent());
        assertFalse(tasks.taskTagExists(task.id(), tagId));
        mvc.perform(delete("/tasks/{id}/tags/{tagId}", task.id(), tagId).session(adminSession))
                .andExpect(status().isNoContent());
        assertTrue(
                tags.findById(tagId)
                        .isPresent()
        );
        mvc.perform(delete("/tasks/{id}/tags/999999999", task.id()).session(adminSession))
                .andExpect(status().isNoContent());
    }

    // Проверяет, что админ получает одноимённые общие и личные теги с владельцами
    @Test
    void adminSeesIdenticallyNamedTagsWithOwners() throws Exception {
        dsl.insertInto(TAGS)
                .columns(TAGS.NAME, TAGS.OWNER_USER_ID)
                .values("Работа", owner.id())
                .values("Работа", otherOwner.id())
                .execute();

        mvc.perform(get("/admin/tags").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == 'Работа')]").value(hasSize(3)))
                .andExpect(
                        jsonPath("$[?(@.name == 'Работа')].ownerUsername")
                                .value(hasItems(owner.username(), otherOwner.username()))
                )
                .andExpect(
                        jsonPath("$[?(@.name == 'Работа' && @.ownerUserId == null)]")
                                .value(hasSize(1))
                )
                .andExpect(
                        jsonPath(
                                "$[?(@.name == 'Работа' && @.ownerUserId == null && @.ownerUsername == null)]"
                        ).value(hasSize(1))
                );

        for (String url : List.of("/tags", "/tags?scope=VISIBLE")) {
            mvc.perform(get(url).session(adminSession))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[?(@.name == 'Работа')]").value(hasSize(1)))
                    .andExpect(jsonPath("$[0].ownerUserId").hasJsonPath())
                    .andExpect(jsonPath("$[0].ownerUserId").value(nullValue()))
                    .andExpect(jsonPath("$[0].ownerUsername").doesNotExist());
        }
    }

    // Проверяет назначение собственного тега пользователем и админом
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void usersAndAdminsCanAssignOwnTags(
            boolean byAdmin
    ) throws Exception {
        TaskDto task = createTask(owner, "Task", 5, null);
        UserDto actor = byAdmin ? admin : owner;
        Long tagId = dsl.insertInto(TAGS)
                .set(TAGS.NAME, "Личный тег")
                .set(TAGS.OWNER_USER_ID, actor.id())
                .returning(TAGS.ID)
                .fetchSingle(TAGS.ID);

        mvc.perform(post("/tasks/{id}/tags/{tagId}", task.id(), tagId).session(session(actor)))
                .andExpect(status().isNoContent());

        assertTrue(tasks.taskTagExists(task.id(), tagId));
        mvc.perform(get("/tasks/{id}", task.id()).session(session(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tags[0].id").value(tagId))
                .andExpect(jsonPath("$.tags[0].name").value("Личный тег"))
                .andExpect(jsonPath("$.tags[0].ownerUserId").value(actor.id()))
                .andExpect(jsonPath("$.tags[0].ownerUsername").doesNotExist());
        mvc.perform(get("/tasks").session(session(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tags[0].id").value(tagId))
                .andExpect(jsonPath("$[0].tags[0].ownerUserId").value(actor.id()))
                .andExpect(jsonPath("$[0].tags[0].ownerUsername").doesNotExist());

        mvc.perform(
                get("/tags").param("scope", "VISIBLE")
                        .session(session(owner))
        )
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath(
                                "$[?(@.id == %d && @.ownerUserId == %d)]"
                                        .formatted(tagId, actor.id())
                        ).value(hasSize(1))
                );
    }

    // Проверяет назначение чужого тега только админом и снятие редактором или
    // админом
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyAdminCanAssignForeignTagsButEditorsCanRemoveThem(
            boolean byAdmin
    ) throws Exception {
        TaskDto sourceTask = createTask(owner, "Source", 5, null);
        TaskDto targetTask = createTask(owner, "Target", 5, null);
        Long tagId = dsl.insertInto(TAGS)
                .set(TAGS.NAME, "Личный тег")
                .set(TAGS.OWNER_USER_ID, owner.id())
                .returning(TAGS.ID)
                .fetchSingle(TAGS.ID);
        tasks.addTag(sourceTask.id(), tagId);
        if (!byAdmin) {
            members.add(sourceTask.id(), otherOwner.id(), TaskMemberRole.editor);
            members.add(targetTask.id(), otherOwner.id(), TaskMemberRole.editor);
        }
        MockHttpSession actorSession = byAdmin ? adminSession : session(otherOwner);

        var assignment = mvc.perform(
                post("/tasks/{id}/tags/{tagId}", targetTask.id(), tagId).session(actorSession)
        );
        if (byAdmin) {
            assignment.andExpect(status().isNoContent());
        } else {
            assignment.andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("TAG_ACCESS_DENIED"));
        }
        assertEquals(byAdmin, tasks.taskTagExists(targetTask.id(), tagId));
        assertTrue(tasks.taskTagExists(sourceTask.id(), tagId));

        mvc.perform(
                delete("/tasks/{id}/tags/{tagId}", sourceTask.id(), tagId).session(actorSession)
        )
                .andExpect(status().isNoContent());
        mvc.perform(
                delete("/tasks/{id}/tags/{tagId}", sourceTask.id(), tagId).session(actorSession)
        )
                .andExpect(status().isNoContent());
        assertFalse(tasks.taskTagExists(sourceTask.id(), tagId));
        assertTrue(
                tags.findById(tagId)
                        .isPresent()
        );
    }

    // Проверяет сохранение тега: без участия DELETE даёт 204, наблюдателю — 403
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deniesTagChangesWithoutEditorRole(
            boolean viewer
    ) throws Exception {
        TaskDto task = createTask(owner, "Task", 5, null);
        Long tagId = tags.findAll(otherOwner.id())
                .getFirst()
                .id();
        if (viewer) {
            members.add(task.id(), otherOwner.id(), TaskMemberRole.viewer);
        }
        MockHttpSession userSession = session(otherOwner);

        mvc.perform(post("/tasks/{id}/tags/{tagId}", task.id(), tagId).session(userSession))
                .andExpect(status().isForbidden());
        assertFalse(tasks.taskTagExists(task.id(), tagId));

        tasks.addTag(task.id(), tagId);
        mvc.perform(delete("/tasks/{id}/tags/{tagId}", task.id(), tagId).session(userSession))
                .andExpect(viewer ? status().isForbidden() : status().isNoContent());
        assertTrue(tasks.taskTagExists(task.id(), tagId));
    }

    // Проверяет управление соавторами админом без изменения владельца задачи
    @Test
    void adminCanManageMembersWithoutMembership() throws Exception {
        TaskDto task = createTask(owner, "Task", 5, null);
        String memberRequest = "{\"userId\":%d,\"role\":\"editor\"}".formatted(otherOwner.id());

        mvc.perform(
                post("/tasks/{id}/members", task.id()).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(memberRequest)
        )
                .andExpect(status().isCreated());
        assertEquals(
                TaskMemberRole.editor, members.findRole(task.id(), otherOwner.id())
                        .orElseThrow()
        );
        mvc.perform(
                post("/tasks/{id}/members", task.id()).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(memberRequest)
        )
                .andExpect(status().isConflict());

        mvc.perform(
                patch("/tasks/{id}/members/{userId}", task.id(), otherOwner.id())
                        .session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"viewer\"}")
        )
                .andExpect(status().isNoContent());
        assertEquals(
                TaskMemberRole.viewer, members.findRole(task.id(), otherOwner.id())
                        .orElseThrow()
        );

        mvc.perform(
                patch("/tasks/{id}/members/{userId}", task.id(), owner.id()).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"viewer\"}")
        )
                .andExpect(status().isBadRequest());
        mvc.perform(
                delete("/tasks/{id}/members/{userId}", task.id(), owner.id()).session(adminSession)
        )
                .andExpect(status().isBadRequest());
        assertEquals(
                TaskMemberRole.owner, members.findRole(task.id(), owner.id())
                        .orElseThrow()
        );

        mvc.perform(
                delete("/tasks/{id}/members/{userId}", task.id(), otherOwner.id())
                        .session(adminSession)
        )
                .andExpect(status().isNoContent());
        assertTrue(
                members.findRole(task.id(), otherOwner.id())
                        .isEmpty()
        );
        mvc.perform(
                delete("/tasks/{id}/members/{userId}", task.id(), otherOwner.id())
                        .session(adminSession)
        )
                .andExpect(status().isNoContent());
        mvc.perform(
                post("/tasks/{id}/members", task.id()).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":999999999,\"role\":\"editor\"}")
        )
                .andExpect(status().isNotFound());
        mvc.perform(
                post("/tasks/999999999/members").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(memberRequest)
        )
                .andExpect(status().isNotFound());
    }

    // Проверяет, что редактор и наблюдатель по-прежнему не управляют соавторами
    @ParameterizedTest
    @ValueSource(strings = {"editor", "viewer"})
    void ordinaryParticipantCannotManageMembers(
            String role
    ) throws Exception {
        TaskDto task = createTask(owner, "Task", 5, null);
        TaskMemberRole memberRole = TaskMemberRole.valueOf(role);
        members.add(task.id(), otherOwner.id(), memberRole);
        MockHttpSession userSession = session(otherOwner);

        mvc.perform(
                post("/tasks/{id}/members", task.id()).session(userSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":%d,\"role\":\"editor\"}".formatted(otherOwner.id()))
        )
                .andExpect(status().isForbidden());
        mvc.perform(
                patch("/tasks/{id}/members/{userId}", task.id(), otherOwner.id())
                        .session(userSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"viewer\"}")
        )
                .andExpect(status().isForbidden());
        mvc.perform(
                delete("/tasks/{id}/members/{userId}", task.id(), otherOwner.id())
                        .session(userSession)
        )
                .andExpect(status().isForbidden());
        mvc.perform(delete("/tasks/{id}", task.id()).session(userSession))
                .andExpect(status().isForbidden());
        assertEquals(
                memberRole, members.findRole(task.id(), otherOwner.id())
                        .orElseThrow()
        );
    }

    // Проверяет перенос зависимостей при удалении промежуточной задачи
    @Test
    void reconnectsDependenciesAfterDeletion() throws Exception {
        TaskDto a = createTask(owner, "A", 5, null);
        TaskDto b = createTask(owner, "B", 5, null);
        TaskDto c = createTask(otherOwner, "C", 5, null);
        TaskDto d = createTask(owner, "D", 5, null);
        tasks.addDependency(c.id(), a.id());
        tasks.addDependency(c.id(), b.id());
        tasks.addDependency(d.id(), c.id());

        mvc.perform(delete("/admin/tasks/{id}", c.id()).session(adminSession))
                .andExpect(status().isNoContent());

        assertTrue(
                tasks.findById(c.id())
                        .isEmpty()
        );
        assertEquals(
                List.of(a.id(), b.id()), tasks.findDependencyIds(d.id())
                        .stream()
                        .sorted()
                        .toList()
        );
        assertTrue(
                tasks.findById(a.id())
                        .isPresent()
        );
        assertTrue(
                tasks.findById(b.id())
                        .isPresent()
        );
    }

    // Проверяет запрет всех административных ручек без входа и для обычного
    // пользователя
    @Test
    void restrictsTaskEndpointsToAdmins() throws Exception {
        MockHttpSession userSession = session(owner);
        for (MockHttpServletRequestBuilder request : List.of(
                get("/admin/tasks"), get("/admin/tasks/top-priority"), get("/admin/tasks/1"),
                post("/admin/tasks"), put("/admin/tasks/1"), delete("/admin/tasks/1"),
                get("/admin/tags"), get("/admin/settings/algorithms"),
                put("/admin/settings/algorithms")
        )) {
            mvc.perform(request)
                    .andExpect(status().isUnauthorized());
            mvc.perform(request.session(userSession))
                    .andExpect(status().isForbidden());
        }
    }

    // Проверяет выбор своих и чужих видимых тегов без доступа к закрытым задачам
    @ParameterizedTest
    @EnumSource(
            value = TaskMemberRole.class,
            names = {"editor", "viewer"}
    )
    void filtersAccessibleTasksByForeignTag(
            TaskMemberRole role
    ) throws Exception {
        TaskDto own = createTask(owner, "Own", 3, null);
        createTask(owner, "Without tag", 5, null);
        TaskDto shared = createTask(otherOwner, "Shared", 5, null);
        TaskDto hidden = createTask(otherOwner, "Hidden", 5, null);
        members.add(shared.id(), owner.id(), role);
        Long ownTagId = tags.create("Курсовая", owner.id())
                .orElseThrow()
                .id();
        Long tagId = tags.create("Курсовая", otherOwner.id())
                .orElseThrow()
                .id();
        tasks.addTag(own.id(), ownTagId);
        tasks.addTag(shared.id(), tagId);
        tasks.addTag(hidden.id(), tagId);

        mvc.perform(
                get("/tasks").param("tagIds", tagId.toString())
                        .session(session(owner))
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(shared.id()));

        mvc.perform(
                get("/tasks").param("tagIds", ownTagId + "," + tagId)
                        .param("sortBy", "NAME")
                        .param("direction", "DESC")
                        .session(session(owner))
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(shared.id()))
                .andExpect(jsonPath("$[1].id").value(own.id()));
        mvc.perform(
                get("/tasks").param("tagIds", ownTagId.toString(), tagId.toString())
                        .param("priority", "3")
                        .param("status", "planned")
                        .session(session(owner))
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(own.id()));
        mvc.perform(
                get("/tasks").param("tagIds", "999999999")
                        .session(session(owner))
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        members.delete(shared.id(), owner.id());
        mvc.perform(
                get("/tasks").param("tagIds", tagId.toString())
                        .session(session(owner))
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    // Проверяет фильтрацию всех задач админом, выбор участника и сортировку
    // результата
    @Test
    void adminFiltersAllTasksByTag() throws Exception {
        TaskDto first = createTask(owner, "A", 5, null);
        TaskDto second = createTask(otherOwner, "B", 5, null);
        createTask(owner, "Without tag", 5, null);
        Long tagId = tags.create("Личный тег", owner.id())
                .orElseThrow()
                .id();
        tasks.addTag(first.id(), tagId);
        tasks.addTag(second.id(), tagId);

        mvc.perform(
                get("/admin/tasks").param("tagIds", tagId.toString())
                        .param("sortBy", "NAME")
                        .param("direction", "DESC")
                        .param("algorithm", "QUICK")
                        .session(adminSession)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(2))
                .andExpect(jsonPath("$.result[0].id").value(second.id()))
                .andExpect(jsonPath("$.result[1].id").value(first.id()));
        mvc.perform(
                get("/admin/tasks").param("tagIds", tagId.toString())
                        .param(
                                "userIds", owner.id()
                                        .toString()
                        )
                        .session(adminSession)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.length()").value(1))
                .andExpect(jsonPath("$.result[0].id").value(first.id()));
        mvc.perform(
                get("/tasks").param("tagIds", tagId.toString())
                        .session(adminSession)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    // Проверяет отказ при некорректных ID тегов в обычной и административной выдаче
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "bad", "1,bad", "1,", "9223372036854775808"})
    void rejectsInvalidTagFilterIds(
            String tagIds
    ) throws Exception {
        for (String url : List.of("/tasks", "/admin/tasks")) {
            mvc.perform(
                    get(url).param("tagIds", tagIds)
                            .session(adminSession)
            )
                    .andExpect(status().isBadRequest());
        }
    }

    // Проверяет ответ 204 без изменения задачи и связей при отсутствии участия
    @Test
    void deletingWithoutMembershipDoesNotChangeTaskOrLinks() throws Exception {
        TaskDto task = createTask(otherOwner, "Task", 5, null);
        TaskDto dependency = createTask(otherOwner, "Dependency", 5, null);
        Long tagId = tags.findAll(otherOwner.id())
                .getFirst()
                .id();
        tasks.addDependency(task.id(), dependency.id());
        tasks.addTag(task.id(), tagId);
        TaskDto before = tasks.findById(task.id())
                .orElseThrow();
        var membersBefore = members.findAll(task.id());

        for (String url : List.of(
                "/tasks/" + task.id(), "/tasks/" + task.id() + "/dependencies/" + dependency.id(),
                "/tasks/" + task.id() + "/members/" + otherOwner.id(),
                "/tasks/" + task.id() + "/tags/" + tagId
        )) {
            mvc.perform(delete(url).session(session(owner)))
                    .andExpect(status().isNoContent())
                    .andExpect(content().string(""));
        }

        assertEquals(
                before, tasks.findById(task.id())
                        .orElseThrow()
        );
        assertEquals(membersBefore, members.findAll(task.id()));
    }

    // Проверяет успешный DELETE отсутствующей задачи и её связей для пользователя и
    // админа
    @ParameterizedTest
    @ValueSource(
            strings = {"/tasks/999999999", "/tasks/999999999/dependencies/999999998",
                    "/tasks/999999999/members/999999998", "/tasks/999999999/tags/999999998"}
    )
    void deletingMissingTaskOrLinksReturnsNoContent(
            String url
    ) throws Exception {
        TaskDto existing = createTask(owner, "Existing", 5, null);
        for (MockHttpSession actorSession : List.of(session(owner), adminSession)) {
            mvc.perform(delete(url).session(actorSession))
                    .andExpect(status().isNoContent())
                    .andExpect(content().string(""));
        }
        assertEquals(
                existing.id(), tasks.findById(existing.id())
                        .orElseThrow()
                        .id()
        );
    }

    // Проверяет повторный DELETE владельцем после удаления задачи и записи об
    // участии
    @Test
    void ownerCanRepeatTaskDeletion() throws Exception {
        TaskDto task = createTask(owner, "Task", 5, null);
        MockHttpSession ownerSession = session(owner);

        mvc.perform(delete("/tasks/{id}", task.id()).session(ownerSession))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/tasks/{id}", task.id()).session(ownerSession))
                .andExpect(status().isNoContent());

        assertTrue(
                tasks.findById(task.id())
                        .isEmpty()
        );
        assertTrue(
                members.findAll(task.id())
                        .isEmpty()
        );
    }

    // Проверяет отсутствие задачи и повторное удаление несуществующего ID
    @Test
    void handlesMissingTasks() throws Exception {
        mvc.perform(get("/admin/tasks/999999999").session(adminSession))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("TASK_NOT_FOUND"));
        mvc.perform(
                put("/admin/tasks/999999999").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Changed\",\"priority\":5,\"status\":\"planned\"}")
        )
                .andExpect(status().isNotFound());
        mvc.perform(delete("/admin/tasks/999999999").session(adminSession))
                .andExpect(status().isNoContent());
    }

    // Проверяет запрет создания задачи для отсутствующего владельца
    @Test
    void rejectsMissingOwner() throws Exception {
        mvc.perform(
                post("/admin/tasks").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerUserId\":999999999,\"name\":\"Task\",\"priority\":5}")
        )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("USER_NOT_FOUND"));
        assertTrue(
                tasks.findAll()
                        .isEmpty()
        );
    }

    // Проверяет обязательного владельца, название и диапазон приоритета
    @ParameterizedTest
    @ValueSource(
            strings = {"{\"name\":\"Task\",\"priority\":5}",
                    "{\"ownerUserId\":0,\"name\":\"Task\",\"priority\":5}",
                    "{\"ownerUserId\":1,\"name\":\" \",\"priority\":5}",
                    "{\"ownerUserId\":1,\"name\":\"Task\",\"priority\":11}"}
    )
    void rejectsInvalidCreation(
            String body
    ) throws Exception {
        mvc.perform(
                post("/admin/tasks").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        assertTrue(
                tasks.findAll()
                        .isEmpty()
        );
    }

    // Проверяет валидацию длительности при административном создании и изменении
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "2147483648", "\"abc\""})
    void rejectsInvalidEstimatedDuration(
            String duration
    ) throws Exception {
        TaskDto task = createTask(owner, "Task", 5, null);
        mvc.perform(
                post("/admin/tasks").session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                                        {"ownerUserId":%d,"name":"Task","priority":5,"estimatedDurationMinutes":%s}
                                        """
                                        .formatted(owner.id(), duration)
                        )
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        mvc.perform(
                put("/admin/tasks/{id}", task.id()).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"name\":\"Task\",\"priority\":5,\"status\":\"planned\",\"estimatedDurationMinutes\":%s}"
                                        .formatted(duration)
                        )
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        assertEquals(
                1, tasks.findAll()
                        .size()
        );
        assertNull(
                tasks.findById(task.id())
                        .orElseThrow()
                        .estimatedDurationMinutes()
        );
    }

    // Проверяет валидацию параметров выдачи, ID и тела изменения
    @Test
    void rejectsInvalidFiltersAndUpdate() throws Exception {
        for (String body : List.of(
                "{}", "{\"sortAlgorithm\":\"QUICK\"}", "{\"topNAlgorithm\":\"BST\"}",
                "{\"sortAlgorithm\":null,\"topNAlgorithm\":\"BST\"}",
                "{\"sortAlgorithm\":\"BST\",\"topNAlgorithm\":\"BST\"}",
                "{\"sortAlgorithm\":\"MERGE\",\"topNAlgorithm\":\"UNKNOWN\"}"
        )) {
            mvc.perform(
                    put("/admin/settings/algorithms").session(adminSession)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
            )
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/admin/settings/algorithms").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sortAlgorithm").value("MERGE"))
                .andExpect(jsonPath("$.topNAlgorithm").value("BST"));
        for (String query : List.of(
                "userIds=0", "userIds=1,-1", "userIds=1,abc", "userIds=1,", "priority=11",
                "priority=bad", "algorithm=UNKNOWN", "sortBy=UNKNOWN", "direction=UNKNOWN",
                "status=UNKNOWN", "deadlineFrom=bad",
                "deadlineFrom=2026-12-11T00:00:00Z&deadlineTo=2026-12-10T00:00:00Z"
        )) {
            mvc.perform(get("/admin/tasks?" + query).session(adminSession))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(delete("/admin/tasks/0").session(adminSession))
                .andExpect(status().isBadRequest());
        TaskDto task = createTask(owner, "Task", 5, null);
        mvc.perform(
                put("/admin/tasks/{id}", task.id()).session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Task\",\"priority\":11,\"status\":\"planned\"}")
        )
                .andExpect(status().isBadRequest());
        assertEquals(
                5, tasks.findById(task.id())
                        .orElseThrow()
                        .priority()
        );
    }

    // Проверяет импорт CSV и JSON для двух разных владельцев через админку
    @ParameterizedTest
    @ValueSource(strings = {"csv", "json"})
    void importsTasksForDifferentOwners(
            String format
    ) throws Exception {
        String content = format.equals("csv")
                ? """
                        ownerUserId,name,description,priority,deadline,estimatedDurationMinutes
                        %d,Первая,,5,,60
                        %d,Вторая,,8,,30
                        """.formatted(owner.id(), otherOwner.id())
                : """
                        [{"ownerUserId":%d,"name":"Первая","description":null,"priority":5,"deadline":null,"estimatedDurationMinutes":60},
                         {"ownerUserId":%d,"name":"Вторая","description":null,"priority":8,"deadline":null,"estimatedDurationMinutes":30}]
                        """
                        .formatted(owner.id(), otherOwner.id());

        mvc.perform(
                multipart("/admin/tasks/import").session(adminSession)
                        .file(
                                new MockMultipartFile(
                                        "file",
                                        "tasks." + format,
                                        "application/octet-stream",
                                        content.getBytes(StandardCharsets.UTF_8)
                                )
                        )
        )
                .andExpect(status().isCreated())
                .andExpect(content().string(""));

        for (UserDto user : List.of(owner, otherOwner)) {
            var imported = tasks.findAllByUserId(user.id());
            assertEquals(1, imported.size());
            var task = imported.getFirst();
            assertEquals(user.id(), task.createdByUserId());
            assertEquals(
                    user.id()
                            .equals(owner.id()) ? "Первая" : "Вторая",
                    task.name()
            );
            assertEquals(TaskStatus.planned, task.status());
            assertEquals(
                    TaskMemberRole.owner, members.findRole(task.id(), user.id())
                            .orElseThrow()
            );
        }
        assertTrue(
                tasks.findAllByUserId(admin.id())
                        .isEmpty()
        );
    }

    // Проверяет запрет административного импорта без входа и с ролью USER
    @Test
    void requiresAdminForTaskImport() throws Exception {
        mvc.perform(multipart("/admin/tasks/import"))
                .andExpect(status().isUnauthorized());
        mvc.perform(multipart("/admin/tasks/import").session(session(owner)))
                .andExpect(status().isForbidden());
        assertTrue(
                tasks.findAll()
                        .isEmpty()
        );
    }

    // Проверяет отказ от всего файла, если один из владельцев не существует
    @ParameterizedTest
    @ValueSource(strings = {"csv", "json"})
    void rejectsAdminImportWithMissingOwner(
            String format
    ) throws Exception {
        users.deleteById(otherOwner.id());
        String content = format.equals("csv")
                ? """
                        ownerUserId,name,description,priority,deadline,estimatedDurationMinutes
                        %d,A,,1,,
                        %d,B,,2,,
                        """.formatted(owner.id(), otherOwner.id())
                : """
                        [{"ownerUserId":%d,"name":"A","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null},
                         {"ownerUserId":%d,"name":"B","description":null,"priority":2,"deadline":null,"estimatedDurationMinutes":null}]
                        """
                        .formatted(owner.id(), otherOwner.id());

        mvc.perform(
                multipart("/admin/tasks/import").session(adminSession)
                        .file(
                                new MockMultipartFile(
                                        "file",
                                        "tasks." + format,
                                        "application/octet-stream",
                                        content.getBytes(StandardCharsets.UTF_8)
                                )
                        )
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("IMPORT_VALIDATION_ERROR"))
                .andExpect(
                        jsonPath("$.message").value(
                                containsString(format.equals("csv") ? "CSV, строка 3" : "JSON[1]")
                        )
                )
                .andExpect(
                        jsonPath("$.message").value(
                                containsString(
                                        "ownerUserId: пользователь " + otherOwner.id()
                                                + " не найден"
                                )
                        )
                );
        assertTrue(
                tasks.findAll()
                        .isEmpty()
        );
    }

    private TaskDto createTask(
            UserDto user,
            String name,
            int priority,
            String deadline
    ) {
        return taskService.create(
                new TaskDto(
                        null,
                        null,
                        name,
                        "",
                        priority,
                        TaskStatus.planned,
                        deadline == null ? null : OffsetDateTime.parse(deadline),
                        null,
                        null
                ), user.id()
        );
    }

    private MockHttpSession session(
            UserDto user
    ) {
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        new AuthenticatedUser(
                                user.id(),
                                user.username(),
                                user.role()
                        ), null,
                        List.of(
                                new SimpleGrantedAuthority(
                                        "ROLE_" + user.role()
                                                .name()
                                )
                        )
                )
        );
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, securityContext
        );
        return session;
    }
}
