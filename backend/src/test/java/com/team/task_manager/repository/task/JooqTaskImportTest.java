package com.team.task_manager.repository.task;

import static com.team.task_manager.jooq.generated.Tables.TASKS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.member.JooqTaskMemberRepository;
import com.team.task_manager.service.tag.TagService;
import com.team.task_manager.service.user.UserService;
import com.team.task_manager.service.task.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;

class JooqTaskImportTest {
    // Проверяет импорт двух задач с владельцами за два SQL-запроса
    @Test
    void importsTwoTasksAndOwnersWithTwoQueries() {
        List<String> queries = new ArrayList<>();
        List<List<String>> parameters = new ArrayList<>();
        var dsl = DSL.using(SQLDialect.POSTGRES);
        var ids = dsl.newResult(TASKS.ID);
        ids.add(
                dsl.newRecord(TASKS.ID)
                        .values(100L)
        );
        ids.add(
                dsl.newRecord(TASKS.ID)
                        .values(101L)
        );
        MockConnection connection = new MockConnection(context -> {
            queries.add(context.sql());
            parameters.add(
                    Arrays.stream(context.bindings())
                            .map(String::valueOf)
                            .toList()
            );
            if (queries.size() == 1) {
                return new MockResult[]{new MockResult(
                        2,
                        ids
                )};
            }
            return new MockResult[]{new MockResult(2)};
        });
        TaskDto first = new TaskDto(
                null,
                999L,
                "First",
                "",
                1,
                TaskStatus.planned,
                null,
                90,
                null,
                null,
                List.of(),
                List.of()
        );
        TaskDto second = new TaskDto(
                null,
                999L,
                "Second",
                "",
                2,
                TaskStatus.planned,
                null,
                null,
                null
        );

        service(connection).createAll(List.of(first, second), 10L);

        assertEquals(2, queries.size());
        assertTrue(
                queries.get(0)
                        .contains("insert into \"public\".\"tasks\"")
        );
        assertTrue(
                queries.get(0)
                        .contains("returning")
        );
        assertTrue(
                queries.get(1)
                        .contains("insert into \"public\".\"task_members\"")
        );
        assertEquals(
                "10", parameters.get(0)
                        .get(0)
        );
        assertEquals(
                "10", parameters.get(0)
                        .get(7)
        );
        assertEquals(
                "90", parameters.getFirst()
                        .get(6)
        );
        assertEquals(
                "null", parameters.getFirst()
                        .get(13)
        );
        assertTrue(
                queries.getFirst()
                        .contains("estimated_duration_minutes")
        );
        assertEquals(List.of("100", "10", "owner", "101", "10", "owner"), parameters.get(1));
    }

    // Проверяет отсутствие SQL-запросов при пустом импорте
    @Test
    void emptyImportDoesNotExecuteSql() {
        MockConnection connection = new MockConnection(context -> {
            fail("Пустой импорт не должен выполнять SQL");
            return new MockResult[0];
        });

        service(connection).createAll(List.of(), 10L);
        var dsl = DSL.using(connection, SQLDialect.POSTGRES);
        assertEquals(List.of(), new JooqTaskRepository(dsl).createAll(List.of(), 10L));
        new JooqTaskMemberRepository(dsl).addOwners(List.of(), 10L);
    }

    private TaskService service(
            MockConnection connection
    ) {
        var dsl = DSL.using(connection, SQLDialect.POSTGRES);
        var repository = new JooqTaskRepository(dsl);
        var members = new TaskMemberService(
                repository,
                new JooqTaskMemberRepository(dsl),
                mock(UserService.class)
        );
        return new TaskService(
                repository,
                mock(TagService.class),
                members,
                new TaskFilter(),
                new TaskSorter(),
                mock(UserService.class),
                mock(TaskAlgorithmSettingsService.class)
        );
    }
}
