package com.kunirank.api.admission.policy;

import java.text.Normalizer;
import java.util.List;

/** Evidence-scoped reflection-method review. Never deletes or filters source data. */
public final class AdmissionRankingEligibility {
    private AdmissionRankingEligibility() {}
    public record Rule(String id,String university,int year,String phase,String scope,String reason,String sourceUrl) {}
    private static final String ADIGA="https://www.adiga.kr/ucp/uvt/uni/univDetailSelection.do?menuId=PCUVTINF2000&searchSyr=2026&unvCd=";
    private static final List<Rule> RULES=List.of(
        new Rule("shinhan-csat-two","신한대학교",2026,"JEONGSI","수능 일반전형Ⅰ만 (Ⅱ·Ⅲ 제외)","수능 2영역 선택 반영",ADIGA+"0002800"),
        new Rule("shinhan-school-selected","신한대학교",2026,"SUSI","학생부교과 전형","우수 10과목 선택 반영",ADIGA+"0002800"),
        new Rule("shinhan-dongducheon-csat-two","신한대학교 동두천캠퍼스",2026,"JEONGSI","수능 일반전형Ⅰ만 (Ⅱ·Ⅲ 제외)","수능 2영역 선택 반영",ADIGA+"0002712"),
        new Rule("shinhan-dongducheon-school-selected","신한대학교 동두천캠퍼스",2026,"SUSI","학생부교과 전형","우수 10과목 선택 반영",ADIGA+"0002712"),
        new Rule("semyung-csat-two","세명대학교",2026,"JEONGSI","수능 전형 중 간호·임상병리·한의예 모집단위 제외","수능 우수 2영역·과목 선택 반영",ADIGA+"0000137"),
        new Rule("semyung-school-selected","세명대학교",2026,"SUSI","학생부교과 전형 (모집단위별 우수 10·15·20과목)","우수 과목 선택 반영",ADIGA+"0000137"),
        new Rule("sungkyul-school-selected","성결대학교",2026,"SUSI","학생부교과 전형","석차등급 상위 12과목 선택 반영",ADIGA+"0000131"),
        new Rule("halla-csat-two","한라대학교",2026,"JEONGSI","일반학생 수능 전형","수능 우수 2영역·과목 선택 반영",ADIGA+"0000197")
    );
    public static List<Rule> rules(int year,String phase) {
        return RULES.stream().filter(r->r.year()==year && r.phase().equals(phase)).toList();
    }
    private static String normalize(String value) {
        return Normalizer.normalize(value==null?"":value,Normalizer.Form.NFKC).replaceAll("\\s+","");
    }
    public static boolean reviewed(int year,String university,String phase,String category) {
        return rules(year,phase).stream().anyMatch(r->r.university().equals(university))
                && ("SUSI".equals(phase)?"학생부교과".equals(category):"수능".equals(category));
    }
    /** true=confirmed selective reflection, false=confirmed other method, null=not established. */
    public static Boolean restricted(int year,String university,String phase,String category,String selection,String unit) {
        if(!reviewed(year,university,phase,category))return null;
        if("SUSI".equals(phase))return true;
        if("세명대학교".equals(university)) {
            String name=normalize(unit);
            return !(name.contains("간호") || name.contains("임상병리") || name.contains("한의"));
        }
        // Roman I must never match II/III. A generic '일반전형' is insufficient evidence.
        String name=normalize(selection+" "+unit);
        if("한라대학교".equals(university))return normalize(selection).contains("일반학생")?true:null;
        if(name.matches(".*일반전형(?:I|1)(?!I|[0-9]).*"))return true;
        if(name.matches(".*일반전형(?:II|III|2|3)(?!I|[0-9]).*"))return false;
        return null;
    }
}
