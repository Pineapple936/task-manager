package com.team.task_manager.service.task;

import static org.junit.jupiter.api.Assertions.*;

import com.team.task_manager.controller.error.exception.task.TaskImportException;
import static org.mockito.Mockito.*;

import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.TaskRepository;
import org.mockito.ArgumentCaptor;
import com.team.task_manager.service.task.importer.CsvTaskImporter;
import com.team.task_manager.service.task.importer.JsonTaskImporter;
import com.team.task_manager.service.task.importer.ImportedTask;
import com.team.task_manager.service.task.importer.TaskImporter;
import com.team.task_manager.service.task.importer.TaskImportType;
import com.team.task_manager.service.user.UserService;
import com.team.task_manager.controller.error.exception.user.UserNotFoundException;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.json.JsonMapper;

class TaskImportServiceTest {
    private final TaskService taskService = mock(TaskService.class);
    private final UserService userService = mock(UserService.class);
    private final TaskRepository taskRepository = mock(TaskRepository.class);
    private int successfulImports;
    private final TaskImportService importService = new TaskImportService(
            List.of(
                    new CsvTaskImporter(), new JsonTaskImporter(
                            JsonMapper.builder()
                                    .findAndAddModules()
                                    .build()
                    )
            ),
            new TaskImportValidator(),
            taskService,
            userService,
            taskRepository
    );

    // Проверяет импорт JSON с оценкой длительности в минутах
    @Test
    void readsJsonWithEstimatedDuration() {
        var tasks = read(
                file(
                        "tasks.json",
                        """
                                [{"name":"Отчёт","description":null,"priority":5,"deadline":null,"estimatedDurationMinutes":90}]
                                """
                )
        );

        assertEquals(1, tasks.size());
        assertEquals(
                90, tasks.getFirst()
                        .estimatedDurationMinutes()
        );
    }

    // Проверяет CSV с заполненной и пустой длительностью
    @Test
    void readsCsvWithEstimatedDuration() {
        var tasks = read(file("tasks.csv", """
                estimatedDurationMinutes,name,description,priority,deadline
                90,Отчёт,,5,
                ,Проверка,,3,
                """));

        assertEquals(
                90, tasks.getFirst()
                        .estimatedDurationMinutes()
        );
        assertNull(
                tasks.getLast()
                        .estimatedDurationMinutes()
        );
    }

    // Проверяет отказ при нулевой, отрицательной, дробной или слишком большой
    // длительности
    @Test
    void rejectsInvalidEstimatedDurationInJsonAndCsv() {
        for (String duration : new String[]{"0", "-1", "1.5", "2147483648", "\"abc\""}) {
            var jsonError = assertThrows(
                    TaskImportException.class,
                    () -> read(
                            file(
                                    "tasks.json",
                                    """
                                            [{"name":"Отчёт","description":null,"priority":5,"deadline":null,"estimatedDurationMinutes":%s}]
                                            """
                                            .formatted(duration)
                            )
                    ), duration
            );
            assertTrue(
                    jsonError.getMessage()
                            .contains(
                                    duration.equals("0") || duration.equals("-1")
                                            ? "estimatedDurationMinutes"
                                            : "Некорректный JSON"
                            )
            );

            var csvError = assertThrows(TaskImportException.class, () -> read(file("tasks.csv", """
                    name,description,priority,deadline,estimatedDurationMinutes
                    Отчёт,,5,,%s
                    """.formatted(duration))), duration);
            assertTrue(
                    csvError.getMessage()
                            .contains("estimatedDurationMinutes")
            );
            assertTrue(
                    csvError.getMessage()
                            .contains("CSV, строка 2")
            );
        }
    }

