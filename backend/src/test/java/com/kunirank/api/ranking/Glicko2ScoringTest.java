package com.kunirank.api.ranking;

import com.kunirank.api.ranking.service.Glicko2;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class Glicko2ScoringTest {
    @Test
    void preservesTrueUncertaintyInsteadOfCrushingRdTo150() {
        var fresh = Glicko2.effective(new Glicko2.State(1500, 350, 0.06));
        assertEquals(350, fresh.rd(), 1e-8);
        var after = Glicko2.update(fresh, fresh, 1.0);
        assertTrue(after.rd() > 200 && after.rd() < 350);
    }

    @Test
    void adaptiveCapsConvergeFastEarlyAndStabilizeLate() {
        assertEquals(1532, Glicko2.cappedRating(1500, 1700, 0, 1.0), 1e-8);
        assertEquals(1522, Glicko2.cappedRating(1500, 1700, 12, 1.0), 1e-8);
        assertEquals(1514, Glicko2.cappedRating(1500, 1700, 40, 1.0), 1e-8);
    }

    @Test
    void weightedStepAndSessionFatigueDampenBrigading() {
        assertEquals(260, Glicko2.weightedStep(300, 200, 0.4), 1e-8);
        double first = Glicko2.sessionFatigueWeight(0, 0);
        double repeatedSchool = Glicko2.sessionFatigueWeight(0, 5);
        double repeatedPair = Glicko2.sessionFatigueWeight(1, 1);
        double thirdPair = Glicko2.sessionFatigueWeight(2, 2);
        assertEquals(1.0, first, 1e-8);
        assertTrue(repeatedSchool < first && repeatedSchool >= 0.25);
        assertTrue(repeatedPair < 0.35 && repeatedPair > 0);
        assertEquals(0.0, thirdPair, 1e-8);
    }
}
