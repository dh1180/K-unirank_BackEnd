package com.kunirank.api.admission.policy;

import com.kunirank.api.admission.entity.AdmissionMetric;
import com.kunirank.api.admission.entity.AdmissionResult;
import jakarta.persistence.criteria.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/**
 * Policies equivalent to the Django admission filter and grade_cut_quality service.
 * A suspect result is hidden only if BOTH student-grade cuts are exactly 1.0,
 * excluding medical, dental, Korean-medical, pharmacy and veterinary majors.
 * Filtering never mutates the original PostgreSQL rows.
 */
public final class AdmissionResultPolicy {
    private AdmissionResultPolicy() {}

    private static final String[] PROTECTED = {
            "의예", "의학과", "의학부", "의학전공", "의학계열", "의과대학",
            "치의예", "치의학", "치과대학",
            "한의예", "한의학", "한의과대학",
            "약학", "제약학과", "제약학부",
            "수의예", "수의학", "수의과대학"
    };
    public static List<String> protectedMajorMarkers() {return List.of(PROTECTED);}

    public static Specification<AdmissionResult> visible() {
        return (root, query, cb) -> {
            Predicate protectedMajor = cb.disjunction();
            Expression<String> name = cb.lower(root.get("unit").get("name"));
            Expression<String> college = cb.lower(root.get("unit").get("collegeName"));
            for (String term : PROTECTED) {
                protectedMajor = cb.or(protectedMajor,
                        cb.like(name, "%" + term + "%"),
                        cb.like(college, "%" + term + "%"));
            }
            Predicate bothOne = cb.and(
                    metricExists(root, query, cb, "STUDENT_GRADE_50_CUT", true),
                    metricExists(root, query, cb, "STUDENT_GRADE_70_CUT", true)
            );
            return cb.not(cb.and(bothOne, cb.not(protectedMajor)));
        };
    }

    public static Specification<AdmissionResult> hasPublicMetric() {
        return (root, query, cb) -> {
            Subquery<Long> exists = query.subquery(Long.class);
            Root<AdmissionMetric> m = exists.from(AdmissionMetric.class);
            exists.select(m.get("id")).where(
                    cb.equal(m.get("result").get("id"), root.get("id")),
                    AdmissionMetricQuality.predicate(m,cb)
            );
            // Match heldScore in the web client before counting and paging. The
            // unfiltered mode still returns the row so its source remains accessible.
            Predicate candidate = cb.and(
                    cb.equal(root.get("admissionYear"), 2026),
                    root.get("university").get("id").in(36L, 39L),
                    cb.equal(root.get("phase"), "JEONGSI"),
                    cb.or(cb.le(cb.coalesce(root.<Integer>get("recruitmentCount"), 0), 0),
                        cb.and(cb.equal(root.get("university").get("id"), 39L),
                                root.get("selectionName").in("기회균형선발전형","농어촌학생전형","특성화고교졸업자전형"))),
                    cb.le(cb.coalesce(root.<BigDecimal>get("competitionRate"), BigDecimal.ZERO), BigDecimal.ZERO)
            );
            Subquery<Long> other = query.subquery(Long.class);
            Root<AdmissionMetric> metric = other.from(AdmissionMetric.class);
            other.select(metric.get("id")).where(
                    cb.equal(metric.get("result").get("id"), root.get("id")),
                    cb.notEqual(metric.get("value"), BigDecimal.ONE),
                    AdmissionMetricQuality.predicate(metric, cb)
            );
            // Only check the paired placeholder for the two affected schools.
            Predicate held = cb.and(
                    metricExists(root, query, cb, "CSAT_CONVERTED_SCORE_50_CUT", true),
                    metricExists(root, query, cb, "CSAT_CONVERTED_SCORE_70_CUT", true),
                    cb.not(cb.exists(other))
            );
            return cb.and(cb.exists(exists), cb.isFalse(
                    cb.<Boolean>selectCase().when(candidate, held).otherwise(false)));
        };
    }

