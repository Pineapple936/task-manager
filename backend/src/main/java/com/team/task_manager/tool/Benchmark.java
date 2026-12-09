package com.team.task_manager.tool;

import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.service.task.TaskSorter;
import com.team.task_manager.service.task.TaskFilter;
import com.team.task_manager.service.task.entity.filter.TaskFilterCriteria;
import com.team.task_manager.service.task.entity.sort.SortAlgorithm;
import com.team.task_manager.service.task.entity.sort.SortDirection;
import com.team.task_manager.service.task.entity.sort.TaskSortField;
import com.team.task_manager.service.algorithm.tree.BinarySearchTree;
import com.team.task_manager.service.algorithm.search.KMPMatcher;
import com.team.task_manager.jooq.generated.enums.TaskStatus;

import java.util.Map;
import java.util.Set;
import java.util.List;
import java.util.Random;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.time.OffsetDateTime;
import java.util.stream.Collectors;

public class Benchmark {
    private static final int[] SIZES = {100, 500, 1000, 5000, 10000, 50000};
    private static final int TOP_N = 10;
    private static final Comparator<TaskDto> expectedComparator = Comparator
            .comparing(TaskDto::priority, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(TaskDto::deadline, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(TaskDto::id, Comparator.nullsLast(Comparator.naturalOrder()));
    public static void main(
            String[] args
    ) {
        for (int size : SIZES) {
            System.out.println("\n--------------------------------------------------");
            System.out.println("Размер входных данных: " + size + " задач");
            System.out.println("--------------------------------------------------");

            String[] datasetNames = {"Случайный", "Отсортированный", "Обратный",
                    "Одинаковые приоритеты"};
            for (int i = 0; i < 4; i++) {
                boolean isSorted = (i == 1);
                boolean isReversed = (i == 2);
                boolean isIdentical = (i == 3);

                System.out.println("\n--- Набор данных: " + datasetNames[i] + " ---");
                List<TaskDto> tasks = generateTasks(size, isSorted, isReversed, isIdentical);

                benchmarkSort(tasks);

                List<TaskDto> sortTopN = benchmarkTopNBySort(tasks);
                List<TaskDto> bstTopN = benchmarkTopNByBST(tasks);
                checkTopNMatch(sortTopN, bstTopN, datasetNames[i]);
            }

            System.out.println("\n--- Алгоритмы поиска ---");
            List<TaskDto> searchTasks = generateTasks(size, false, false, false);
            benchmarkSearch(searchTasks);

            System.out.println("\n--- Фильтрация ---");
            benchmarkFilter(searchTasks);
        }
    }

    private static void benchmarkSort(
            List<TaskDto> tasks
    ) {
        TaskSorter sorter = new TaskSorter();

        runAndCheck(
                "QuickSort", tasks,
                () -> sorter.sort(
                        tasks, SortAlgorithm.QUICK, TaskSortField.PRIORITY, SortDirection.DESC
                )
        );

        runAndCheck(
                "MergeSort", tasks,
                () -> sorter.sort(
                        tasks, SortAlgorithm.MERGE, TaskSortField.PRIORITY, SortDirection.DESC
                )
        );

        runAndCheck(
                "InsertionSort", tasks,
                () -> sorter.sort(
                        tasks, SortAlgorithm.INSERTION, TaskSortField.PRIORITY, SortDirection.DESC
                )
        );
    }

    private static List<TaskDto> benchmarkTopNBySort(
            List<TaskDto> tasks
    ) {
        TaskSorter sorter = new TaskSorter();
        long start = System.nanoTime();
        List<TaskDto> sorted = sorter
                .sort(tasks, SortAlgorithm.QUICK, TaskSortField.PRIORITY, SortDirection.DESC);
        List<TaskDto> topN = sorted.subList(0, Math.min(TOP_N, sorted.size()));
        long end = System.nanoTime();

        System.out.printf("  %-25s: %6.2f мс%n", "Top-N (QuickSort)", (end - start) / 1_000_000.0);

        return new ArrayList<>(topN);
    }

    private static List<TaskDto> benchmarkTopNByBST(
            List<TaskDto> tasks
    ) {
        Comparator<TaskDto> bstComparator = Comparator
                .comparing(TaskDto::priority, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(TaskDto::deadline, Comparator.nullsFirst(Comparator.reverseOrder()))
                .thenComparing(TaskDto::id, Comparator.nullsFirst(Comparator.reverseOrder()));
        BinarySearchTree<TaskDto> bst = new BinarySearchTree<>(bstComparator);

        long startInsert = System.nanoTime();
        for (TaskDto task : tasks) {
            bst.insert(task);
        }
        long endInsert = System.nanoTime();

        long startSearch = System.nanoTime();
        List<TaskDto> topN = bst.getTopN(TOP_N);
        long endSearch = System.nanoTime();

        System.out.printf(
                "Вставка: %6.2f мс | Выборка Top-%d: %6.2f мс | Итого: %6.2f мс%n",
                (endInsert - startInsert) / 1_000_000.0, TOP_N,
                (endSearch - startSearch) / 1_000_000.0, (endSearch - startInsert) / 1_000_000.0
        );

        return topN;
    }

    private static void benchmarkSearch(
            List<TaskDto> tasks
    ) {
        String existQuery = "Task " + (tasks.size() / 2);

        long startKmpBuild = System.nanoTime();
        KMPMatcher kmpMatcher = new KMPMatcher(existQuery);
        long endKmpBuild = System.nanoTime();

        long startKmpSearch = System.nanoTime();
        List<TaskDto> kmpResult = new ArrayList<>();
        for (TaskDto task : tasks) {
            if (kmpMatcher.contains(task.name())) {
                kmpResult.add(task);
            }
        }
        long endKmpSearch = System.nanoTime();

        System.out.printf(
                "  %-25s: %6.2f мс%n", "KMP (Построение таблицы)",
                (endKmpBuild - startKmpBuild) / 1_000_000.0
        );
        System.out.printf(
                "  %-25s: %6.2f мс%n", "KMP (Поиск по N задачам)",
                (endKmpSearch - startKmpSearch) / 1_000_000.0
        );

        List<Long> expectedIds = tasks.stream()
                .filter(
                        t -> t.name()
                                .contains(existQuery)
                )
                .map(TaskDto::id)
                .toList();

        Set<Long> actualIds = kmpResult.stream()
                .map(TaskDto::id)
                .collect(Collectors.toSet());

        if (actualIds.size() != expectedIds.size() || !actualIds.containsAll(expectedIds)) {
            throw new IllegalStateException(
                    "ОШИБКА: КМП нашел неверное количество задач! Ожидалось: " + expectedIds.size()
                            + ", Найдено: " + actualIds.size()
            );
        }
    }

    private static void benchmarkFilter(
            List<TaskDto> tasks
    ) {
        TaskFilter filter = new TaskFilter();
        TaskFilterCriteria criteria = new TaskFilterCriteria(
                null,
                5,
                null,
                null
        );

        List<Long> expectedIds = tasks.stream()
                .filter(t -> t.priority() == 5)
                .map(TaskDto::id)
                .toList();

        long start = System.nanoTime();
        List<TaskDto> filtered = filter.filter(tasks, criteria);
        long end = System.nanoTime();

        System.out.printf(
                "  %-25s: %6.2f мс%n", "TaskFilter (приоритет=5)", (end - start) / 1_000_000.0
        );

        Set<Long> uniqueIds = new HashSet<>();
        for (TaskDto task : filtered) {
            if (task.priority() != 5) {
                throw new RuntimeException(
                        "ОШИБКА: Фильтр вернул задачу с приоритетом " + task.priority()
                );
            }
            if (!uniqueIds.add(task.id())) {
                throw new RuntimeException("ОШИБКА: Фильтр вернул дубликат задачи!");
            }
        }

        if (!uniqueIds.equals(new HashSet<>(expectedIds))) {
            throw new IllegalStateException(
                    "TaskFilter: не все задачи с priority=5 вернулись (ожидалось "
                            + expectedIds.size() + ", получено " + uniqueIds.size() + ")"
            );
        }
    }

    private static void runAndCheck(
            String name,
            List<TaskDto> originalTasks,
            java.util.function.Supplier<List<TaskDto>> action
    ) {
        long start = System.nanoTime();
        List<TaskDto> result = action.get();
        long end = System.nanoTime();

        if (result.size() != originalTasks.size()) {
            throw new IllegalStateException(
                    name + ": размер результата (" + result.size()
                            + ") != размер исходного списка (" + originalTasks.size() + ")"
            );
        }

        Map<Long, Long> originalIdCounts = originalTasks.stream()
                .collect(Collectors.groupingBy(TaskDto::id, Collectors.counting()));
        Map<Long, Long> resultIdCounts = result.stream()
                .collect(Collectors.groupingBy(TaskDto::id, Collectors.counting()));
        if (!originalIdCounts.equals(resultIdCounts)) {
            throw new IllegalStateException(
                    name + ": состав ID не совпадает (возможны дубли или потери)"
            );
        }

        for (int i = 0; i < result.size() - 1; i++) {
            if (expectedComparator.compare(result.get(i), result.get(i + 1)) > 0) {
                throw new RuntimeException(
                        "ОШИБКА: " + name + " вернул неправильный порядок на индексе " + i
                );
            }
        }

        System.out.printf("%s: %6.2f мс%n", name, (end - start) / 1_000_000.0);
    }

    private static void checkTopNMatch(
            List<TaskDto> sortTopN,
            List<TaskDto> bstTopN,
            String datasetName
    ) {
        if (sortTopN.size() != bstTopN.size()) {
            throw new RuntimeException("ОШИБКА Top-N [" + datasetName + "]: разный размер!");
        }

        for (int i = 0; i < sortTopN.size(); i++) {
            if (!sortTopN.get(i)
                    .id()
                    .equals(
                            bstTopN.get(i)
                                    .id()
                    )) {
                throw new RuntimeException(
                        "ОШИБКА Top-N [" + datasetName
                                + "]: результаты Sort и BST не совпадают на индексе " + i
                );
            }
        }
    }

    private static List<TaskDto> generateTasks(
            int count,
            boolean isSorted,
            boolean isReversed,
            boolean isIdentical
    ) {
        List<TaskDto> tasks = new ArrayList<>();
        Random random = new Random(42);
        OffsetDateTime now = OffsetDateTime.now();

        for (int i = 0; i < count; i++) {
            int priority;
            OffsetDateTime deadline;

            if (isIdentical) {
                priority = 5;
                deadline = now;
            } else {
                priority = random.nextInt(11);
                deadline = now.plusDays(random.nextInt(30));
            }

            TaskDto task = new TaskDto(
                    (long) i,
                    1L,
                    "Task " + i,
                    "Description",
                    priority,
                    TaskStatus.planned,
                    deadline,
                    now,
                    now,
                    List.of()
            );
            tasks.add(task);
        }

        if (isSorted) {
            tasks.sort(expectedComparator);
        } else if (isReversed) {
            tasks.sort(expectedComparator.reversed());
        }

        return tasks;
    }
}