    // Проверяет чтение JSON с пустыми полями и приоритетами 0 и 10
    @Test
    void readsJsonWithNullableFieldsAndPriorityBoundaries() {
        var tasks = read(
                file(
                        "tasks.JSON",
                        """
                                [{"name":"Отчёт","description":null,"priority":0,"deadline":"2026-11-01T18:00:00+03:00","estimatedDurationMinutes":null},
                                 {"name":"Проверка","description":null,"priority":10,"deadline":null,"estimatedDurationMinutes":null}]
                                """
                )
        );
        assertEquals(2, tasks.size());
        assertNull(
                tasks.getFirst()
                        .estimatedDurationMinutes()
        );
        assertNull(
                tasks.getLast()
                        .estimatedDurationMinutes()
        );
        assertEquals(
                "Отчёт", tasks.getFirst()
                        .name()
        );
        assertEquals(
                0, tasks.getFirst()
                        .priority()
        );
        assertEquals(
                3 * 3600, tasks.getFirst()
                        .deadline()
                        .getOffset()
                        .getTotalSeconds()
        );
        assertEquals(
                "", tasks.getLast()
                        .description()
        );
        assertNull(
                tasks.getLast()
                        .deadline()
        );
    }

    // Проверяет чтение CSV с BOM, кавычками, запятыми и переносами строк
    @Test
    void readsCsvWithBomQuotesCommasAndMultilineText() {
        var tasks = read(file("tasks.csv", "\uFEFF" + """
                name,description,priority,deadline,estimatedDurationMinutes
                "Отчёт, итоговый","Строка 1
                Строка 2 с ""кавычками""\",3,2026-11-01T18:00:00+03:00,
                Проверка,,2,,
                """));
        assertEquals(2, tasks.size());
        assertNull(
                tasks.getFirst()
                        .estimatedDurationMinutes()
        );
        assertEquals(
                "Отчёт, итоговый", tasks.getFirst()
                        .name()
        );
        assertEquals(
                "Строка 1\nСтрока 2 с \"кавычками\"", tasks.getFirst()
                        .description()
        );
        assertEquals(
                "", tasks.getLast()
                        .description()
        );
        assertNull(
                tasks.getLast()
                        .deadline()
        );
    }

    // Проверяет индекс записи и ошибки полей в сообщении об ошибке JSON
    @Test
    void reportsJsonIndexAndExistingValidationRules() {
        var exception = assertThrows(
                TaskImportException.class,
                () -> read(
                        file(
                                "tasks.json",
                                """
                                        [{"name":"Верная","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null},
                                         {"name":" ","description":"%s","priority":11,"deadline":null,"estimatedDurationMinutes":null}]
                                        """
                                        .formatted("a".repeat(5001))
                        )
                )
        );
        assertTrue(
                exception.getMessage()
                        .contains("JSON[1]")
        );
        assertTrue(
                exception.getMessage()
                        .contains("name: Название не должно быть пустым")
        );
        assertTrue(
                exception.getMessage()
                        .contains("priority: Приоритет должен быть от 0 до 10")
        );
        assertTrue(
                exception.getMessage()
                        .contains("description: Описание должно содержать не больше 5000 символов")
        );
    }

    // Проверяет номер ошибочной строки CSV после многострочного поля
    @Test
    void reportsPhysicalCsvLineAfterMultilineRecord() {
        var exception = assertThrows(TaskImportException.class, () -> read(file("tasks.csv", """
                name,description,priority,deadline,estimatedDurationMinutes
                Первая,"Две
                строки",1,,
                Вторая,,abc,,
                """)));
        assertTrue(
                exception.getMessage()
                        .contains("CSV, строка 4")
        );
        assertTrue(
                exception.getMessage()
                        .contains("priority: приоритет должен быть целым числом")
        );
    }

    // Проверяет отказ при неверной структуре или типах данных JSON
    @Test
    void rejectsInvalidJsonShapesAndTypes() {
        for (String content : new String[]{"{}", "null", "[null]", "[1]", "[", "[] {}",
                "[{\"name\":\"A\",\"description\":null,\"priority\":1.5,\"deadline\":null,\"estimatedDurationMinutes\":null}]",
                "[{\"name\":\"A\",\"description\":null,\"priority\":1,\"deadline\":123,\"estimatedDurationMinutes\":null}]",
                "[{\"name\":{},\"description\":null,\"priority\":1,\"deadline\":null,\"estimatedDurationMinutes\":null}]"}) {
            assertThrows(
                    TaskImportException.class, () -> read(file("tasks.json", content)), content
            );
        }
    }

