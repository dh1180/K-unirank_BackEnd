package com.kunirank.api.ranking.service;

import com.kunirank.api.admission.service.CleanAdmissionAggregates;
import com.kunirank.api.ranking.discovery.AdmissionRankingReview;
import com.kunirank.api.ranking.dto.RankingResponse;
import com.kunirank.api.ranking.entity.RankingBoard;
import com.kunirank.api.ranking.entity.UniversityRating;
import com.kunirank.api.ranking.repository.ComparisonVoteRepository;
import com.kunirank.api.ranking.repository.RankingBoardRepository;
import com.kunirank.api.ranking.repository.UniversityRatingRepository;
import com.kunirank.api.university.entity.University;
import com.kunirank.api.university.repository.UniversityRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RankingQueryService {
    private static final double BASE_RATING = 1500.0;
    private static final double BASE_RD = 350.0;
    private static final double BASE_VOLATILITY = 0.06;
    private static final double JEONGSI_CENTER = 65.0;
    private static final double JEONGSI_SCALE = 6.0;
    private static final double MIN_PRIOR = 1150.0;
    private static final double MAX_PRIOR = 1750.0;

    private final RankingBoardRepository boards;
    private final UniversityRatingRepository ratings;
    private final UniversityRepository universities;
    private final ComparisonVoteRepository votes;
    private final CleanAdmissionAggregates aggregates;
    private final AdmissionRankingReview review;
    private final JdbcTemplate jdbc;

    public RankingQueryService(
            RankingBoardRepository boards,
            UniversityRatingRepository ratings,
            UniversityRepository universities,
            ComparisonVoteRepository votes,
            CleanAdmissionAggregates aggregates,
            AdmissionRankingReview review,
            JdbcTemplate jdbc) {
        this.boards = boards;
        this.ratings = ratings;
        this.universities = universities;
        this.votes = votes;
        this.aggregates = aggregates;
        this.review = review;
        this.jdbc = jdbc;
    }

    private static final class MutableRating {
        final University university;
        double rating;
        double rd;
        double volatility;
        long matchCount;
        long winCount;
        long lossCount;

        MutableRating(University university, double priorRating) {
            this.university = university;
            this.rating = priorRating;
            this.rd = BASE_RD;
            this.volatility = BASE_VOLATILITY;
        }
    }

    public static double priorFromJeongsiPercentile(Double percentile) {
        if (percentile == null || !Double.isFinite(percentile)) {
            return BASE_RATING;
        }
        double weighted = BASE_RATING + (percentile - JEONGSI_CENTER) * JEONGSI_SCALE;
        return Math.max(MIN_PRIOR, Math.min(MAX_PRIOR, weighted));
    }

    private Map<Long, Double> loadLatestJeongsiPercentiles() {
        List<Integer> years = jdbc.queryForList(
                "SELECT DISTINCT admission_year FROM admission_results WHERE admission_phase = 'JEONGSI' ORDER BY admission_year DESC",
                Integer.class);
        if (years.isEmpty()) {
            return Map.of();
        }
        int latestYear = years.get(0);
        Map<Long, AdmissionRankingReview.Assessment> assessments =
                review.assess(latestYear, "JEONGSI", "수능", "CSAT_PERCENTILE_MEAN_70_CUT");
        Map<Long, Double> result = new HashMap<>();
        for (CleanAdmissionAggregates.Aggregate agg :
                aggregates.load(latestYear, null, "JEONGSI", "수능", "CSAT_PERCENTILE_MEAN_70_CUT")) {
            long uid = agg.key().universityId();
            AdmissionRankingReview.Assessment assessment = assessments.get(uid);
            if (assessment != null && assessment.held()) {
                continue;
            }
            if (agg.value() != null) {
                result.put(uid, agg.value().doubleValue());
            }
        }
        return result;
    }

    @Transactional(readOnly = true)
    public RankingResponse ranking(String boardSlug, int requestedLimit) {
        int limit = Math.min(500, Math.max(1, requestedLimit));
        RankingBoard board = boards.findBySlugAndActiveTrue(boardSlug)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "활성 랭킹 보드를 찾을 수 없습니다."));

        List<University> activeUniversities = universities.findByActiveTrueOrderByNameAsc();
        Map<Long, Double> jeongsiPercentiles = loadLatestJeongsiPercentiles();
        Map<Long, MutableRating> stateByUniversity = new HashMap<>();
        for (University u : activeUniversities) {
            double prior = priorFromJeongsiPercentile(jeongsiPercentiles.get(u.getId()));
            stateByUniversity.put(u.getId(), new MutableRating(u, prior));
        }

        List<Object[]> completedVotes = votes.findCompletedVotesForBoard(board.getId());
        if (!completedVotes.isEmpty()) {
            Map<String, Long> pairCounts = new HashMap<>();
            Map<String, Long> schoolCounts = new HashMap<>();
            for (Object[] row : completedVotes) {
                UUID sessionId = (UUID) row[0];
                Long aId = (Long) row[1];
                Long bId = (Long) row[2];
                Long selectedId = (Long) row[3];
                MutableRating ratingA = stateByUniversity.get(aId);
                MutableRating ratingB = stateByUniversity.get(bId);
                if (ratingA == null || ratingB == null) {
                    continue;
                }
                long low = Math.min(aId, bId);
                long high = Math.max(aId, bId);
                String pairKey = sessionId + ":" + low + ":" + high;
                String schoolAKey = sessionId + ":" + aId;
                String schoolBKey = sessionId + ":" + bId;
                long previous = pairCounts.getOrDefault(pairKey, 0L);
                long prevA = schoolCounts.getOrDefault(schoolAKey, 0L);
                long prevB = schoolCounts.getOrDefault(schoolBKey, 0L);
                pairCounts.put(pairKey, previous + 1);
                schoolCounts.put(schoolAKey, prevA + 1);
                schoolCounts.put(schoolBKey, prevB + 1);

                double weight = Math.min(
                        Glicko2.sessionFatigueWeight(previous, prevA),
                        Glicko2.sessionFatigueWeight(previous, prevB));
                boolean aWon = selectedId.equals(aId);
                if (weight > 0) {
                    Glicko2.State beforeA = Glicko2.effective(new Glicko2.State(ratingA.rating, ratingA.rd, ratingA.volatility));
                    Glicko2.State beforeB = Glicko2.effective(new Glicko2.State(ratingB.rating, ratingB.rd, ratingB.volatility));
                    Glicko2.State afterA = Glicko2.update(beforeA, beforeB, aWon ? 1 : 0);
                    Glicko2.State afterB = Glicko2.update(beforeB, beforeA, aWon ? 0 : 1);
                    ratingA.rating = Glicko2.cappedRating(ratingA.rating, afterA.rating(), ratingA.matchCount, weight);
                    ratingA.rd = Glicko2.weightedStep(beforeA.rd(), afterA.rd(), weight);
                    ratingA.volatility = Glicko2.weightedStep(beforeA.volatility(), afterA.volatility(), weight);
                    ratingB.rating = Glicko2.cappedRating(ratingB.rating, afterB.rating(), ratingB.matchCount, weight);
                    ratingB.rd = Glicko2.weightedStep(beforeB.rd(), afterB.rd(), weight);
                    ratingB.volatility = Glicko2.weightedStep(beforeB.volatility(), afterB.volatility(), weight);
                }
                ratingA.matchCount++;
                ratingB.matchCount++;
                if (aWon) {
                    ratingA.winCount++;
                    ratingB.lossCount++;
                } else {
                    ratingA.lossCount++;
                    ratingB.winCount++;
                }
            }
        } else {
            // Preserve stored ratings when a board has pre-populated UniversityRating rows without ComparisonVote history.
            for (UniversityRating stored : ratings.findForBoard(board.getId())) {
                MutableRating mr = stateByUniversity.get(stored.getUniversity().getId());
                if (mr == null) {
                    continue;
                }
                mr.rating = mr.rating + (stored.getRating() - BASE_RATING);
                mr.rd = stored.getRatingDeviation();
                mr.volatility = stored.getVolatility();
                mr.matchCount = stored.getMatchCount();
                mr.winCount = stored.getWinCount();
                mr.lossCount = stored.getLossCount();
            }
        }

        List<MutableRating> ordered = new ArrayList<>(stateByUniversity.values());
        ordered.sort(Comparator.comparingDouble((MutableRating r) -> round2(r.rating)).reversed()
                .thenComparing(r -> r.university.getName()));

        List<RankingResponse.UniversityRank> rows = new ArrayList<>();
        int count = Math.min(limit, ordered.size());
        for (int i = 0; i < count; i++) {
            MutableRating r = ordered.get(i);
            rows.add(new RankingResponse.UniversityRank(
                    i + 1,
                    r.university.getId(),
                    r.university.getName(),
                    round2(r.rating),
                    r.matchCount,
                    r.winCount,
                    r.lossCount
            ));
        }
        return new RankingResponse(new RankingResponse.Board(board.getSlug(), board.getName()), rows);
    }

    private static double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_EVEN).doubleValue();
    }
}
