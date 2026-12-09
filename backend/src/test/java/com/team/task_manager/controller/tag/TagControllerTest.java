package com.team.task_manager.controller.tag;

import static org.mockito.Mockito.mock;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.team.task_manager.controller.tag.entity.TagMapper;
import com.team.task_manager.controller.error.GlobalExceptionHandler;
import com.team.task_manager.controller.error.exception.tag.TagAlreadyExistsException;
import com.team.task_manager.repository.tag.entity.TagDto;
import com.team.task_manager.repository.tag.entity.TagWithOwnerDto;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import com.team.task_manager.service.tag.TagService;
import com.team.task_manager.service.tag.entity.TagScope;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class TagControllerTest {
    private final TagService service = mock(TagService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                new TagController(
                        service,
                        new TagMapper()
                )
        )
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        var user = new AuthenticatedUser(
                7L,
                "tag-user",
                UserRole.USER
        );
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(user, null, List.of())
                );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // Проверяет создание тега с ID текущего пользователя без логина владельца
    @Test
    void createsTagForCurrentUser() throws Exception {
        String name = "Т".repeat(50);
        when(service.create(name, 7L)).thenReturn(
                new TagDto(
                        9L,
                        name,
                        7L
                )
        );

        mockMvc.perform(
                post("/tags").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\"}".formatted(name))
        )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(9))
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.ownerUserId").value(7))
                .andExpect(jsonPath("$.ownerUsername").doesNotHaveJsonPath());

        verify(service).create(name, 7L);
    }

    // Проверяет переименование тега текущим пользователем и пустой ответ 204
    @Test
    void updatesTagForCurrentUser() throws Exception {
        String name = "Т".repeat(50);
        mockMvc.perform(
                patch("/tags/9").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\"}".formatted(name))
        )
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(service).update(9L, name, 7L);
    }

    // Проверяет удаление тега текущим пользователем и пустой ответ 204
    @Test
    void deletesTagForCurrentUser() throws Exception {
        mockMvc.perform(delete("/tags/9"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(service).delete(9L, 7L);
    }

    // Проверяет обязательное название и ограничение длины при создании и изменении
    @ParameterizedTest
    @ValueSource(
            strings = {"{}", "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\"   \"}",
                    "{\"name\":\"123456789012345678901234567890123456789012345678901\"}"}
    )
    void rejectsInvalidTagName(
            String body
    ) throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(post("/tags"), patch("/tags/9"))) {
            mockMvc.perform(
                    request.contentType(MediaType.APPLICATION_JSON)
                            .content(body)
            )
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.fieldErrors.name").isString());
        }

        verifyNoInteractions(service);
    }

    // Проверяет ответ 409 при повторном создании личного тега
    @Test
    void rejectsDuplicateTag() throws Exception {
        when(service.create("Курсовая", 7L)).thenThrow(new TagAlreadyExistsException());

        mockMvc.perform(
                post("/tags").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Курсовая\"}")
        )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("TAG_ALREADY_EXISTS"));
    }

    // Проверяет общие и свои теги при явном ASSIGNABLE и без параметра scope
    @ParameterizedTest
    @ValueSource(strings = {"/tags", "/tags?scope=ASSIGNABLE"})
    void returnsAssignableTags(
            String url
    ) throws Exception {
        when(service.findAll(7L, TagScope.ASSIGNABLE)).thenReturn(
                List.of(
                        new TagWithOwnerDto(
                                1L,
                                "Работа",
                                null,
                                null
                        ),
                        new TagWithOwnerDto(
                                2L,
                                "Учёба",
                                7L,
                                "egor"
                        )
                )
        );
        mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].name").value("Работа"))
                .andExpect(jsonPath("$[0].ownerUserId").hasJsonPath())
                .andExpect(jsonPath("$[0].ownerUserId").value(nullValue()))
                .andExpect(jsonPath("$[0].ownerUsername").doesNotExist())
                .andExpect(jsonPath("$[1].id").value(2))
                .andExpect(jsonPath("$[1].name").value("Учёба"))
                .andExpect(jsonPath("$[1].ownerUserId").value(7))
                .andExpect(jsonPath("$[1].ownerUsername").doesNotExist());

        verify(service).findAll(7L, TagScope.ASSIGNABLE);
    }

    // Проверяет чужой тег совместной задачи при scope=VISIBLE
    @Test
    void returnsVisibleTagsForCurrentUser() throws Exception {
        when(service.findAll(7L, TagScope.VISIBLE)).thenReturn(
                List.of(
                        new TagWithOwnerDto(
                                3L,
                                "Совместная работа",
                                8L,
                                "stepa"
                        )
                )
        );

        mockMvc.perform(get("/tags").param("scope", "VISIBLE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(3))
                .andExpect(jsonPath("$[0].name").value("Совместная работа"))
                .andExpect(jsonPath("$[0].ownerUserId").value(8))
                .andExpect(jsonPath("$[0].ownerUsername").doesNotExist());

        verify(service).findAll(7L, TagScope.VISIBLE);
    }

    // Проверяет отказ при неизвестном scope без вызова сервиса
    @Test
    void rejectsUnknownScope() throws Exception {
        mockMvc.perform(get("/tags").param("scope", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));

        verifyNoInteractions(service);
    }
}