    // Проверяет отказ при пустом файле, неверном расширении или содержимом
    @Test
    void rejectsEmptyFilesUnsupportedFormatsAndWrongContent() {
        for (String name : new String[]{"tasks.txt", "tasks.csv", "tasks.json", "tasks.xml", "csv",
                ""}) {
            assertThrows(TaskImportException.class, () -> read(file(name, "")));
        }
        assertThrows(TaskImportException.class, () -> read(file("tasks.json", "[]")));
        assertThrows(
                TaskImportException.class,
                () -> read(
                        file(
                                "tasks.csv",
                                "name,description,priority,deadline,estimatedDurationMinutes\n"
                        )
                )
        );
        assertThrows(
                TaskImportException.class, () -> read(file("tasks.csv", "[{\"name\":\"A\"}]"))
        );
        assertThrows(
                TaskImportException.class,
                () -> read(
                        file(
                                "tasks.json",
                                "name,description,priority,deadline,estimatedDurationMinutes\nA,,1,,"
                        )
                )
        );
    }

    // Проверяет отказ при неверных заголовках и повреждённом CSV
    @Test
    void rejectsMissingDuplicateHeadersAndBrokenCsv() {
        for (String content : new String[]{"name,priority\nA,1",
                "name,,priority,deadline,estimatedDurationMinutes\nA,,1,,",
                "name,name,priority,deadline,estimatedDurationMinutes\nA,A,1,,",
                "name,description,priority,deadline,estimatedDurationMinutes\nA,,1,,,extra",
                "name,description,priority,deadline,estimatedDurationMinutes\n\"unfinished"}) {
            assertThrows(
                    TaskImportException.class, () -> read(file("tasks.csv", content)), content
            );
        }
    }

    // Проверяет сбор ошибок из всех записей CSV
    @Test
    void collectsValidationErrorsFromAllCsvRecords() {
        var exception = assertThrows(TaskImportException.class, () -> read(file("tasks.csv", """
                name,description,priority,deadline,estimatedDurationMinutes
                ,,1,,
                A,,,,
                B,,-1,,
                """)));
        assertTrue(
                exception.getMessage()
                        .contains("CSV, строка 2")
        );
        assertTrue(
                exception.getMessage()
                        .contains("name: Название не должно быть пустым")
        );
        assertTrue(
                exception.getMessage()
                        .contains("CSV, строка 3")
        );
        assertTrue(
                exception.getMessage()
                        .contains("priority: Приоритет обязателен")
        );
        assertTrue(
                exception.getMessage()
                        .contains("CSV, строка 4")
        );
        assertTrue(
                exception.getMessage()
                        .contains("priority: Приоритет должен быть от 0 до 10")
        );
    }

    // Проверяет обязательность приоритета и диапазон от 0 до 10 в CSV
    @Test
    void validatesRequiredCsvPriorityAndRange() {
        for (String priority : new String[]{"", "-1", "11"}) {
            var exception = assertThrows(
                    TaskImportException.class,
                    () -> read(
                            file(
                                    "tasks.csv",
                                    "name,description,priority,deadline,estimatedDurationMinutes\nA,,"
                                            + priority + ",,"
                            )
                    )
            );
            assertTrue(
                    exception.getMessage()
                            .contains("CSV, строка 2")
            );
            assertTrue(
                    exception.getMessage()
                            .contains("priority:")
            );
        }
    }

