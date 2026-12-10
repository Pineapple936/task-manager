package com.team.task_manager.service.task;

import com.team.task_manager.controller.error.exception.task.TaskImportException;
import com.team.task_manager.service.task.importer.ImportedTask;
import java.io.IOException;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

@Component
public class TaskImportValidator {
    private final Schema schema;

    public TaskImportValidator() {
        try (var input = new ClassPathResource("import/tasks.xsd").getInputStream()) {
            // Создаём фабрику для загрузки XSD-схем
            SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            // Включаем защитные ограничения на ресурсы при обработке XML
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            // Запрещаем XML читать внешние файлы и адреса
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            // Запрещаем подключение внешних XSD-схем из файлов и интернета
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            this.schema = factory.newSchema(new StreamSource(input));
        } catch (IOException | SAXException exception) {
            throw new IllegalStateException(
                    "Не удалось загрузить XSD-схему импорта задач",
                    exception
            );
        }
    }

    public void validate(
            List<ImportedTask> tasks
    ) {
        validate(tasks, "task");
    }

    public void validateForAdmin(
            List<ImportedTask> tasks
    ) {
        validate(tasks, "adminTask");
    }

    private void validate(
            List<ImportedTask> tasks,
            String rootName
    ) {
        List<String> errors = new ArrayList<>();
        try {
            var document = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .newDocument();
            var validator = schema.newValidator();
            for (ImportedTask task : tasks) {
                boolean invalidName = task.name() != null && task.name()
                        .indexOf('\0') >= 0;
                boolean invalidDescription = task.description() != null && task.description()
                        .indexOf('\0') >= 0;
                if (invalidName) {
                    errors.add(task.source() + ": name: Текст не должен содержать нулевой символ");
                }
                if (invalidDescription) {
                    errors.add(
                            task.source()
                                    + ": description: Текст не должен содержать нулевой символ"
                    );
                }
                if (invalidName || invalidDescription) {
                    continue;
                }
                Element root = document.createElement(rootName);
                if (rootName.equals("adminTask")) {
                    field(root, "ownerUserId", task.ownerUserId());
                } else if (task.ownerUserId() != null) {
                    errors.add(
                            task.source()
                                    + ": ownerUserId: выбор владельца доступен только в административном импорте"
                    );
                }
                field(root, "name", task.name());
                field(root, "description", task.description());
                field(root, "priority", task.priority());
                field(root, "deadline", task.deadline());
                field(root, "estimatedDurationMinutes", task.estimatedDurationMinutes());
                field(root, "taskKey", task.taskKey());
                Element dependencies = document.createElement("dependencyKeys");
                for (String key : task.dependencyKeys()) {
                    field(dependencies, "key", key);
                }
                root.appendChild(dependencies);
                try {
                    validator.validate(new DOMSource(root));
                } catch (SAXException exception) {
                    // При ошибке проверяем поля отдельно, чтобы указать все причины
                    int errorCount = errors.size();
                    for (var node = root.getFirstChild(); node != null; node = node
                            .getNextSibling()) {
                        try {
                            validator.validate(new DOMSource(node));
                        } catch (SAXException fieldException) {
                            errors.add(
                                    task.source() + ": " + node.getNodeName() + ": "
                                            + message(task, node.getNodeName())
                            );
                        }
                    }
                    if (errors.size() == errorCount) {
                        errors.add(task.source() + ": задача не соответствует XSD-схеме");
                    }
                }
            }
        } catch (ParserConfigurationException | IOException exception) {
            throw new IllegalStateException(
                    "Не удалось проверить импорт задач",
                    exception
            );
        }
        if (errors.isEmpty()) {
            validateDependencies(tasks, errors);
        }
        if (!errors.isEmpty()) {
            throw new TaskImportException(String.join("\n", errors));
        }
    }

