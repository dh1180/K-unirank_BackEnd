package com.kunirank.api.ranking;
import com.kunirank.api.admission.policy.AdmissionRankingEligibility;
import com.kunirank.api.ranking.discovery.AdmissionRankingReview;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AdmissionRankingEligibilityTest {
    @Test void strictMajorityHasNoNamedUniversityOrMedicalException() {
        assertFalse(AdmissionRankingReview.majority(0,0));
        assertFalse(AdmissionRankingReview.majority(1,2));
        assertTrue(AdmissionRankingReview.majority(2,3));
        assertTrue(AdmissionRankingReview.majority(1,1));
    }
    @Test void partialReflectionDoesNotBecomeAGenericUniversityBlacklist() {
        assertEquals(true,AdmissionRankingEligibility.restricted(2026,"신한대학교","JEONGSI","수능","일반전형Ⅰ","간호학과"));
        for(String name:new String[]{"일반전형Ⅱ","일반전형Ⅲ","일반전형II","일반전형III"})
            assertEquals(false,AdmissionRankingEligibility.restricted(2026,"신한대학교","JEONGSI","수능",name,"학과"));
        assertNull(AdmissionRankingEligibility.restricted(2026,"신한대학교","JEONGSI","수능","일반전형","학과"));
        assertNull(AdmissionRankingEligibility.restricted(2025,"신한대학교","SUSI","학생부교과","일반전형","학과"));
        assertNull(AdmissionRankingEligibility.restricted(2026,"삼육대학교","SUSI","학생부교과","일반전형","학과"));
        assertNull(AdmissionRankingEligibility.restricted(2026,"신한대학교","SUSI","학생부종합","일반전형","학과"));
    }
    @Test void realSubjectCountDifferencesAffectCountsButDoNotOverrideTheMajority() {
        assertEquals(true,AdmissionRankingEligibility.restricted(2026,"세명대학교","JEONGSI","수능","일반전형","경영학과"));
        assertEquals(false,AdmissionRankingEligibility.restricted(2026,"세명대학교","JEONGSI","수능","일반전형","한의예과"));
        assertEquals(true,AdmissionRankingEligibility.restricted(2026,"세명대학교","SUSI","학생부교과","일반전형","한의예과"));
    }
    @Test void separatelyVerifiedCampusUsesItsOwnEvidence() {
        assertEquals(true,AdmissionRankingEligibility.restricted(2026,"신한대학교 동두천캠퍼스","SUSI","학생부교과","학생부우수자전형","간호학과"));
        assertEquals(false,AdmissionRankingEligibility.restricted(2026,"신한대학교 동두천캠퍼스","JEONGSI","수능","일반전형2","간호학과"));
        assertTrue(AdmissionRankingEligibility.rules(2026,"SUSI").stream().anyMatch(r->r.university().equals("신한대학교 동두천캠퍼스") && r.sourceUrl().endsWith("0002712")));
    }
}
