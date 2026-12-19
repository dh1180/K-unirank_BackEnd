package com.kunirank.api.admission.policy;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.*;

/**
 * Immutable catalog of verified 2026 official recruitment counts and competition rates
 * collected from university admissions offices and official application portals.
 * Used as a non-destructive fallback when a DB row has null quota or competition rate.
 */
public final class OfficialRatioCatalog {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Entry(long u, String p, String un, String sn, Integer q, BigDecimal c) {}

    private record Key(long universityId, String phase, String unitNorm) {}

    private static final Map<Key, List<Entry>> INDEX = load();

    private OfficialRatioCatalog() {}

    private static Map<Key, List<Entry>> load() {
        try (InputStream in = OfficialRatioCatalog.class.getResourceAsStream("/official-2026-ratios.json")) {
            if (in == null) return Map.of();
            ObjectMapper mapper = new ObjectMapper();
            List<Entry> list = mapper.readValue(in, new TypeReference<List<Entry>>() {});
            Map<Key, List<Entry>> map = new HashMap<>();
            for (Entry e : list) {
                map.computeIfAbsent(new Key(e.u(), e.p(), e.un()), k -> new ArrayList<>()).add(e);
            }
            return Collections.unmodifiableMap(map);
        } catch (IOException ex) {
            return Map.of();
        }
    }

    private static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[\\s·・,/\\-()_]", "");
    }

    // A ratio belongs to a specific selection, not just a department. In
    // particular, joint quotas do not imply per-department competition rates.
    public static Optional<Entry> find(int year, Long universityId, String phase, String unitName,
            String selectionName, String group, Integer quota, BigDecimal rate) {
        if (year != 2026 || universityId == null || phase == null || unitName == null) return Optional.empty();
        // Seowon's legacy file contains descriptions in the unit column and
        // applicant counts in the ratio column. Use the published DB rows only.
        if (universityId == 179L) return Optional.empty();
        var candidates = INDEX.getOrDefault(new Key(universityId, phase, norm(unitName)), List.of());
        return match(candidates, selectionName, group, quota, rate);
    }

    static Optional<Entry> match(List<Entry> candidates, String name,
                                 String group, Integer quota, BigDecimal rate) {
        String selection = norm(name);
        if (selection.isBlank()) return Optional.empty();
        String normalizedGroup = norm(group);
        for (String prefix : List.of("수시1차", "수시2차", "가군", "나군", "다군")) {
            if (!normalizedGroup.startsWith(prefix)) continue;
            if (!selection.startsWith(prefix)) selection = prefix + selection;
            break;
        }
        Entry match = null;
        for (Entry e : candidates) {
            String candidate = norm(e.sn()).replaceFirst("^수시([12])(?!차)", "수시$1차");
            if (!selection.equals(candidate)) continue;
            if (match != null) return Optional.empty();
            match = e;
        }
        if (match == null || match.c() == null || match.c().signum() < 0) return Optional.empty();
        if (match.q() == null) {
            // Some junior colleges publish a per-track rate without a quota.
            return "SUSI".equals(match.p()) && rate == null && selection.startsWith("수시")
                    ? Optional.of(match) : Optional.empty();
        }
        if (match.q() <= 0) return Optional.empty();
        if (quota != null && !quota.equals(match.q())) return Optional.empty();
        if (rate != null && rate.compareTo(match.c()) != 0) return Optional.empty();
        return Optional.of(match);
    }
}
