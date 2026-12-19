package com.kunirank.api.admission.policy;

import com.kunirank.api.admission.policy.OfficialRatioCatalog.Entry;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.kunirank.api.admission.policy.OfficialRatioCatalog.match;

class OfficialRatioCatalogTest {
    private static Entry row(String selection, Integer quota) {
        return new Entry(1, "JEONGSI", "test", selection, quota, new BigDecimal("4.50"));
    }

    @Test void requiresExactSelectionEvenForOneCandidate() {
        var one = List.of(row("나군일반전형", 2));
        assertTrue(match(one, "나군 일반전형", "", 2, null).isPresent());
        assertTrue(match(one, "일반전형", "나군", 2, null).isPresent());
        assertTrue(match(one, "일반전형", "", 2, null).isEmpty());
        assertTrue(match(one, "나군일반", "", 2, null).isEmpty());
        assertTrue(match(one, "나군 농어촌전형", "", 2, null).isEmpty());
        assertTrue(match(one, "나군 일반전형", "가군", 2, null).isEmpty());
        assertTrue(match(List.of(row("", 2)), "", "", 2, null).isEmpty());
    }

    @Test void excludesOtherRoundsConflictingCountsAndSharedQuotas() {
        var first = row("수시1차일반고", 2);
        assertTrue(match(List.of(first), "일반고", "수시2차 · 주간", 2, null).isEmpty());
        assertTrue(match(List.of(first), "일반고", "수시1차", 3, null).isEmpty());
        assertTrue(match(List.of(first), "일반고", "수시1차", null, BigDecimal.TEN).isEmpty());
        assertTrue(match(List.of(first, first), "일반고", "수시1차", 2, null).isEmpty());
        assertTrue(match(List.of(row("공동", null)), "공동", "", null, null).isEmpty());
        assertTrue(OfficialRatioCatalog.find(2026,179L,"JEONGSI","바이오코스메틱학과","다군 농어촌전형","",null,null).isEmpty());
    }
}
