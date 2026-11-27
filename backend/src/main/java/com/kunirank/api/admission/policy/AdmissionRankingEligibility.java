package com.kunirank.api.admission.policy;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/** Evidence-scoped reflection-method review. Never deletes or filters source data. */
public final class AdmissionRankingEligibility {
    private AdmissionRankingEligibility() {}
    public record Rule(String id, String university, int year, String phase, String scope, String reason, String sourceUrl) {}

    private static final List<Rule> RULES = buildRules();

    private static List<Rule> buildRules() {
        List<Rule> list = new ArrayList<>();
        for (AdmissionCriteriaCatalog.Entry e : AdmissionCriteriaCatalog.all()) {
            if (e.susiSelectiveHold() && e.susiHoldReason() != null) {
                String scope = "대구한의대학교".equals(e.university())
                        ? "학생부교과 전형 (한의예과 제외)"
                        : "학생부교과 전형";
                String ruleSuffix = e.unvCd() != null && !e.unvCd().isBlank() ? e.unvCd() : String.valueOf(e.universityId());
                list.add(new Rule(
                        "adiga-susi-" + ruleSuffix,
                        e.university(),
                        e.year(),
                        "SUSI",
                        scope,
                        e.susiHoldReason(),
                        e.sourceUrl() != null ? e.sourceUrl() : (e.resultsPageUrl() != null ? e.resultsPageUrl() : "")
                ));
            }
            if (e.jeongsiSelectiveHold() && e.jeongsiHoldReason() != null) {
                String ruleSuffix = e.unvCd() != null && !e.unvCd().isBlank() ? e.unvCd() : String.valueOf(e.universityId());
                String scope = switch (e.university()) {
                    case "신한대학교", "신한대학교 동두천캠퍼스" -> "수능 일반전형Ⅰ만 (Ⅱ·Ⅲ 제외)";
                    case "세명대학교" -> "수능 전형 중 간호·임상병리·한의예 모집단위 제외";
                    case "한라대학교" -> "일반학생 수능 전형";
                    case "건국대학교 글로컬캠퍼스" -> "수능 전형 중 의예과 제외";
                    default -> "수능 위주 일반 전형";
                };
                list.add(new Rule(
                        "adiga-jeongsi-" + ruleSuffix,
                        e.university(),
                        e.year(),
                        "JEONGSI",
                        scope,
                        e.jeongsiHoldReason(),
                        e.sourceUrl() != null ? e.sourceUrl() : (e.resultsPageUrl() != null ? e.resultsPageUrl() : "")
                ));
            }
        }
        return List.copyOf(list);
    }

    public static List<Rule> rules(int year, String phase) {
        return RULES.stream().filter(r -> r.year() == year && r.phase().equals(phase)).toList();
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKC).replaceAll("\\s+", "");
    }

    public static boolean reviewed(int year, String university, String phase, String category) {
        return rules(year, phase).stream().anyMatch(r -> r.university().equals(university))
                && ("SUSI".equals(phase) ? "학생부교과".equals(category) : "수능".equals(category));
    }

    /** true=confirmed selective reflection, false=confirmed other method, null=not established. */
    public static Boolean restricted(int year, String university, String phase, String category, String selection, String unit) {
        if (!reviewed(year, university, phase, category)) return null;
        String unitNorm = normalize(unit);
        if ("SUSI".equals(phase)) {
            if ("대구한의대학교".equals(university) && unitNorm.contains("한의")) return false;
            return true;
        }
        if ("세명대학교".equals(university)) {
            return !(unitNorm.contains("간호") || unitNorm.contains("임상병리") || unitNorm.contains("한의"));
        }
        if ("건국대학교 글로컬캠퍼스".equals(university)) {
            return !unitNorm.contains("의예");
        }
        // Roman I must never match II/III. A generic '일반전형' is insufficient evidence for Shinhan.
        if ("신한대학교".equals(university) || "신한대학교 동두천캠퍼스".equals(university)) {
            String name = normalize(selection + " " + unit);
            if (name.matches(".*일반전형(?:I|1)(?!I|[0-9]).*")) return true;
            if (name.matches(".*일반전형(?:II|III|2|3)(?!I|[0-9]).*")) return false;
            return null;
        }
        if ("한라대학교".equals(university)) {
            return normalize(selection).contains("일반학생") ? true : null;
        }
        return true;
    }
}
