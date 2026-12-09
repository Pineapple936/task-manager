package com.team.task_manager.service.algorithm.search;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class KMPMatcherTest {
    // Проверяет поиск в начале, середине и конце названия без учёта регистра
    @ParameterizedTest
    @CsvSource(
        {"Подготовить, Подготовить отчёт", "чёт, Подготовить отчёт", "ОТЧЁТ, Подготовить отчёт",
                "Подготовить отчёт, Подготовить отчёт", "ест, тест 1", "ЕСТ, ТЕСТ 1",
                "ест 1, тест 1"}
    )
    void findsSubstringIgnoringCase(
            String query,
            String title
    ) {
        assertTrue(new KMPMatcher(query).contains(title));
    }

    // Проверяет переходы по префиксам при повторяющихся символах
    @Test
    void matchesOverlappingPrefixes() {
        assertTrue(new KMPMatcher("ababac").contains("ababababac"));
        assertFalse(new KMPMatcher("ababac").contains("ababababab"));
    }

    // Проверяет отсутствие совпадений и запрос длиннее текста
    @Test
    void rejectsMissingOrLongerPattern() {
        assertFalse(new KMPMatcher("письмо").contains("Подготовить отчёт"));
        assertFalse(new KMPMatcher("отчётный").contains("отчёт"));
    }

    // Проверяет отсутствие совпадений для пустого или отсутствующего запроса
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsBlankPattern(
            String query
    ) {
        assertFalse(new KMPMatcher(query).contains("Подготовить отчёт"));
    }

    // Проверяет отсутствие совпадений для пустого или отсутствующего текста
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsBlankText(
            String text
    ) {
        assertFalse(new KMPMatcher("отчёт").contains(text));
    }
}