    private void validateDependencies(
            List<ImportedTask> tasks,
            List<String> errors
    ) {
        Map<String, ImportedTask> tasksByKey = new LinkedHashMap<>();
        for (ImportedTask task : tasks) {
            if (task.taskKey() == null) {
                if (!task.dependencyKeys()
                        .isEmpty()) {
                    errors.add(task.source() + ": taskKey: ключ обязателен для задачи со связями");
                }
            } else if (tasksByKey.putIfAbsent(task.taskKey(), task) != null) {
                errors.add(task.source() + ": taskKey: повторяющийся ключ " + task.taskKey());
            }
        }
        for (ImportedTask task : tasks) {
            Set<String> uniqueKeys = new HashSet<>();
            for (String key : task.dependencyKeys()) {
                if (!tasksByKey.containsKey(key)) {
                    errors.add(
                            task.source() + ": dependencyKeys: задача " + key
                                    + " отсутствует в файле"
                    );
                } else if (key.equals(task.taskKey())) {
                    errors.add(
                            task.source() + ": dependencyKeys: задача не может зависеть от себя"
                    );
                }
                if (!uniqueKeys.add(key)) {
                    errors.add(task.source() + ": dependencyKeys: повторяющаяся связь с " + key);
                }
            }
        }
        if (!errors.isEmpty()) {
            return;
        }

        // Последовательно исключаем задачи без оставшихся предшественников.
        // Если исключить все задачи нельзя, в файле есть цикл.
        Map<String, Integer> remaining = new LinkedHashMap<>();
        Map<String, List<String>> dependents = new HashMap<>();
        var ready = new ArrayDeque<String>();
        for (ImportedTask task : tasksByKey.values()) {
            remaining.put(
                    task.taskKey(), task.dependencyKeys()
                            .size()
            );
            if (task.dependencyKeys()
                    .isEmpty()) {
                ready.add(task.taskKey());
            }
            for (String dependency : task.dependencyKeys()) {
                dependents.computeIfAbsent(dependency, key -> new ArrayList<>())
                        .add(task.taskKey());
            }
        }
        while (!ready.isEmpty()) {
            for (String key : dependents.getOrDefault(ready.remove(), List.of())) {
                int count = remaining.get(key) - 1;
                remaining.put(key, count);
                if (count == 0) {
                    ready.add(key);
                }
            }
        }
        String cycleKey = remaining.entrySet()
                .stream()
                .filter(entry -> entry.getValue() > 0)
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse(null);
        if (cycleKey != null) {
            // Находим повторный ключ, чтобы указать строку именно циклической задачи.
            Set<String> path = new HashSet<>();
            while (path.add(cycleKey)) {
                cycleKey = tasksByKey.get(cycleKey)
                        .dependencyKeys()
                        .stream()
                        .filter(key -> remaining.get(key) > 0)
                        .findFirst()
                        .orElseThrow();
            }
            errors.add(
                    tasksByKey.get(cycleKey)
                            .source() + ": dependencyKeys: обнаружен цикл зависимостей у "
                            + cycleKey
            );
        }
    }

    private void field(
            Element root,
            String name,
            Object value
    ) {
        Element element = root.getOwnerDocument()
                .createElement(name);
        if (value == null) {
            element.setAttributeNS(XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI, "xsi:nil", "true");
        } else {
            element.setTextContent(value.toString());
        }
        root.appendChild(element);
    }

    private String message(
            ImportedTask task,
            String field
    ) {
        return switch (field) {
            case "ownerUserId" -> task.ownerUserId() == null
                    ? "Владелец задачи обязателен"
                    : "Идентификатор пользователя должен быть положительным";
            case "name" -> task.name() == null || task.name()
                    .isBlank()
                            ? "Название не должно быть пустым"
                            : "Название должно содержать не больше 255 символов";
            case "description" -> "Описание должно содержать не больше 5000 символов";
            case "priority" -> task.priority() == null
                    ? "Приоритет обязателен"
                    : "Приоритет должен быть от 0 до 10";
            case "deadline" -> "Дедлайн должен быть датой ISO 8601 с часовым поясом";
            case "estimatedDurationMinutes" ->
                "Длительность должна быть положительным числом минут";
            case "taskKey", "dependencyKeys" ->
                "Ключ должен содержать английские буквы, цифры или символы . _ -";
            default -> "Задача не соответствует схеме";
        };
    }
}
