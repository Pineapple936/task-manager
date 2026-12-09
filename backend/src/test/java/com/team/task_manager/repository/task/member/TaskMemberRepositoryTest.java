package com.team.task_manager.repository.task.member;

import static org.junit.jupiter.api.Assertions.*;

import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.entity.TaskMemberDto;
import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.repository.user.entity.UserDto;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class TaskMemberRepositoryTest {
    @Autowired
    private TaskMemberRepository repository;
    @Autowired
    private TaskRepository taskRepository;
    @Autowired
    private UserRepository userRepository;

    private UserDto user;
    private TaskDto task;

    // Создаёт пользователя и задачу внутри откатываемой транзакции
    @BeforeEach
    void setUp() {
        user = userRepository.create("member-" + UUID.randomUUID(), "test-hash");
        task = createTask("Task");
    }

    // Проверяет добавление участника и чтение его имени и роли
    @Test
    void addsAndFindsMember() {
        repository.add(task.id(), user.id(), TaskMemberRole.editor);

        assertEquals(
                TaskMemberRole.editor, repository.findRole(task.id(), user.id())
                        .orElseThrow()
        );
        assertEquals(
                List.of(
                        new TaskMemberDto(
                                task.id(),
                                user.id(),
                                user.username(),
                                TaskMemberRole.editor
                        )
                ), repository.findAll(task.id())
        );
    }

    // Проверяет пакетное чтение только выбранных задач без дублей участников
    @Test
    void findsMembersForSelectedTasks() {
        TaskDto second = createTask("Second");
        TaskDto excluded = createTask("Excluded");
        UserDto other = userRepository.create("other-" + UUID.randomUUID(), "test-hash");
        repository.add(task.id(), user.id(), TaskMemberRole.owner);
        repository.add(task.id(), other.id(), TaskMemberRole.editor);
        repository.add(second.id(), other.id(), TaskMemberRole.owner);
        repository.add(excluded.id(), user.id(), TaskMemberRole.owner);

        var result = repository.findAllByTaskIds(List.of(task.id(), second.id(), task.id()));

        assertEquals(3, result.size());
        assertTrue(
                result.containsAll(
                        List.of(
                                new TaskMemberDto(
                                        task.id(),
                                        user.id(),
                                        user.username(),
                                        TaskMemberRole.owner
                                ),
                                new TaskMemberDto(
                                        task.id(),
                                        other.id(),
                                        other.username(),
                                        TaskMemberRole.editor
                                ),
                                new TaskMemberDto(
                                        second.id(),
                                        other.id(),
                                        other.username(),
                                        TaskMemberRole.owner
                                )
                        )
                )
        );
    }

    // Проверяет изменение роли сохранённого участника
    @Test
    void updatesMemberRole() {
        repository.add(task.id(), user.id(), TaskMemberRole.editor);

        assertTrue(repository.updateRole(task.id(), user.id(), TaskMemberRole.viewer));
        assertEquals(
                TaskMemberRole.viewer, repository.findRole(task.id(), user.id())
                        .orElseThrow()
        );
    }

    // Проверяет удаление участника и повторное удаление
    @Test
    void deletesMember() {
        repository.add(task.id(), user.id(), TaskMemberRole.viewer);

        assertTrue(repository.delete(task.id(), user.id()));
        assertTrue(
                repository.findRole(task.id(), user.id())
                        .isEmpty()
        );
        assertTrue(
                repository.findAll(task.id())
                        .isEmpty()
        );
        assertFalse(repository.delete(task.id(), user.id()));
    }

    // Проверяет результаты операций с отсутствующим участником
    @Test
    void handlesMissingMember() {
        assertTrue(
                repository.findRole(task.id(), user.id())
                        .isEmpty()
        );
        assertTrue(
                repository.findAll(task.id())
                        .isEmpty()
        );
        assertFalse(repository.updateRole(task.id(), user.id(), TaskMemberRole.editor));
        assertFalse(repository.delete(task.id(), user.id()));
    }

    // Проверяет массовое добавление владельца к двум задачам
    @Test
    void addsOwnersToSeveralTasks() {
        TaskDto second = createTask("Second");

        repository.addOwners(List.of(task.id(), second.id()), user.id());

        assertEquals(
                TaskMemberRole.owner, repository.findRole(task.id(), user.id())
                        .orElseThrow()
        );
        assertEquals(
                TaskMemberRole.owner, repository.findRole(second.id(), user.id())
                        .orElseThrow()
        );
    }

    // Создаёт задачу для проверки участников
    private TaskDto createTask(
            String name
    ) {
        return taskRepository.create(
                new TaskDto(
                        null,
                        user.id(),
                        name,
                        "",
                        5,
                        TaskStatus.planned,
                        null,
                        null,
                        null
                )
        );
    }
}
