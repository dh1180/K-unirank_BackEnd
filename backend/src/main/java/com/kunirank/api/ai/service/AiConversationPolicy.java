package com.kunirank.api.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kunirank.api.ai.dto.AiQuestion;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Carries only bounded search conditions, never a transcript or model instructions. */
@Component
public class AiConversationPolicy {
    private static final Pattern RESET = Pattern.compile("처음부터|새로검색|새질문|(?:^|검색|전체|이전)조건초기화");
    private static final Pattern CLEAR_GRADE = Pattern.compile("(?:등급|내신)(?:조건)?(?:없이|무관|상관없이|초기화)|단순조회");
    private static final Pattern LATEST = Pattern.compile("최신|최근학년도|학년도초기화");
    private static final Pattern CLEAR_REGION = clearCommand("지역");
    private static final Pattern CLEAR_MAJOR = clearCommand("학과|전공");
    private static final Pattern CLEAR_UNIVERSITY = clearCommand("대학교|대학|학교");
    private static final Pattern BUSINESS_DEPARTMENT = Pattern.compile(
            "(?:^|[\\s,·/(]|대|대학교|교과|학종|종합|수시|의)경영학(?:과|전공)");
    private static final Pattern NEAR = Pattern.compile(
            "(?:가까운|비슷한|근처)(?:등급|내신|입결)|(?:내신|등급)(?:에|과|이랑)?(?:가까운|비슷한|근처)");
    private static final Pattern REPLACEMENT = Pattern.compile(
            "^([가-힣A-Za-z0-9]{1,20}대(?:학교|학)?|(?:20)?[0-9]{2}(?:학년도|년도|년)?"
            + "|(?:내신\\s*)?[1-9](?:\\.[0-9]{1,2})?(?:등급)?)"
            + "(?:은|는|을|를|이|가)?\\s*(?:말고|대신|아니고|아니라)\\s*(.+)$", Pattern.DOTALL);
    private final ExplicitQuestionPolicy policy;
    private final ObjectMapper json;
    public AiConversationPolicy(ExplicitQuestionPolicy policy, ObjectMapper json) { this.policy=policy; this.json=json; }
    boolean needsMajorParsing(AiQuestion.Request request, AiQuestion.Filters filters) {
        return request.context() == null && filters.grade() != null && filters.major() == null
                && filters.university() == null && !ExplicitQuestionPolicy.gradeOnly(request.question())
                && !policy.genericGradeSearch(request.question());
    }
    public boolean documents(String q) {
        return q.matches("(?s).*(모집요강|최저|수능.?최저|최저학력|면접|지원.?자격|전형.?방법|제출.?서류|원서.?접수|전형.?일정|반영.?방법).*" );
    }
    public AiQuestion.Filters resolve(AiQuestion.Request request) {
        String q=request.question();
        String compact = q.replaceAll("\\s+", "");
        var context = RESET.matcher(compact).find() ? null : request.context();
        // Guide queries go to the curated document index, never to grade/eligibility inference.
        String parse=documents(q) ? q.replaceAll("수능.?최저|최저학력|면접|지원.?자격|전형.?방법|제출.?서류|원서.?접수|전형.?일정|반영.?방법", "") : q;
        var explicit = parseFollowUp(parse, context);
        BigDecimal grade=explicit.grade()!=null ? explicit.grade() : context==null ? null : context.grade();
        if (CLEAR_GRADE.matcher(compact).find()) grade=null;
        Integer year=explicit.year()!=null ? explicit.year() : context==null ? null : context.year();
        if (explicit.year()==null && LATEST.matcher(compact).find()) year=null;
        String track = context == null || policy.mentionsTrack(parse) ? explicit.track() : context.track();
        // A grade-free lookup uses "all" even if the user never requested it.
        // On the first graded turn, use the new question's range instead.
        String scope = context == null || context.grade() == null || "all".equals(explicit.scope())
                || NEAR.matcher(compact).find()
                ? explicit.scope() : context.scope();
        String region = resolveRegion(parse, compact, explicit.region(), context);
        String major=explicit.major()!=null ? explicit.major() : context==null ? null : context.major();
        String university=explicit.university()!=null ? explicit.university() : context==null ? null : context.university();
        if (explicit.major()==null && CLEAR_MAJOR.matcher(compact).find()) major=null;
        if (explicit.university()==null && CLEAR_UNIVERSITY.matcher(compact).find()) university=null;
        // Keep an exact department request through follow-ups. A bare 경영 remains a broad search.
        if ("경영".equals(explicit.major()) && BUSINESS_DEPARTMENT.matcher(parse).find())
            major = "경영학과";
        String special = specialPreference(request);
        if (special == null)
            special = university != null && !university.isBlank() && !"holistic".equals(track)
                    ? "balanced" : "exclude";
        if(grade==null) scope="all";
        var filters=new AiQuestion.Filters(grade,year,track==null?"student":track,special,
                scope==null?"near":scope,region,major,university,explicit.notes(),request.limit()==null?5:request.limit());
        // Reuse the parser boundary for every field, including client-supplied context.
        var validated=json.valueToTree(filters);
        ((com.fasterxml.jackson.databind.node.ObjectNode)validated).put("grade",grade==null?BigDecimal.ONE:grade);
        try { AiQuestionService.parseFilters(validated); }
        catch(ResponseStatusException ex) { throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"이전 검색 조건을 확인하거나 새 질문을 시작해 주세요."); }
        if(grade==null && major==null && university==null)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"조회할 대학이나 학과를 알려주세요. 예: 항공대 컴공 교과 입결 알려줘");
        return filters;
    }
    private static Pattern clearCommand(String names) {
        return Pattern.compile("(?:전체|모든)(?:" + names + ")|(?:" + names
                + ")(?:조건)?(?:전체|무관|상관없이|초기화)");
    }

    private String resolveRegion(String parse, String compact, String selected, AiQuestion.Context context) {
        // An explicit nationwide search may still exclude regions. Keep that filtered list.
        if (context == null || context.region() == null || compact.contains("전국") || CLEAR_REGION.matcher(compact).find())
            return selected;
        if (selected == null) return context.region();
        if (!policy.relativeRegionExclusion(parse)) return selected;
        // "수도권" followed by "서울 빼고" means 경기/인천, not every other province.
        var remaining = new LinkedHashSet<>(Arrays.asList(context.region().split(",")));
        remaining.retainAll(Arrays.asList(selected.split(",")));
        if (remaining.isEmpty())
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "이전 검색 지역이 모두 제외됩니다. 새로 조회할 지역을 지정해 주세요.");
        return String.join(",", remaining);
    }

    private ExplicitQuestionPolicy.Explicit parseFollowUp(String question, AiQuestion.Context context) {
        var correction = REPLACEMENT.matcher(question.strip());
        if (context == null || !correction.matches()) return policy.read(question, false);
        // Only replace the actual prior condition with an explicit value of the same type.
        // Never reinterpret general university exclusions as a supported query.
        var previous = policy.read(correction.group(1), false);
        String replacement = correction.group(2);
        var next = policy.read(replacement, false);
        if (previous.university() != null && previous.university().equals(context.university())
                && !previous.university().contains(",") && next.university() != null
                && !next.university().contains(",") && !next.university().equals(previous.university()))
            return next;
        if (previous.year() != null && previous.year().equals(context.year())
                && (next.year() != null || LATEST.matcher(replacement).find()))
            return next;
        if (previous.grade() != null && context.grade() != null
                && previous.grade().compareTo(context.grade()) == 0
                && (next.grade() != null || CLEAR_GRADE.matcher(replacement.replaceAll("\\s+", "")).find()))
            return next;
        if (previous.university()!=null || previous.year()!=null || previous.grade()!=null)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "바꿀 대학이나 학년도, 내신을 하나만 직접 입력해 주세요.");
        return policy.read(question, false);
    }
    public static AiQuestion.Context context(AiQuestion.Filters f) {
        return new AiQuestion.Context(f.grade(),f.year(),f.track(),f.special(),f.scope(),f.region(),f.major(),f.university());
    }

    private static String specialPreference(AiQuestion.Request request) {
        String preference = ExplicitQuestionPolicy.requestedSpecial(request.question());
        if (preference != null || request.context() == null || resets(request.question())) return preference;
        return request.context().special();
    }

    static boolean resets(String question) {
        return RESET.matcher(question.replaceAll("\\s+", "")).find();
    }

    static AiQuestion.Context context(AiQuestion.Filters f, AiQuestion.Request request, boolean comparing) {
        // Store explicit choices only so changing schools or tracks can recompute defaults.
        return new AiQuestion.Context(f.grade(),f.year(),f.track(),specialPreference(request),
                f.scope(),f.region(),f.major(),f.university(),comparing);
    }
}
