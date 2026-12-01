package com.ag.deprem.service;

import java.util.Locale;

/**
 * Locale-safe Turkish diacritic folding shared between persisted search_text
 * and query-time place filters (H2 + PostgreSQL tr_TR/en_US safe).
 */
public final class TurkishTextNormalizer {

    public static final int MAX_SEARCH_TEXT_LENGTH = 800;
    private static final Locale TR_LOCALE = Locale.forLanguageTag("tr-TR");

    private TurkishTextNormalizer() {
    }

    public static String fold(String str) {
        if (str == null || str.isEmpty()) {
            return "";
        }
        return str.replace('İ', 'i')
                .replace('I', 'i')
                .replace('ı', 'i')
                .replace('Ş', 's')
                .replace('ş', 's')
                .replace('Ğ', 'g')
                .replace('ğ', 'g')
                .replace('Ü', 'u')
                .replace('ü', 'u')
                .replace('Ö', 'o')
                .replace('ö', 'o')
                .replace('Ç', 'c')
                .replace('ç', 'c')
                .toLowerCase(TR_LOCALE)
                .toLowerCase(Locale.ROOT);
    }

    public static String buildSearchText(String locationText, String province, String district) {
        StringBuilder sb = new StringBuilder();
        appendPart(sb, locationText);
        appendPart(sb, province);
        appendPart(sb, district);
        String folded = fold(sb.toString());
        if (folded.length() > MAX_SEARCH_TEXT_LENGTH) {
            return folded.substring(0, MAX_SEARCH_TEXT_LENGTH);
        }
        return folded;
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (part == null || part.isBlank()) {
            return;
        }
        if (!sb.isEmpty()) {
            sb.append(' ');
        }
        sb.append(part.trim());
    }
}
