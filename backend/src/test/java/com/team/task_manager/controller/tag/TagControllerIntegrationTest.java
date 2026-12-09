package com.team.task_manager.controller.tag;

import static com.team.task_manager.jooq.generated.Tables.USERS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.team.task_manager.repository.tag.TagRepository;
import com.team.task_manager.repository.tag.entity.TagDto;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import jakarta.servlet.Filter;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Transactional
class TagControllerIntegrationTest {
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private UserRepository users;
    @Autowired
    private TagRepository tags;
    @Autowired
    private TaskRepository tasks;
    @Autowired
    private DSLContext dsl;
    @Autowired
    private ObjectMapper mapper;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // Проверяет создание личного тега, приватность и конфликт повторного названия
    @ParameterizedTest
    @EnumSource(UserRole.class)
    void createsPrivateTagForCurrentUser(
            UserRole role
    ) throws Exception {
        UserDto user = createUser(role);
        UserDto otherUser = users.create("tag-other-" + UUID.randomUUID(), "hash");
        MockHttpSession userSession = session(user);
        MockHttpSession otherSession = session(otherUser);

        var response = mvc.perform(
                post("/tags").session(userSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"  Работа  \"}")
        )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Работа"))
                .andExpect(jsonPath("$.ownerUserId").value(user.id()))
                .andExpect(jsonPath("$.ownerUsername").doesNotHaveJsonPath())
                .andReturn()
                .getResponse();
        long id = mapper.readTree(response.getContentAsString())
                .path("id")
                .asLong();
        assertEquals(
                user.id(), tags.findById(id)
                        .orElseThrow()
                        .ownerUserId()
        );

        mvc.perform(get("/tags").session(userSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == %d)]".formatted(id)).isNotEmpty());
        for (String url : List.of("/tags", "/tags?scope=VISIBLE")) {
            mvc.perform(get(url).session(otherSession))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[?(@.id == %d)]".formatted(id)).isEmpty());
        }

        mvc.perform(
                post("/tags").session(userSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\" работа \"}")
        )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("TAG_ALREADY_EXISTS"));
        mvc.perform(
                post("/tags").session(otherSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Работа\"}")
        )
                .andExpect(status().isCreated());
    }

    // Проверяет переименование личного тега с сохранением владельца и связей с
    // задачами
    @ParameterizedTest
    @EnumSource(UserRole.class)
    void renamesOwnTagWithoutChangingRelations(
            UserRole role
    ) throws Exception {
        UserDto user = createUser(role);
        TagDto tag = tags.create("Старое название", user.id())
                .orElseThrow();
        TaskDto task = tasks.create(
                new TaskDto(
                        null,
                        user.id(),
                        "Task",
                        "",
                        1,
                        TaskStatus.planned,
                        null,
                        null,
                        null
                )
        );
        tasks.addTag(task.id(), tag.id());

        mvc.perform(
                patch("/tags/{tagId}", tag.id()).session(session(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"  Работа  \"}")
        )
                .andExpect(status().isNoContent());

        mvc.perform(
                patch("/tags/{tagId}", tag.id()).session(session(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Работа\"}")
        )
                .andExpect(status().isNoContent());

        var saved = tags.findById(tag.id())
                .orElseThrow();
        assertEquals("Работа", saved.name());
        assertEquals(user.id(), saved.ownerUserId());
        assertEquals(
                List.of(
                        new TagDto(
                                tag.id(),
                                "Работа",
                                user.id()
                        )
                ),
                tasks.findById(task.id())
                        .orElseThrow()
                        .tags()
        );
    }

    // Проверяет удаление личного тега со всех задач без удаления задач и других
    // тегов
    @ParameterizedTest
    @EnumSource(UserRole.class)
    void deletesOwnTagAndKeepsTasks(
            UserRole role
    ) throws Exception {
        UserDto user = createUser(role);
        TagDto tag = tags.create("Удаляемый тег", user.id())
                .orElseThrow();
        TagDto retainedTag = tags.create("Оставшийся тег", user.id())
                .orElseThrow();
        List<TaskDto> linkedTasks = List.of(
                tasks.create(
                        new TaskDto(
                                null,
                                user.id(),
                                "Task 1",
                                "",
                                1,
                                TaskStatus.planned,
                                null,
                                null,
                                null
                        )
                ),
                tasks.create(
                        new TaskDto(
                                null,
                                user.id(),
                                "Task 2",
                                "",
                                1,
                                TaskStatus.planned,
                                null,
                                null,
                                null
                        )
                )
        );
        for (TaskDto task : linkedTasks) {
            tasks.addTag(task.id(), tag.id());
            tasks.addTag(task.id(), retainedTag.id());
        }

        mvc.perform(delete("/tags/{tagId}", tag.id()).session(session(user)))
                .andExpect(status().isNoContent());

        assertFalse(tags.existsById(tag.id()));
        for (TaskDto task : linkedTasks) {
            assertFalse(tasks.taskTagExists(task.id(), tag.id()));
            assertEquals(
                    List.of(retainedTag), tasks.findById(task.id())
                            .orElseThrow()
                            .tags()
            );
        }
        mvc.perform(delete("/tags/{tagId}", tag.id()).session(session(user)))
                .andExpect(status().isNoContent());
    }

    // Проверяет запрет изменения и удаления чужих и общих тегов пользователем и
    // админом
    @ParameterizedTest
    @EnumSource(UserRole.class)
    void rejectsChangingForeignAndSharedTags(
            UserRole role
    ) throws Exception {
        UserDto actor = createUser(role);
        UserDto owner = users.create("tag-owner-" + UUID.randomUUID(), "hash");
        var foreign = tags.create("Чужой тег", owner.id())
                .orElseThrow();
        var shared = tags.findAll(actor.id())
                .stream()
                .filter(tag -> tag.ownerUserId() == null)
                .findFirst()
                .orElseThrow();

        for (TagDto tag : List.of(
                foreign, new TagDto(
                        shared.id(),
                        shared.name(),
                        null
                )
        )) {
            for (MockHttpServletRequestBuilder request : List.of(
                    patch("/tags/{tagId}", tag.id()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Изменено\"}"),
                    delete("/tags/{tagId}", tag.id())
            )) {
                mvc.perform(request.session(session(actor)))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.error").value("TAG_ACCESS_DENIED"));
            }
            assertEquals(
                    tag.name(), tags.findById(tag.id())
                            .orElseThrow()
                            .name()
            );
        }
    }

    // Проверяет ответ 409 при переименовании в занятое название без учёта регистра
    @ParameterizedTest
    @ValueSource(strings = {"курсовая", "  КУРСОВАЯ  "})
    void rejectsRenamingToExistingName(
            String name
    ) throws Exception {
        UserDto user = createUser(UserRole.USER);
        TagDto tag = tags.create("Старое название", user.id())
                .orElseThrow();
        tags.create("Курсовая", user.id())
                .orElseThrow();

        mvc.perform(
                patch("/tags/{tagId}", tag.id()).session(session(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\"}".formatted(name))
        )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("TAG_ALREADY_EXISTS"));
    }

    // Проверяет некорректные ID, отсутствие тега и повторное удаление
    @ParameterizedTest
    @ValueSource(longs = {0, -1, 999999999})
    void rejectsInvalidAndMissingTagIds(
            long tagId
    ) throws Exception {
        UserDto user = createUser(UserRole.USER);
        var result = mvc.perform(
                patch("/tags/{tagId}", tagId).session(session(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Новое название\"}")
        );

        if (tagId <= 0) {
            result.andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        } else {
            result.andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("TAG_NOT_FOUND"));
        }
        var deletion = mvc.perform(delete("/tags/{tagId}", tagId).session(session(user)));
        if (tagId <= 0) {
            deletion.andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        } else {
            deletion.andExpect(status().isNoContent());
        }
    }

    // Проверяет запрет создания, переименования и удаления тега без входа
    @Test
    void rejectsAnonymousTagChanges() throws Exception {
        for (MockHttpServletRequestBuilder request : List
                .of(post("/tags"), patch("/tags/1"), delete("/tags/1"))) {
            mvc.perform(
                    request.contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Личный\"}")
            )
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
        }
    }

    private UserDto createUser(
            UserRole role
    ) {
        UserDto user = users.create("tag-user-" + UUID.randomUUID(), "hash");
        dsl.update(USERS)
                .set(
                        USERS.ROLE,
                        com.team.task_manager.jooq.generated.enums.UserRole.valueOf(role.name())
                )
                .where(USERS.ID.eq(user.id()))
                .execute();
        return users.findById(user.id())
                .orElseThrow();
    }

    private MockHttpSession session(
            UserDto user
    ) {
        var principal = new AuthenticatedUser(
                user.id(),
                user.username(),
                user.role()
        );
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(
                        new SimpleGrantedAuthority(
                                "ROLE_" + user.role()
                                        .name()
                        )
                )
        );
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(authentication);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, securityContext
        );
        return session;
    }
}
