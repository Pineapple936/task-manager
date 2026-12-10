package com.team.task_manager.repository.task;

import static org.junit.jupiter.api.Assertions.*;

import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.entity.TaskDependencyDto;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.entity.TaskUpdateDto;
import com.team.task_manager.repository.task.member.TaskMemberRepository;
import com.team.task_manager.repository.user.UserRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class TaskRepositoryTest {
    @Autowired
    private TaskRepository repository;
    @Autowired
    private TaskMemberRepository memberRepository;
    @Autowired
    private UserRepository userRepository;

    private Long userId;
    private final OffsetDateTime deadline = OffsetDateTime.parse("2026-12-10T12:00:00Z");

    // Создаёт пользователя внутри откатываемой транзакции
    @BeforeEach
    void setUp() {
        userId = userRepository.create("task-" + UUID.randomUUID())
                .id();
    }

    // Проверяет сохранение задачи и чтение всех основных полей
    @Test
    void createsAndFindsTask() {
        TaskDto created = createTask("First");

        TaskDto saved = repository.findById(created.id())
                .orElseThrow();

        assertNotNull(saved.id());
        assertNotNull(saved.createdAt());
        assertEquals(userId, saved.createdByUserId());
        assertEquals("First", saved.name());
        assertEquals("Description", saved.description());
        assertEquals(5, saved.priority());
        assertEquals(TaskStatus.planned, saved.status());
        assertNull(saved.estimatedDurationMinutes());
        assertEquals(
                deadline.toInstant(), saved.deadline()
                        .toInstant()
        );
    }

    // Проверяет пустой результат для отсутствующей задачи
    @Test
    void returnsEmptyForMissingTask() {
        assertTrue(
                repository.findById(-1L)
                        .isEmpty()
        );
        assertTrue(
                repository.update(
                        -1L, new TaskUpdateDto(
                                "Changed",
                                "",
                                5,
                                TaskStatus.planned,
                                null,
                                null
                        )
                )
                        .isEmpty()
        );
    }

    // Проверяет выборку по участникам без дублей совместных задач
    @Test
    void returnsOnlyUserTasksWithoutDuplicates() {
        Long otherUserId = userRepository.create("other-" + UUID.randomUUID())
                .id();
        TaskDto shared = createTask("Shared");
        TaskDto other = createTask("Other");
        memberRepository.add(shared.id(), userId, TaskMemberRole.viewer);
        memberRepository.add(shared.id(), otherUserId, TaskMemberRole.owner);
        memberRepository.add(other.id(), otherUserId, TaskMemberRole.owner);

        List<TaskDto> tasks = repository.findAllByUserId(userId);

        assertTrue(
                repository.findAllByUserId(null)
                        .isEmpty()
        );

        assertEquals(
                List.of(shared.id()), tasks.stream()
                        .map(TaskDto::id)
                        .toList()
        );
        assertEquals(
                List.of(shared.id(), other.id()),
                repository.findAllByUserIds(List.of(userId, otherUserId, userId))
                        .stream()
                        .map(TaskDto::id)
                        .toList()
        );
        assertTrue(
                repository.findAllByUserIds(List.of())
                        .isEmpty()
        );
    }

    // Проверяет обновление основных полей задачи
    @Test
    void updatesTaskFields() {
        TaskDto task = createTask("First");
        TaskUpdateDto update = new TaskUpdateDto(
                "Changed",
                "New description",
                10,
                TaskStatus.started,
                deadline.plusDays(1),
                60
        );

        TaskDto updated = repository.update(task.id(), update)
                .orElseThrow();
        TaskDto saved = repository.findById(task.id())
                .orElseThrow();

        assertEquals(updated, saved);
        assertEquals("Changed", saved.name());
        assertEquals("New description", saved.description());
        assertEquals(10, saved.priority());
        assertEquals(TaskStatus.started, saved.status());
        assertEquals(60, saved.estimatedDurationMinutes());
        assertEquals(
                deadline.plusDays(1)
                        .toInstant(),
                saved.deadline()
                        .toInstant()
        );
    }

    // Проверяет полную замену полей с сохранением ID, автора и даты создания
    @Test
    void replacesAllEditableFields() {
        TaskDto task = createTask("First");

        repository.update(
                task.id(), new TaskUpdateDto(
                        "Changed",
                        "",
                        0,
                        TaskStatus.started,
                        null,
                        null
                )
        );

        TaskDto saved = repository.findById(task.id())
                .orElseThrow();
        assertEquals("Changed", saved.name());
        assertEquals("", saved.description());
        assertEquals(0, saved.priority());
        assertEquals(TaskStatus.started, saved.status());
        assertNull(saved.deadline());
        assertEquals(task.id(), saved.id());
        assertEquals(task.createdByUserId(), saved.createdByUserId());
        assertEquals(task.createdAt(), saved.createdAt());
    }

    // Проверяет удаление дедлайна при явно переданном null
    @Test
    void clearsDeadline() {
        TaskDto task = createTask("First");

        repository.update(
                task.id(), new TaskUpdateDto(
                        task.name(),
                        task.description(),
                        task.priority(),
                        task.status(),
                        null,
                        task.estimatedDurationMinutes()
                )
        );

        assertNull(
                repository.findById(task.id())
                        .orElseThrow()
                        .deadline()
        );
    }

    // Проверяет сохранение, чтение, изменение и очистку длительности в БД
    @Test
    void savesUpdatesAndClearsEstimatedDuration() {
        TaskDto task = createTask("Estimated", 90);
        memberRepository.add(task.id(), userId, TaskMemberRole.owner);

        assertEquals(90, task.estimatedDurationMinutes());
        assertEquals(
                90, repository.findById(task.id())
                        .orElseThrow()
                        .estimatedDurationMinutes()
        );
        assertEquals(
                90, repository.findAllByUserId(userId)
                        .getFirst()
                        .estimatedDurationMinutes()
        );
        assertEquals(
                90, repository.findAll()
                        .getFirst()
                        .estimatedDurationMinutes()
        );

        repository.update(
                task.id(), new TaskUpdateDto(
                        "Estimated",
                        "Description",
                        5,
                        TaskStatus.planned,
                        deadline,
                        45
                )
        );
        assertEquals(
                45, repository.findById(task.id())
                        .orElseThrow()
                        .estimatedDurationMinutes()
        );

        repository.update(
                task.id(), new TaskUpdateDto(
                        "Renamed",
                        "Description",
                        5,
                        TaskStatus.planned,
                        deadline,
                        45
                )
        );
        assertEquals(
                45, repository.findById(task.id())
                        .orElseThrow()
                        .estimatedDurationMinutes()
        );

        repository.update(
                task.id(), new TaskUpdateDto(
                        "Renamed",
                        "Description",
                        5,
                        TaskStatus.planned,
                        deadline,
                        null
                )
        );
        assertNull(
                repository.findById(task.id())
                        .orElseThrow()
                        .estimatedDurationMinutes()
        );
    }

    // Проверяет ограничение БД для нулевой и отрицательной длительности
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveEstimatedDuration(
            int duration
    ) {
        assertThrows(DataIntegrityViolationException.class, () -> createTask("Invalid", duration));
    }

    // Проверяет добавление, чтение и удаление зависимости в БД
    @Test
    void addsReadsAndDeletesDependency() {
        TaskDto task = createTask("Dependent");
        TaskDto dependency = createTask("Dependency");

        repository.addDependency(task.id(), dependency.id());
        repository.addDependencyIfAbsent(task.id(), dependency.id());

        assertTrue(repository.dependencyExists(task.id(), dependency.id()));
        assertEquals(List.of(dependency.id()), repository.findDependencyIds(task.id()));
        assertEquals(List.of(task.id()), repository.findDependentIds(dependency.id()));
        assertTrue(
                repository.findAllDependencyEdges()
                        .contains(List.of(task.id(), dependency.id()))
        );
        assertEquals(
                List.of(
                        new TaskDependencyDto(
                                dependency.id(),
                                "Dependency",
                                TaskStatus.planned
                        )
                ),
                repository.findById(task.id())
                        .orElseThrow()
                        .dependencies()
        );
        assertTrue(repository.deleteDependency(task.id(), dependency.id()));
        assertFalse(repository.dependencyExists(task.id(), dependency.id()));
        assertFalse(repository.deleteDependency(task.id(), dependency.id()));
    }

    // Проверяет удаление задачи вместе с участниками и входящими и исходящими
    // связями
    @Test
    void deletesTaskAndItsRelations() {
        TaskDto task = createTask("Middle");
        TaskDto dependency = createTask("Dependency");
        TaskDto dependent = createTask("Dependent");
        memberRepository.add(task.id(), userId, TaskMemberRole.owner);
        repository.addDependency(task.id(), dependency.id());
        repository.addDependency(dependent.id(), task.id());

        repository.deleteById(task.id());

        assertTrue(
                repository.findById(task.id())
                        .isEmpty()
        );
        assertTrue(
                memberRepository.findAll(task.id())
                        .isEmpty()
        );
        assertTrue(
                repository.findDependentIds(dependency.id())
                        .isEmpty()
        );
        assertTrue(
                repository.findDependencyIds(dependent.id())
                        .isEmpty()
        );
        assertTrue(
                repository.findById(dependency.id())
                        .isPresent()
        );
        assertTrue(
                repository.findById(dependent.id())
                        .isPresent()
        );
        assertDoesNotThrow(() -> repository.deleteById(task.id()));
    }

    // Создаёт задачу с заполненными основными полями
    private TaskDto createTask(
            String name
    ) {
        return createTask(name, null);
    }

    private TaskDto createTask(
            String name,
            Integer estimatedDurationMinutes
    ) {
        return repository.create(
                new TaskDto(
                        null,
                        userId,
                        name,
                        "Description",
                        5,
                        TaskStatus.planned,
                        deadline,
                        estimatedDurationMinutes,
                        null,
                        null,
                        List.of(),
                        List.of()
                )
        );
    }
}