    // Проверяет сбор ошибок из всех записей JSON
    @Test
    void collectsValidationErrorsFromAllJsonRecords() {
        var exception = assertThrows(
                TaskImportException.class,
                () -> read(
                        file(
                                "tasks.json",
                                """
                                        [{"name":"","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null},
                                         {"name":"B","description":null,"priority":11,"deadline":null,"estimatedDurationMinutes":null}]
                                        """
                        )
                )
        );
        assertTrue(
                exception.getMessage()
                        .contains("JSON[0]")
        );
        assertTrue(
                exception.getMessage()
                        .contains("name: Название не должно быть пустым")
        );
        assertTrue(
                exception.getMessage()
                        .contains("JSON[1]")
        );
        assertTrue(
                exception.getMessage()
                        .contains("priority: Приоритет должен быть от 0 до 10")
        );
    }

    // Проверяет отказ при некорректном типе или значении приоритета в JSON
    @Test
    void rejectsJsonWithUnreadablePriority() {
        for (String value : new String[]{"1.5", "true", "2147483648", "[]", "{}"}) {
            var exception = assertThrows(
                    TaskImportException.class,
                    () -> read(
                            file(
                                    "tasks.json",
                                    "[{\"name\":\"A\",\"description\":null,\"priority\":" + value
                                            + ",\"deadline\":null,\"estimatedDurationMinutes\":null}]"
                            )
                    )
            );
            assertTrue(
                    exception.getMessage()
                            .contains("Некорректный JSON")
            );
        }
        verifyNoInteractions(taskService);
    }

    // Проверяет сообщения о неверном дедлайне в JSON и CSV
    @Test
    void reportsInvalidDeadlineInBothFormats() {
        var json = assertThrows(
                TaskImportException.class,
                () -> read(
                        file(
                                "tasks.json",
                                """
                                        [{"name":"A","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null},
                                         {"name":"B","description":null,"priority":2,"deadline":"yesterday","estimatedDurationMinutes":null}]
                                        """
                        )
                )
        );
        assertTrue(
                json.getMessage()
                        .contains("Некорректный JSON")
        );

        var csv = assertThrows(TaskImportException.class, () -> read(file("tasks.csv", """
                name,description,priority,deadline,estimatedDurationMinutes
                A,,1,,
                B,,2,yesterday,
                """)));
        assertTrue(
                csv.getMessage()
                        .contains("CSV, строка 3")
        );
        assertTrue(
                csv.getMessage()
                        .contains("deadline: дедлайн должен быть датой ISO 8601 с часовым поясом")
        );
    }

    // Проверяет остановку на первой ошибке преобразования поля CSV
    @Test
    void stopsAtFirstCsvConversionError() {
        var exception = assertThrows(TaskImportException.class, () -> read(file("tasks.csv", """
                name,description,priority,deadline,estimatedDurationMinutes
                A,,abc,yesterday,
                ,,1,,
                """)));
        assertEquals(
                "CSV, строка 2: priority: приоритет должен быть целым числом",
                exception.getMessage()
        );
    }

    // Проверяет ошибки обязательных полей для null и остальных задач JSON
    @Test
    void reportsNullJsonTaskWithoutNullPointerException() {
        var exception = assertThrows(
                TaskImportException.class,
                () -> read(
                        file(
                                "tasks.json",
                                """
                                        [null,{"name":"","description":null,"priority":11,"deadline":null,"estimatedDurationMinutes":null}]
                                        """
                        )
                )
        );
        assertTrue(
                exception.getMessage()
                        .contains("JSON[0]: name: Название не должно быть пустым")
        );
        assertTrue(
                exception.getMessage()
                        .contains("JSON[1]: name:")
        );
        assertTrue(
                exception.getMessage()
                        .contains("JSON[1]: priority:")
        );
    }

    // Проверяет одинаковые ограничения XSD для JSON и CSV
    @Test
    void appliesSameSchemaToBothFormats() {
        var json = assertThrows(
                TaskImportException.class,
                () -> read(
                        file(
                                "tasks.json",
                                """
                                        [{"name":"","description":null,"priority":11,"deadline":null,"estimatedDurationMinutes":null}]
                                        """
                        )
                )
        );
        var csv = assertThrows(TaskImportException.class, () -> read(file("tasks.csv", """
                name,description,priority,deadline,estimatedDurationMinutes
                ,,11,,
                """)));
        for (String message : new String[]{"name: Название не должно быть пустым",
                "priority: Приоритет должен быть от 0 до 10"}) {
            assertTrue(
                    json.getMessage()
                            .contains(message)
            );
            assertTrue(
                    csv.getMessage()
                            .contains(message)
            );
        }
    }

