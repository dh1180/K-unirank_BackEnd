package com.kunirank.api.admission.service;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/** Applies only to the default grade comparison, never to the published admissions data. */
final class GradeComparisonSelection {
    private GradeComparisonSelection() {}

    // The Hangul separator ㆍ normalizes to U+119E, which is itself a letter.
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+|\u119e");
    private static final List<String> RESTRICTED = List.of(
            // School background, including the spelling 특성과고교 in source data.
            "특성화고", "특성과고", "특성화교과", "특성화동일계", "특성화계고",
            "특목고", "특수목적고", "마이스터고", "전문계고", "직업계고", "실업계고",
            "농생명계열고", "대안학교", "검정고시출신",
            // Residence, school location and regional selection.
            "농어촌", "농어산촌", "농산어촌", "농어업", "도서벽지", "서해5도", "서해오도",
            "지역인재", "지역균형", "지역교과", "지역전형", "지역종합", "지역학생",
            "지역의료인재", "지역메디바이오", "지역혁신인재", "강원인재", "강원교육인재",
            "광주인재", "전남인재",
            // Opportunity, family and other qualifying circumstances.
            "기초생활", "수급자", "기초수급", "차상위", "저소득", "한부모", "자녀",
            "고른기회", "기회균형", "기회균등", "기회배려", "교육기회", "사회통합",
            "사회배려", "배려대상", "사회적배려", "사회기여", "사회공헌", "경제배려",
            "보훈", "유공자", "특수교육", "장애", "자립지원", "북한이탈", "새터민",
            "재외국민", "외국인", "다문화", "서강가치", "이웃사랑", "한림케어", "고운사회",
            // Career, age and contract requirements.
            "재직", "취업자", "조기취업", "채용조건", "계약학과", "만학", "평생학습",
            "성인학습", "성인전담", "선원경력", "후계농", "영농창업",
            // Explicit special tracks, athletic, military and religious qualifications.
            "특별전형", "특수전형", "정원외", "특기자", "선수출신", "운동선수", "체육특기",
            "실기", "국방", "군사학", "국가안보", "기독", "성직", "수도회", "수도자",
            "신학특별", "크리스천", "교역자", "목회자", "하상바오로", "대건안드레아",
            "종교", "코람데오인재", "특수창의융합인재"
    );

    // An exact label is intentional. A mixed eligibility track such as 지역균형(농어촌)
    // must never get in just because part of its name matches.
    private static final Pattern BALANCE = Pattern.compile(
            "(?:학생부교과(?:전형)?)?지역균형(?:전형)?(?:학교장추천(?:전형)?)?");

    static boolean includes(String selectionName, String special) {
        if ("all".equals(special)) return true;
        String name = SEPARATORS.matcher(Normalizer.normalize(selectionName, Normalizer.Form.NFKC)).replaceAll("");
        if ("balanceOnly".equals(special)) return BALANCE.matcher(name).matches();
        if ("balanced".equals(special) && BALANCE.matcher(name).matches()) return true;
        // Self-nomination does not require a third-party recommendation.
        return !name.replace("자기추천", "").contains("추천")
                && RESTRICTED.stream().noneMatch(name::contains);
    }
}
