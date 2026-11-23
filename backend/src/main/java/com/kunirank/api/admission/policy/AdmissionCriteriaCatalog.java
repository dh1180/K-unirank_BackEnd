package com.kunirank.api.admission.policy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * Immutable catalog of 2026 official ADIGA admission reflection criteria,
 * CSAT minimums, and selective-reflection hold flags for 206 four-year universities.
 */
public final class AdmissionCriteriaCatalog {
    public record Entry(
            long universityId,
            String university,
            int year,
            String unvCd,
            String sourceUrl,
            String csatMinimum,
            String susiReflection,
            String jeongsiReflection,
            boolean susiSelectiveHold,
            String susiHoldReason,
            boolean jeongsiSelectiveHold,
            String jeongsiHoldReason
    ) {}

    private static final List<Entry> ENTRIES = load();
    private static final Map<Long, Entry> BY_ID;
    private static final Map<String, Entry> BY_NAME;

    static {
        Map<Long, Entry> byId = new HashMap<>();
        Map<String, Entry> byName = new HashMap<>();
        for (Entry e : ENTRIES) {
            byId.put(e.universityId(), e);
            byName.put(e.university(), e);
        }
        BY_ID = Collections.unmodifiableMap(byId);
        BY_NAME = Collections.unmodifiableMap(byName);
    }

    private AdmissionCriteriaCatalog() {}

    private static List<Entry> load() {
        try (InputStream in = AdmissionCriteriaCatalog.class.getResourceAsStream("/adiga-admission-criteria-2026.json")) {
            if (in == null) return List.of();
            ObjectMapper mapper = new ObjectMapper();
            return List.copyOf(mapper.readValue(in, new TypeReference<List<Entry>>() {}));
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load adiga-admission-criteria-2026.json", ex);
        }
    }

    public static List<Entry> all() {
        return ENTRIES;
    }

    public static Optional<Entry> findByUniversityId(Long universityId) {
        if (universityId == null) return Optional.empty();
        return Optional.ofNullable(BY_ID.get(universityId));
    }

    public static Optional<Entry> findByUniversityName(String name) {
        if (name == null) return Optional.empty();
        return Optional.ofNullable(BY_NAME.get(name));
    }
}