    // Проверяет выбор импортера по enum независимо от порядка регистрации
    @Test
    void selectsImporterByType() {
        TaskImporter csv = mock(TaskImporter.class);
        TaskImporter json = mock(TaskImporter.class);
        when(csv.type()).thenReturn(TaskImportType.CSV);
        when(json.type()).thenReturn(TaskImportType.JSON);
        var records = List.of(
                new ImportedTask(
                        "CSV, строка 2",
                        "A",
                        null,
                        1,
                        null,
                        null,
                        null,
                        null,
                        null
                )
        );
        when(csv.read(any())).thenReturn(records);
        var service = new TaskImportService(
                List.of(json, csv),
                new TaskImportValidator(),
                taskService,
                userService,
                taskRepository
        );

        service.importTasks(
                file(
                        "tasks.CSV",
                        "name,description,priority,deadline,estimatedDurationMinutes\nA,,1,,"
                ), 10L
        );

        verify(csv).read(any());
        verify(json, never()).read(any());
        verify(csv).type();
        verify(taskService).createAll(
                argThat(
                        tasks -> tasks.size() == 1 && tasks.getFirst()
                                .name()
                                .equals("A")
                                && tasks.getFirst()
                                        .priority() == 1
                                && tasks.getFirst()
                                        .description()
                                        .equals("")
                ), eq(10L)
        );
    }

    // Проверяет отказ при регистрации двух импортеров одного формата
    @Test
    void rejectsDuplicateImporterTypes() {
        assertThrows(
                IllegalStateException.class,
                () -> new TaskImportService(
                        List.of(new CsvTaskImporter(), new CsvTaskImporter()),
                        new TaskImportValidator(),
                        taskService,
                        userService,
                        taskRepository
                )
        );
    }

    // Проверяет сохранение XML-спецсимволов как текста в обоих форматах
    @Test
    void preservesXmlSpecialCharacters() {
        var json = read(
                file(
                        "tasks.json",
                        """
                                [{"name":"A & <B>","description":"<!DOCTYPE task SYSTEM 'file:///never-read'>","priority":1,"deadline":null,"estimatedDurationMinutes":null}]
                                """
                )
        );
        var csv = read(file("tasks.csv", """
                name,description,priority,deadline,estimatedDurationMinutes
                A & <B>,<!DOCTYPE task SYSTEM 'file:///never-read'>,1,,
                """));

        assertEquals(
                "A & <B>", json.getFirst()
                        .name()
        );
        assertEquals(
                "<!DOCTYPE task SYSTEM 'file:///never-read'>", json.getFirst()
                        .description()
        );
        assertEquals(json.getFirst(), csv.getFirst());
    }

    // Проверяет допустимые длины и отказ при превышении ограничений XSD
    @Test
    void validatesSchemaLengthBoundaries() {
        String content = "[{\"name\":\"%s\",\"description\":\"%s\",\"priority\":1,\"deadline\":null,\"estimatedDurationMinutes\":null}]";
        var tasks = read(file("tasks.json", content.formatted("A".repeat(255), "B".repeat(5000))));
        assertEquals(
                255, tasks.getFirst()
                        .name()
                        .length()
        );
        assertEquals(
                5000, tasks.getFirst()
                        .description()
                        .length()
        );

        var exception = assertThrows(
                TaskImportException.class,
                () -> read(file("tasks.json", content.formatted("A".repeat(256), "B".repeat(5001))))
        );
        assertTrue(
                exception.getMessage()
                        .contains("name:")
        );
        assertTrue(
                exception.getMessage()
                        .contains("description:")
        );
        verify(taskService, times(1)).createAll(anyList(), eq(10L));
    }

