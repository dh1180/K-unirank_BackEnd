package com.kunirank.api.admission.service;

import com.kunirank.api.admission.dto.AdmissionMetricResponse;
import com.kunirank.api.admission.entity.AdmissionResult;
import com.kunirank.api.admission.policy.AdmissionResultPolicy;
import com.kunirank.api.admission.repository.AdmissionResultRepository;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.data.jpa.domain.Specification;

/** Compare a single public result on either side. Unit IDs also bind the campus. */
final class PreviousAdmission {
    private PreviousAdmission() {}

    private static final Pattern SPACES = Pattern.compile("(?U)\\s+");

    private static String compact(String value) {
        return value == null ? "" : SPACES.matcher(value).replaceAll("");
    }

    private record Key(int year, Long university, Long unit, String phase,
                       String category, String name, String group) {
        static Key of(AdmissionResult row, int year) {
            String category = compact(row.getSelectionCategory());
            if (category.equals("학생부교과전형")) category="학생부교과";
            if (category.equals("학생부종합전형")) category="학생부종합";
            String name = compact(row.getSelectionName());
            // Some tables repeat the exact category as a heading around the track.
            if (!category.isEmpty() && name.startsWith(category + "(") && name.endsWith(")")) {
                name = name.substring(category.length() + 1, name.length() - 1);
            }
            if (name.equals("지역균형전형")) name="지역균형";
            String group=compact(row.getRecruitmentGroup());
            if ("SUSI".equals(row.getPhase()) && "수시".equals(group)) group="";
            return new Key(year, row.getUniversity().getId(), row.getUnit().getId(), row.getPhase(),
                    category, name, group);
        }
    }

    static Map<Long, Long> pairs(AdmissionResultRepository repository, List<AdmissionResult> page, Set<Long> uniqueCurrent) {
        Set<Long> units = new HashSet<>();
        Set<Integer> years = new HashSet<>();
        for (var row : page) {
            if (row.getAdmissionYear() <= 2025) continue;
            units.add(row.getUnit().getId());
            years.add(row.getAdmissionYear());
            years.add(row.getAdmissionYear() - 1);
        }
        if (units.isEmpty()) return Map.of();

        // Check uniqueness outside page boundaries and outside the text filter.
        Specification<AdmissionResult> candidates = AdmissionResultPolicy.visible()
                .and(AdmissionResultPolicy.hasPublicMetric())
                .and((root, query, cb) -> cb.and(root.get("unit").get("id").in(units),
                        root.get("admissionYear").in(years)));
        var groups = repository.findAll(candidates).stream()
                .collect(Collectors.groupingBy(r -> Key.of(r, r.getAdmissionYear())));
        var pairs = new HashMap<Long, Long>();
        for (var row : page) {
            int year = row.getAdmissionYear();
            if (year <= 2025) continue;
            Key key = Key.of(row, year);
            // Unlabelled four-year tracks do not identify a comparable selection.
            if (key.name().isEmpty() && (!"PROCOLLEGE".equals(row.getSource().getSourceType())
                    || key.category().isEmpty() || key.group().isEmpty())) continue;
            var current = groups.getOrDefault(key, List.of());
            var prior = groups.getOrDefault(Key.of(row, year - 1), List.of());
            if (current.size() == 1 && current.getFirst().getId().equals(row.getId())) {
                uniqueCurrent.add(row.getId());
                if (prior.size()==1) pairs.put(row.getId(), prior.getFirst().getId());
            }
        }
        return pairs;
    }

    static List<AdmissionMetricResponse> compare(List<AdmissionMetricResponse> current,
                                                 List<AdmissionMetricResponse> prior) {
        if (prior.isEmpty()) return current;
        return current.stream().map(m -> {
            // Converted scores may have different maxima or weighting across years.
            if (!("등급".equals(m.unit()) || "백분위".equals(m.unit())) ||
                    m.code().contains("STDDEV") || m.code().contains("CONVERTED")) return m;
            return prior.stream()
                    .filter(p -> m.code().equals(p.code()) && m.unit().equals(p.unit()))
                    .findFirst()
                    .map(p -> new AdmissionMetricResponse(m.code(), m.unit(), m.value(), p.value()))
                    .orElse(m);
        }).toList();
    }
}
