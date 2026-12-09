package com.team.task_manager.controller.statistics;

import static com.team.task_manager.jooq.generated.Tables.USERS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.member.TaskMemberRepository;
import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import jakarta.servlet.Filter;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Transactional
class AdminStatisticsControllerTest {
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private UserRepository users;
    @Autowired
    private TaskRepository tasks;
    @Autowired
    private TaskMemberRepository members;
    @Autowired
    private DSLContext dsl;
    @Autowired
    private ObjectMapper mapper;

    private MockMvc mvc;
    private MockHttpSession adminSession;
    private UserDto owner;
    private UserDto otherUser;

    @BeforeEach
    void setUp() {
        UserDto admin = users.create("admin-" + UUID.randomUUID());
        dsl.update(USERS)
                .set(USERS.ROLE, com.team.task_manager.jooq.generated.enums.UserRole.ADMIN)
                .where(USERS.ID.eq(admin.id()))
                .execute();
        adminSession = session(
                users.findById(admin.id())
                        .orElseThrow()
        );
        owner = users.create("owner-" + UUID.randomUUID());
        otherUser = users.create("other-" + UUID.randomUUID());
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // Проверяет общую статистику без дублей совместных задач и сохранение личной
    // выдачи
    @Test
    void countsAllUsersAndTasksOnce() throws Exception {
        TaskDto shared = createTask(owner, TaskStatus.planned, 0);
        members.add(shared.id(), otherUser.id(), TaskMemberRole.viewer);
        createTask(owner, TaskStatus.started, 5);
        createTask(otherUser, TaskStatus.completed, 10);

        var response = mvc.perform(get("/admin/statistics").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users").value(3))
                .andExpect(jsonPath("$.tasks.total").value(3))
                .andExpect(jsonPath("$.tasks.planned").value(1))
                .andExpect(jsonPath("$.tasks.started").value(1))
                .andExpect(jsonPath("$.tasks.completed").value(1))
                .andReturn()
                .getResponse();
        var distribution = mapper.readTree(response.getContentAsString())
                .path("tasks")
                .path("priorityDistribution");
        assertEquals(11, distribution.size());
        for (int priority = 0; priority <= 10; priority++) {
            assertEquals(
                    priority == 0 || priority == 5 || priority == 10 ? 1 : 0,
                    distribution.path(String.valueOf(priority))
                            .asLong()
            );
        }

        mvc.perform(get("/statistics/task").session(session(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.completed").value(0));
        mvc.perform(get("/statistics/task").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    // Проверяет нулевые счётчики и все приоритеты при отсутствии задач
    @Test
    void returnsZerosWhenThereAreNoTasks() throws Exception {
        var response = mvc.perform(get("/admin/statistics").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users").value(3))
                .andExpect(jsonPath("$.tasks.total").value(0))
                .andExpect(jsonPath("$.tasks.planned").value(0))
                .andExpect(jsonPath("$.tasks.started").value(0))
                .andExpect(jsonPath("$.tasks.completed").value(0))
                .andReturn()
                .getResponse();
        var distribution = mapper.readTree(response.getContentAsString())
                .path("tasks")
                .path("priorityDistribution");
        assertEquals(11, distribution.size());
        for (int priority = 0; priority <= 10; priority++) {
            assertEquals(
                    0, distribution.path(String.valueOf(priority))
                            .asLong()
            );
        }
    }

    // Проверяет запрет общей статистики без входа и для обычного пользователя
    @Test
    void restrictsStatisticsToAdmins() throws Exception {
        mvc.perform(get("/admin/statistics"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/statistics").session(session(owner)))
                .andExpect(status().isForbidden());
    }

    private TaskDto createTask(
            UserDto user,
            TaskStatus status,
            int priority
    ) {
        TaskDto task = tasks.create(
                new TaskDto(
                        null,
                        user.id(),
                        "Task",
                        "",
                        priority,
                        status,
                        null,
                        null,
                        null
                )
        );
        members.add(task.id(), user.id(), TaskMemberRole.owner);
        return task;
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
