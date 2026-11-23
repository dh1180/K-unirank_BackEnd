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

    public static Optional<Entry> find(int year, Long universityId, String phase, String unitName, String selectionName) {
        if (year != 2026 || universityId == null || phase == null || unitName == null) return Optional.empty();
        List<Entry> candidates = INDEX.get(new Key(universityId, phase, norm(unitName)));
        if (candidates == null || candidates.isEmpty()) return Optional.empty();
        if (candidates.size() == 1) return Optional.of(candidates.get(0));
        String nsel = norm(selectionName);
        if (!nsel.isEmpty()) {
            for (Entry e : candidates) {
                if (!e.sn().isEmpty() && (nsel.equals(e.sn()) || nsel.contains(e.sn()) || e.sn().contains(nsel))) {
                    return Optional.of(e);
                }
            }
        }
        return Optional.empty();
    }
}
