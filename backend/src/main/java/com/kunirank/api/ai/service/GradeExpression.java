package com.kunirank.api.ai.service;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.regex.Pattern;

/** Parses a single explicit high-school grade. No estimates from bands, scores or years. */
final class GradeExpression {
    private static final String VALUE = "\\d+(?:\\.\\d+)?";
    private static final String ADMISSION = "(?:수시(?:모집)?|(?:학생부 ?)?(?:교과|종합)|학종)(?: ?전형)?";
    private static final String LABEL = "(?:내 ?신(?: ?평균)?(?: ?등급)?|평균(?: ?등급)?|등급)";
    private static final String PARTICLE = " ?(?:은|는|이|가|으로|로)? ?[:=]? ?";
    private static final String ENDING = "(?:으로|로|이면|면|이라면|라면|인데|이야|야|입니다|이에요|예요|이요|은|는|요|일 ?때|정도)";
    private static final Pattern JUST_GRADE = Pattern.compile(
            "(?:(?:아니)+[,!]? ?)?(?:" + ADMISSION + PARTICLE + ")?(?:" + LABEL + PARTICLE + ")?"
            + VALUE + "(?: ?(?:등급|내신|수시))? ?" + ENDING + "?[!?\\.]*");
    private static final Pattern PREFIX = Pattern.compile("(?:내 ?신(?: ?평균)?|등급)" + PARTICLE + "$");
    private static final Pattern SHORTHAND = Pattern.compile("(?:" + ADMISSION + "|평균)" + PARTICLE + "$");
    private static final Pattern SUFFIX = Pattern.compile("^ ?(?:등급(?! ?제)|내신)");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\d.])" + VALUE + "(?!\\d|\\.\\d)");
    // A counter must end at a boundary. 명지대, 일반전형 and 합격 are not 명, 일 or 합.
    private static final Pattern NON_GRADE_UNIT = Pattern.compile(
            "^ ?(?:대 ?\\d|:|%|등급 ?제|학년|년도|학기|학점|과목|단계|순위|배수|지망|번째|"
            + "(?:차|명|개|위|년|월|일(?! ?때| ?경우)|점|합|배|회|곳|건|번|장)"
            + "(?=$|[ ,!?\\d.]|만|씩|은|는|을|를|이상|이하|까지|부터|정도|모집|전형|합격))");
    // A bare decimal is common in a search like "부산 컴공 2.8". Ignore it if another
    // metric or date could explain the number. A labelled grade can still coexist.
    private static final Pattern OTHER_METRIC = Pattern.compile(
            "경쟁 ?[률율]|지원 ?[률율]|비율|배수|배점|학점|점수|환산|만점|평점|[Gg][Pp][Aa]|"
            + "백분위|표준점수|점 ?컷|퍼센트|일정|접수|마감|발표|기간|날짜|\\d ?(?:대|:) ?\\d");
    private static final Pattern WORD_END = Pattern.compile("^(?:$|[ ,!?\\.]|" + ENDING + "|인 |기준)");
    private static final Pattern BAND = Pattern.compile(
            "(?:등급|\\d ?점?) ?(?:초반|중반|후반|대(?! ?\\d)(?:인데|로|에서|쯤|정도| |$|[!?]))");
    private static final Pattern OPEN_RANGE = Pattern.compile("^ ?(?:등급 ?)?(?:이상|이하|미만|초과)");
    private static final Pattern PAIR = Pattern.compile(
            "(?<![\\d.])\\d(?:\\.\\d+)? ?(?:등급 ?)?(?:[~∼–—/\\-]|부터|에서|또는|혹은|이나|,| ) ?"
            + "\\d(?:\\.\\d+)?(?![\\d.]| ?(?:명|개|차|학년|학기|월|일|위|%|등급 ?제))");
    private static final Pattern YEAR = Pattern.compile("20\\d\\d");
    private static final Pattern DECIMAL = Pattern.compile("(?<=\\d) ?(?:점|\\.) ?(?=\\d)");
    private static final Pattern VALID = Pattern.compile("[1-9](?:\\.\\d{1,2})?");
    private static final String RANGE_ERROR = "등급대 대신 정확한 평균등급을 알려주세요. 예: 내신 3.25등급";

    private GradeExpression() {}

    static boolean gradeOnly(String question) {
        return JUST_GRADE.matcher(normalize(question)).matches();
    }

    static BigDecimal parse(String question, boolean required) {
        String text = normalize(question);
        boolean otherMetric = OTHER_METRIC.matcher(text).find();
        boolean gradeContext = !otherMetric || text.contains("내신") || text.contains("등급");
        if (BAND.matcher(text).find() || (gradeContext && PAIR.matcher(text).find()))
            throw new IllegalArgumentException(RANGE_ERROR);

        BigDecimal result = null;
        var numbers = NUMBER.matcher(text);
        while (numbers.find()) {
            String token = numbers.group();
            if (YEAR.matcher(token).matches()) continue;
            String before = text.substring(0, numbers.start());
            String after = text.substring(numbers.end());
            if (NON_GRADE_UNIT.matcher(after).find()) continue;
            boolean labelled = SUFFIX.matcher(after).find() || PREFIX.matcher(before).find();
            if (!labelled && (otherMetric || !(SHORTHAND.matcher(before).find()
                    || bareDecimal(token, text, before, after)))) continue;
            if (OPEN_RANGE.matcher(after).find()) throw new IllegalArgumentException(RANGE_ERROR);
            if (!VALID.matcher(token).matches() || before.endsWith("-"))
                throw new IllegalArgumentException("내신 평균등급은 1.00~9.00 범위에서 소수 둘째 자리까지 입력해 주세요.");
            BigDecimal grade = new BigDecimal(token);
            if (grade.compareTo(BigDecimal.valueOf(9)) > 0)
                throw new IllegalArgumentException("내신 평균등급은 1.00~9.00 범위로 입력해 주세요.");
            if (result != null && result.compareTo(grade) != 0)
                throw new IllegalArgumentException("여러 내신 등급이 입력되었습니다. 비교할 본인의 평균등급 하나만 알려주세요.");
            if (result == null) result = grade;
        }
        if (required && result == null)
            throw new IllegalArgumentException("내신 평균등급을 알려주세요. 예: 내신 3.25등급 서울 간호학과");
        return result;
    }

    private static boolean bareDecimal(String token, String text, String before, String after) {
        return token.contains(".") && WORD_END.matcher(after).find()
                && (before.isEmpty() || before.endsWith(" ") || before.endsWith(",") || JUST_GRADE.matcher(text).matches());
    }

    private static String normalize(String question) {
        String text = Normalizer.normalize(question, Normalizer.Form.NFKC).strip().replaceAll("\\s+", " ");
        return DECIMAL.matcher(text).replaceAll(".");
    }
}
