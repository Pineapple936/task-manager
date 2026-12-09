package com.team.task_manager.service.algorithm.search;

public class KMPMatcher {
    private final String pattern;
    private final int[] lps;

    public KMPMatcher(
            String pattern
    ) {
        if (pattern == null || pattern.isBlank()) {
            this.pattern = "";
            this.lps = new int[0];
            return;
        }
        this.pattern = pattern.toLowerCase();
        this.lps = prefixFunction(this.pattern);
    }

    public boolean contains(
            String text
    ) {
        if (text == null || text.isBlank() || pattern.isEmpty()) {
            return false;
        }

        String lowerText = text.toLowerCase();
        int i = 0;
        int j = 0;

        while (i < lowerText.length()) {
            if (pattern.charAt(j) == lowerText.charAt(i)) {
                i++;
                j++;
            }
            if (j == pattern.length()) {
                return true;
            } else if (i < lowerText.length() && pattern.charAt(j) != lowerText.charAt(i)) {
                if (j != 0) {
                    j = lps[j - 1];
                } else {
                    i++;
                }
            }
        }
        return false;
    }

    private int[] prefixFunction(
            String pat
    ) {
        int[] lps = new int[pat.length()];
        int len = 0;
        int i = 1;

        while (i < pat.length()) {
            if (pat.charAt(i) == pat.charAt(len)) {
                len++;
                lps[i] = len;
                i++;
            } else {
                if (len != 0) {
                    len = lps[len - 1];
                } else {
                    lps[i] = 0;
                    i++;
                }
            }
        }
        return lps;
    }
}