    // Проверяет отказ от всего импорта при отсутствии любого из пяти полей
    @ParameterizedTest
    @ValueSource(
            strings = {"name", "description", "priority", "deadline", "estimatedDurationMinutes"}
    )
    void requiresAllFieldsInBothFormats(
            String missingField
    ) {
        var task = new LinkedHashMap<String, Object>();
        task.put("name", "Отчёт");
        task.put("description", null);
        task.put("priority", 5);
        task.put("deadline", null);
        task.put("estimatedDurationMinutes", null);
        task.remove(missingField);

        String json = JsonMapper.builder()
                .build()
                .writeValueAsString(List.of(task));
        String csv = String.join(",", task.keySet()) + "\n" + task.values()
                .stream()
                .map(value -> value == null ? "" : value.toString())
                .collect(Collectors.joining(","));

        assertThrows(
                TaskImportException.class,
                () -> importService.importTasks(file("tasks.json", json), 10L), missingField
        );
        assertThrows(
                TaskImportException.class,
                () -> importService.importTasks(file("tasks.csv", csv), 10L), missingField
        );
        verifyNoInteractions(taskService);
    }

    // Проверяет группировку задач по владельцам для CSV и JSON
    @ParameterizedTest
    @ValueSource(strings = {"csv", "json"})
    void groupsAdminTasksByOwner(
            String format
    ) {
        String content = format.equals("csv")
                ? """
                        name,description,priority,deadline,estimatedDurationMinutes,ownerUserId
                        A,,5,,60,12
                        B,,8,,30,25
                        C,,2,,,12
                        """
                : """
                        [{"name":"A","description":null,"priority":5,"deadline":null,"estimatedDurationMinutes":60,"ownerUserId":12},
                         {"name":"B","description":null,"priority":8,"deadline":null,"estimatedDurationMinutes":30,"ownerUserId":25},
                         {"name":"C","description":null,"priority":2,"deadline":null,"estimatedDurationMinutes":null,"ownerUserId":12}]
                        """;

        importService.importTasksForUsers(file("tasks." + format, content));

        ArgumentCaptor<List<TaskDto>> firstOwnerTasks = ArgumentCaptor.captor();
        verify(taskService).createAll(firstOwnerTasks.capture(), eq(12L));
        assertEquals(
                List.of("A", "C"), firstOwnerTasks.getValue()
                        .stream()
                        .map(TaskDto::name)
                        .toList()
        );
        assertTrue(
                firstOwnerTasks.getValue()
                        .stream()
                        .allMatch(
                                task -> task.createdByUserId()
                                        .equals(12L)
                        )
        );
        verify(taskService).createAll(
                argThat(
                        tasks -> tasks.size() == 1 && tasks.getFirst()
                                .name()
                                .equals("B")
                ), eq(25L)
        );
        verify(userService).findById(12L);
        verify(userService).findById(25L);
        verifyNoMoreInteractions(taskService, userService);
    }

    // Проверяет обязательный положительный целочисленный ID владельца
    @ParameterizedTest
    @ValueSource(strings = {"null", "0", "-1", "1.5", "9223372036854775808", "\"abc\""})
    void rejectsInvalidAdminOwner(
            String owner
    ) {
        String json = """
                [{"name":"A","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null,"ownerUserId":%s}]
                """
                .formatted(owner);
        String csv = """
                ownerUserId,name,description,priority,deadline,estimatedDurationMinutes
                %s,A,,1,,
                """.formatted(owner.equals("null") ? "" : owner);

        assertThrows(
                TaskImportException.class,
                () -> importService.importTasksForUsers(file("tasks.json", json))
        );
        var exception = assertThrows(
                TaskImportException.class,
                () -> importService.importTasksForUsers(file("tasks.csv", csv))
        );
        assertTrue(
                exception.getMessage()
                        .contains("CSV, строка 2: ownerUserId:")
        );
        verifyNoInteractions(taskService, userService);
    }