    private static Predicate metricExists(Root<AdmissionResult> root, CriteriaQuery<?> query,
                                          CriteriaBuilder cb, String code, boolean equalsOne) {
        Subquery<Long> sub = query.subquery(Long.class);
        Root<AdmissionMetric> metric = sub.from(AdmissionMetric.class);
        List<Predicate> conditions = new ArrayList<>();
        conditions.add(cb.equal(metric.get("result").get("id"), root.get("id")));
        conditions.add(cb.equal(metric.get("metricCode"), code));
        if (equalsOne) {
            conditions.add(cb.equal(metric.get("value"), new BigDecimal("1.0")));
        }
        sub.select(metric.get("id")).where(conditions.toArray(Predicate[]::new));
        return cb.exists(sub);
    }

    public static Specification<AdmissionResult> inYear(int year) {
        return (root, query, cb) -> cb.equal(root.get("admissionYear"), year);
    }

    public static Specification<AdmissionResult> inUnit(long unitId) {
        return (root, query, cb) -> cb.equal(root.get("unit").get("id"), unitId);
    }

    /** Match every word in the same result, before year selection, counting and pagination. */
    public static Specification<AdmissionResult> searchable(String raw) {
        if (raw == null || raw.isBlank()) return (root, query, cb) -> cb.conjunction();
        List<String> patterns = java.util.Arrays.stream(raw.toLowerCase(java.util.Locale.ROOT).split("(?U)\\s+"))
                .filter(word -> !word.isEmpty())
                .distinct()
                .map(word -> "%" + word.replace("\\", "\\\\")
                        .replace("%", "\\%")
                        .replace("_", "\\_") + "%")
                .toList();
        return (root, query, cb) -> {
            List<Predicate> words = new ArrayList<>(patterns.size());
            for (String pattern : patterns) {
                words.add(cb.or(
                        cb.like(cb.lower(root.get("university").get("name")), pattern, '\\'),
                        cb.like(cb.lower(root.get("unit").get("name")), pattern, '\\'),
                        cb.like(cb.lower(root.get("selectionName")), pattern, '\\'),
                        cb.like(cb.lower(root.get("selectionCategory")), pattern, '\\')
                ));
            }
            return cb.and(words.toArray(Predicate[]::new));
        };
    }

    public static Specification<AdmissionResult> filtered(String kind, String phase, String track) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.isTrue(root.get("university").get("active")));
            predicates.add(cb.isTrue(root.get("unit").get("active")));

            if ("four".equals(kind) || "college".equals(kind)) {
                // A direct admissions-office document may belong to either school type.
                Path<String> source = root.get("source").get("sourceType");
                Expression<String> type = cb.coalesce(root.get("university").<String>get("universityType"), "");
                Predicate collegeType = cb.or(cb.like(type, "%전문%"), cb.like(type, "%기능%"), cb.like(type, "%전공대학%"));
                Predicate direct = cb.equal(source, "UNIVERSITY");
                predicates.add("college".equals(kind)
                        ? cb.or(cb.equal(source, "PROCOLLEGE"), cb.and(direct, collegeType))
                        : cb.or(cb.equal(source, "ADIGA"), cb.and(direct, cb.not(collegeType))));
            }

            String effectivePhase = phase;
            if ((effectivePhase == null || effectivePhase.isBlank())) {
                if ("student".equals(track) || "holistic".equals(track) || "essay".equals(track)) effectivePhase = "SUSI";
                if ("csat".equals(track)) effectivePhase = "JEONGSI";
            }
            if ("SUSI".equals(effectivePhase) || "JEONGSI".equals(effectivePhase)) {
                predicates.add(cb.equal(root.get("phase"), effectivePhase));
            }

            String cat = "%" + switch (track == null ? "" : track) {
                case "student" -> "교과";
                case "holistic" -> "종합";
                case "csat" -> "수능";
                case "essay" -> "논술";
                case "practical" -> "실기";
                default -> "";
            } + "%";
            if (!"%%".equals(cat)) {
                if ("practical".equals(track)) {
                    predicates.add(cb.or(
                            cb.like(root.get("selectionCategory"), "%실기%"),
                            cb.like(root.get("selectionCategory"), "%실적%"),
                            cb.like(root.get("selectionName"), "%실기%"),
                            cb.like(root.get("selectionName"), "%실적%")
                    ));
                } else {
                    predicates.add(cb.or(
                            cb.like(root.get("selectionCategory"), cat),
                            cb.like(root.get("selectionName"), cat)
                    ));
                }
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
