package com.team.task_manager.security;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.team.task_manager.config.SecurityConfig;
import com.team.task_manager.controller.user.AdminUserController;
import com.team.task_manager.controller.user.UserController;
import com.team.task_manager.controller.user.entity.UserMapper;
import com.team.task_manager.controller.auth.AuthController;
import com.team.task_manager.controller.auth.entity.AuthMapper;
import com.team.task_manager.controller.error.GlobalExceptionHandler;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.repository.user.credentials.UserCredentialsRepository;
import com.team.task_manager.repository.user.credentials.entity.UserCredentialsDto;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.service.security.DatabaseAuthenticationProvider;
import com.team.task_manager.service.security.auth.AuthService;
import com.team.task_manager.service.user.UserService;
import jakarta.servlet.Filter;
import java.util.Optional;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.validation.beanvalidation.MethodValidationPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class SecurityConfigTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private UserRepository repository;
    private UserCredentialsRepository credentialsRepository;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        repository = context.getBean(UserRepository.class);
        credentialsRepository = context.getBean(UserCredentialsRepository.class);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (context != null) {
            context.close();
        }
    }

    // Проверяет отказ в доступе к административной ручке без входа
    @Test
    void requiresAuthenticationForAdminRequests() throws Exception {
        mvc.perform(get("/admin/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
        mvc.perform(post("/admin/users"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/admin/users/2"))
                .andExpect(status().isUnauthorized());
    }

    // Проверяет запрет получения тегов без входа
    @ParameterizedTest
    @ValueSource(strings = {"/tags", "/tags?scope=VISIBLE"})
    void requiresAuthenticationForTagLists(
            String url
    ) throws Exception {
        mvc.perform(get(url))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }

    // Проверяет единый ответ при неверных или некорректных данных входа
    @ParameterizedTest
    @ValueSource(
            strings = {"{\"username\":\"unknown\",\"password\":\"Password123!\"}",
                    "{\"username\":\"egor\",\"password\":\"Incorrect123!\"}",
                    "{\"username\":\"egor\",\"password\":\"Aa1!\"}",
                    "{\"username\":\"egor\",\"password\":\"\"}",
                    "{\"username\":\"egor\",\"password\":null}",
                    "{\"username\":\"\",\"password\":\"Password123!\"}",
                    "{\"username\":\"egor\",\"password\":\"Password123!😀\"}", "{}"}
    )
    void returnsSameErrorForInvalidLoginCredentials(
            String body
    ) throws Exception {
        PasswordEncoder encoder = context.getBean(PasswordEncoder.class);
        when(credentialsRepository.findByUserId(1L)).thenReturn(
                Optional.of(
                        new UserCredentialsDto(
                                1L,
                                encoder.encode("Password123!")
                        )
                )
        );
        when(repository.findByUsername("egor")).thenReturn(
                Optional.of(
                        new UserDto(
                                1L,
                                "egor",
                                UserRole.USER,
                                null
                        )
                )
        );

        var result = mvc.perform(
                post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(body)
        )
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Неверный логин или пароль"))
                .andExpect(jsonPath("$.fieldErrors").doesNotExist())
                .andReturn();

        org.junit.jupiter.api.Assertions.assertNull(
                result.getRequest()
                        .getSession(false)
        );
    }

    // Проверяет сохранение ошибок по полям при регистрации
    @Test
    void registrationKeepsFieldValidationErrors() throws Exception {
        mvc.perform(
                post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.username").isString())
                .andExpect(jsonPath("$.fieldErrors.password").isString());
    }

    // Проверяет единый ответ при повреждённом JSON запроса входа
    @Test
    void malformedLoginJsonReturnsInvalidCredentials() throws Exception {
        mvc.perform(
                post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{")
        )
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Неверный логин или пароль"))
                .andExpect(jsonPath("$.fieldErrors").doesNotExist());
    }

    // Проверяет роль в сессии и запрет административных ручек для USER
    @Test
    void userCanAccessOrdinaryEndpointsButNotAdminEndpoints() throws Exception {
        MockHttpSession session = login(UserRole.USER);

        mvc.perform(get("/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("egor"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        mvc.perform(get("/tasks/probe").session(session))
                .andExpect(status().isOk());
        mvc.perform(get("/admin/probe").session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("ACCESS_DENIED"));
        mvc.perform(get("/admin/users").session(session))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/users").session(session))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/admin/users/2").session(session))
                .andExpect(status().isForbidden());
    }

    // Проверяет доступ администратора с полномочиями из сессии
    @Test
    void adminCanAccessAdminEndpoints() throws Exception {
        MockHttpSession session = login(UserRole.ADMIN);

        mvc.perform(get("/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"));
        mvc.perform(get("/admin/probe").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string("ok"));
        mvc.perform(get("/tasks/probe").session(session))
                .andExpect(status().isOk());
    }

    // Проверяет запрет назначения ADMIN при регистрации
    @Test
    void registrationCannotAssignAdminRole() throws Exception {
        when(repository.create("new-user")).thenReturn(
                new UserDto(
                        2L,
                        "new-user",
                        UserRole.USER,
                        null
                )
        );

        mvc.perform(
                post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"new-user","password":"Password123!","role":"ADMIN"}
                                """)
        )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        verify(repository).create("new-user");
        verify(credentialsRepository).create(eq(2L), anyString());
    }

    // Проверяет список, создание обычного пользователя и повторное удаление
    // администратором
    @Test
    void adminCanManageUsers() throws Exception {
        MockHttpSession session = login(UserRole.ADMIN);
        UserDto user = new UserDto(
                2L,
                "new-user",
                UserRole.USER,
                null
        );
        when(repository.findAll()).thenReturn(List.of(user));
        when(repository.create("new-user")).thenReturn(user);

        mvc.perform(get("/admin/users").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(2))
                .andExpect(jsonPath("$[0].username").value("new-user"))
                .andExpect(jsonPath("$[0].role").value("USER"))
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist());

        mvc.perform(
                post("/admin/users").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"new-user","password":"Password123!","role":"ADMIN"}
                                """)
        )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(2))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        mvc.perform(delete("/admin/users/2").session(session))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        mvc.perform(delete("/admin/users/2").session(session))
                .andExpect(status().isNoContent());
        verify(repository, org.mockito.Mockito.times(2)).deleteById(2L);
    }

    // Проверяет поиск пользователей для USER и ADMIN с выдачей только ID и логина
    @ParameterizedTest
    @EnumSource(UserRole.class)
    void authenticatedUsersCanSearchUsers(
            UserRole role
    ) throws Exception {
        MockHttpSession session = login(role);
        UserDto admin = repository.findById(1L)
                .orElseThrow();
        UserDto user = new UserDto(
                2L,
                "stepa",
                UserRole.USER,
                null
        );
        when(repository.findAll()).thenReturn(List.of(admin, user));

        mvc.perform(
                get("/users/search").param("query", "GOR")
                        .session(session)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].username").value("egor"))
                .andExpect(jsonPath("$[0].length()").value(2))
                .andExpect(jsonPath("$[0].password").doesNotExist())
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist());
        mvc.perform(
                get("/users/search").param("query", "unknown")
                        .session(session)
        )
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    // Проверяет отказ для отсутствующего и пустого запроса без загрузки
    // пользователей
    @ParameterizedTest
    @EnumSource(UserRole.class)
    void rejectsMissingAndBlankUserSearch(
            UserRole role
    ) throws Exception {
        MockHttpSession session = login(role);

        for (var request : List.of(
                get("/users/search"), get("/users/search").param("query", ""),
                get("/users/search").param("query", "   ")
        )) {
            mvc.perform(request.session(session))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        }
        verify(repository, org.mockito.Mockito.never()).findAll();
    }

    // Проверяет запрет поиска пользователей без входа
    @Test
    void requiresAuthenticationForUserSearch() throws Exception {
        mvc.perform(get("/users/search").param("query", "egor"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
        verify(repository, org.mockito.Mockito.never()).findAll();
    }

    // Проверяет, что старая административная ручка больше не обрабатывает GET
    @Test
    void adminUserSearchEndpointIsRemoved() throws Exception {
        MockHttpSession session = login(UserRole.ADMIN);

        mvc.perform(
                get("/admin/users/search").param("query", "egor")
                        .session(session)
        )
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error").value("METHOD_NOT_ALLOWED"));
        verify(repository, org.mockito.Mockito.never()).findAll();
    }

    // Проверяет пустой список пользователей
    @Test
    void returnsEmptyUserList() throws Exception {
        MockHttpSession session = login(UserRole.ADMIN);
        when(repository.findAll()).thenReturn(List.of());

        mvc.perform(get("/admin/users").session(session))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    // Проверяет отказ при занятом имени пользователя
    @Test
    void rejectsDuplicateUsernameInAdminRequest() throws Exception {
        MockHttpSession session = login(UserRole.ADMIN);

        mvc.perform(
                post("/admin/users").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"egor","password":"Password123!"}
                                """)
        )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("USERNAME_ALREADY_EXISTS"));
    }

    // Проверяет валидацию имени и пароля при создании пользователя
    @ParameterizedTest
    @ValueSource(
            strings = {"{\"username\":\" \",\"password\":\"Password123!\"}",
                    "{\"username\":\"new-user\",\"password\":\"Aa1!\"}",
                    "{\"username\":\"new-user\",\"password\":\"Password123!😀\"}"}
    )
    void rejectsInvalidUser(
            String body
    ) throws Exception {
        MockHttpSession session = login(UserRole.ADMIN);

        mvc.perform(
                post("/admin/users").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        verify(repository, org.mockito.Mockito.never()).create(anyString());
    }

    // Проверяет запрет удаления пользователя с задачами или участием в них
    @Test
    void rejectsDeletingUserWithRelatedData() throws Exception {
        MockHttpSession session = login(UserRole.ADMIN);
        doThrow(new DataIntegrityViolationException("foreign key")).when(repository)
                .deleteById(2L);

        mvc.perform(delete("/admin/users/2").session(session))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("DATA_INTEGRITY_VIOLATION"));
    }

    // Проверяет валидацию ID перед удалением пользователя
    @Test
    void rejectsInvalidUserId() throws Exception {
        MockHttpSession session = login(UserRole.ADMIN);

        mvc.perform(delete("/admin/users/0").session(session))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        verify(repository, org.mockito.Mockito.never()).deleteById(0L);
    }

    // Проверяет прекращение доступа по старой сессии после удаления пользователя
    @Test
    void rejectsSessionOfDeletedUser() throws Exception {
        MockHttpSession session = login(UserRole.ADMIN);
        mvc.perform(delete("/admin/users/1").session(session))
                .andExpect(status().isNoContent());
        when(repository.findById(1L)).thenReturn(Optional.empty());

        mvc.perform(get("/admin/users").session(session))
                .andExpect(status().isUnauthorized());
        org.junit.jupiter.api.Assertions.assertTrue(session.isInvalid());
    }

    private MockHttpSession login(
            UserRole role
    ) throws Exception {
        PasswordEncoder encoder = context.getBean(PasswordEncoder.class);
        when(credentialsRepository.findByUserId(1L)).thenReturn(
                Optional.of(
                        new UserCredentialsDto(
                                1L,
                                encoder.encode("Password123!")
                        )
                )
        );
        when(repository.findByUsername("egor")).thenReturn(
                Optional.of(
                        new UserDto(
                                1L,
                                "egor",
                                role,
                                null
                        )
                )
        );
        Optional<UserDto> user = repository.findByUsername("egor");
        when(repository.findById(1L)).thenReturn(user);

        return (MockHttpSession) mvc
                .perform(
                        post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"username":"egor","password":"Password123!"}
                                        """)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value(role.name()))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn()
                .getRequest()
                .getSession(false);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import(
        {SecurityConfig.class, AuthController.class, AuthMapper.class, AuthService.class,
                DatabaseAuthenticationProvider.class, ProbeController.class,
                AdminUserController.class, UserController.class, UserMapper.class,
                UserService.class, GlobalExceptionHandler.class}
    )
    static class TestConfig {
        @Bean
        static MethodValidationPostProcessor methodValidationPostProcessor() {
            return new MethodValidationPostProcessor();
        }

        @Bean
        UserRepository userRepository() {
            return mock(UserRepository.class);
        }

        @Bean
        UserCredentialsRepository userCredentialsRepository() {
            return mock(UserCredentialsRepository.class);
        }

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder()
                    .build();
        }
    }

    @RestController
    static class ProbeController {
        @GetMapping({"/admin/probe", "/tasks/probe"})
        String probe() {
            return "ok";
        }
    }
}