    // Проверяет отказ административного импорта без поля или колонки владельца
    @Test
    void requiresOwnerFieldForAdminImport() {
        for (var input : List.of(
                file(
                        "tasks.json",
                        """
                                [{"name":"A","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null}]
                                """
                ),
                file(
                        "tasks.csv",
                        "name,description,priority,deadline,estimatedDurationMinutes\nA,,1,,"
                )
        )) {
            var exception = assertThrows(
                    TaskImportException.class, () -> importService.importTasksForUsers(input)
            );
            assertTrue(
                    exception.getMessage()
                            .contains("ownerUserId")
            );
        }
        verifyNoInteractions(taskService, userService);
    }

    // Проверяет ошибки всех отсутствующих владельцев до сохранения задач
    @Test
    void reportsMissingOwnersWithoutSaving() {
        when(userService.findById(25L)).thenThrow(new UserNotFoundException(25L));
        when(userService.findById(26L)).thenThrow(new UserNotFoundException(26L));
        var exception = assertThrows(
                TaskImportException.class,
                () -> importService.importTasksForUsers(
                        file(
                                "tasks.json",
                                """
                                        [{"name":"A","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null,"ownerUserId":12},
                                         {"name":"B","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null,"ownerUserId":25},
                                         {"name":"C","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null,"ownerUserId":26},
                                         {"name":"D","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null,"ownerUserId":25}]
                                        """
                        )
                )
        );

        assertTrue(
                exception.getMessage()
                        .contains("JSON[1]: ownerUserId: пользователь 25 не найден")
        );
        assertTrue(
                exception.getMessage()
                        .contains("JSON[2]: ownerUserId: пользователь 26 не найден")
        );
        assertTrue(
                exception.getMessage()
                        .contains("JSON[3]: ownerUserId: пользователь 25 не найден")
        );
        verify(userService).findById(25L);
        verify(userService).findById(26L);
        verifyNoInteractions(taskService);
    }

    // Проверяет запрет назначения владельца через обычный импорт
    @Test
    void rejectsOwnerSelectionInOrdinaryImport() {
        for (var input : List.of(
                file(
                        "tasks.json",
                        """
                                [{"name":"A","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null,"ownerUserId":25}]
                                """
                ),
                file(
                        "tasks.csv",
                        "ownerUserId,name,description,priority,deadline,estimatedDurationMinutes\n25,A,,1,,"
                )
        )) {
            var exception = assertThrows(
                    TaskImportException.class, () -> importService.importTasks(input, 10L)
            );
            assertTrue(
                    exception.getMessage()
                            .contains(
                                    input.getOriginalFilename()
                                            .endsWith(".csv")
                                                    ? "CSV должен содержать заголовки"
                                                    : "ownerUserId"
                            )
            );
        }
        verifyNoInteractions(taskService, userService);
    }

    // Проверяет общую XSD-валидацию задач административного импорта
    @Test
    void validatesAdminTaskFieldsBeforeSaving() {
        var exception = assertThrows(
                TaskImportException.class,
                () -> importService.importTasksForUsers(
                        file(
                                "tasks.json",
                                """
                                        [{"name":"Верная","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null,"ownerUserId":12},
                                         {"name":"","description":null,"priority":11,"deadline":null,"estimatedDurationMinutes":null,"ownerUserId":25}]
                                        """
                        )
                )
        );

        assertTrue(
                exception.getMessage()
                        .contains("JSON[1]: name:")
        );
        assertTrue(
                exception.getMessage()
                        .contains("JSON[1]: priority:")
        );
        verifyNoInteractions(taskService, userService);
    }

    private List<TaskDto> read(
            MockMultipartFile file
    ) {
        importService.importTasks(file, 10L);
        ArgumentCaptor<List<TaskDto>> tasks = ArgumentCaptor.captor();
        verify(taskService, times(++successfulImports)).createAll(tasks.capture(), eq(10L));
        return tasks.getValue();
    }

    static MockMultipartFile file(
            String filename,
            String content
    ) {
        return new MockMultipartFile(
                "file",
                filename,
                "application/octet-stream",
                content.getBytes(StandardCharsets.UTF_8)
        );
    }
}
