package com.kunirank.api.ranking.service;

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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RankingQueryService {
    private static final double BASE_RATING = 1500.0;
    private static final double BASE_VOLATILITY = 0.06;
    private static final double CROSS_KIND_DAMPENING = 0.25;

    public record ComputedSchoolState(
            University university,
            UniversityPriorService.Prior prior,
            double rating,
            double rd,
            double volatility,
            long matchCount,
            long winCount,
            long lossCount
    ) {}

    private static final class MutableRating {
        final University university;
        final UniversityPriorService.Prior prior;
        double rating;
        double rd;
        double volatility;
        long matchCount;
        long winCount;
        long lossCount;

        MutableRating(University university, UniversityPriorService.Prior prior) {
            this.university = university;
            this.prior = prior;
            this.rating = prior.rating();
            this.rd = prior.rd();
            this.volatility = BASE_VOLATILITY;
        }
    }

    private final RankingBoardRepository boards;
    private final UniversityRatingRepository ratings;
    private final UniversityRepository universities;
    private final ComparisonVoteRepository votes;
    private final UniversityPriorService priorService;

    public RankingQueryService(
            RankingBoardRepository boards,
            UniversityRatingRepository ratings,
            UniversityRepository universities,
            ComparisonVoteRepository votes,
            UniversityPriorService priorService) {
        this.boards = boards;
        this.ratings = ratings;
        this.universities = universities;
        this.votes = votes;
        this.priorService = priorService;
    }

    public static double priorFromJeongsiPercentile(Double percentile) {
        if (percentile == null || !Double.isFinite(percentile)) {
            return BASE_RATING;
        }
        return UniversityPriorService.jeongsiPercentileToRating(percentile);
    }

    @Transactional(readOnly = true)
    public Map<Long, ComputedSchoolState> computeBoardStates(
            RankingBoard board,
            List<University> activeUniversities) {
        Map<Long, UniversityPriorService.Prior> priors = priorService.loadPriors(activeUniversities);
        Map<Long, MutableRating> stateByUniversity = new HashMap<>();
        for (University u : activeUniversities) {
            UniversityPriorService.Prior p = priors.getOrDefault(
                    u.getId(),
                    new UniversityPriorService.Prior(
                            UniversityPriorService.SchoolKind.FOUR_YEAR, "4년제", BASE_RATING, 350.0, false));
            stateByUniversity.put(u.getId(), new MutableRating(u, p));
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
                if (ratingA.prior.kind() != ratingB.prior.kind()) {
                    weight *= CROSS_KIND_DAMPENING;
                }
                boolean aWon = selectedId.equals(aId);
                if (weight > 0) {
                    Glicko2.State beforeA = Glicko2.effective(new Glicko2.State(ratingA.rating, ratingA.rd, ratingA.volatility));
                    Glicko2.State beforeB = Glicko2.effective(new Glicko2.State(ratingB.rating, ratingB.rd, ratingB.volatility));
                    Glicko2.State afterA = Glicko2.update(beforeA, beforeB, aWon ? 1 : 0);
                    Glicko2.State afterB = Glicko2.update(beforeB, beforeA, aWon ? 0 : 1);
                    ratingA.rating = ratingA.prior.seeded()
                            ? Glicko2.seededCappedRating(ratingA.rating, afterA.rating(), ratingA.matchCount, weight)
                            : Glicko2.cappedRating(ratingA.rating, afterA.rating(), ratingA.matchCount, weight);
                    ratingA.rd = Glicko2.weightedStep(beforeA.rd(), afterA.rd(), weight);
                    ratingA.volatility = Glicko2.weightedStep(beforeA.volatility(), afterA.volatility(), weight);
                    ratingB.rating = ratingB.prior.seeded()
                            ? Glicko2.seededCappedRating(ratingB.rating, afterB.rating(), ratingB.matchCount, weight)
                            : Glicko2.cappedRating(ratingB.rating, afterB.rating(), ratingB.matchCount, weight);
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

        Map<Long, ComputedSchoolState> computed = new HashMap<>(stateByUniversity.size());
        for (MutableRating r : stateByUniversity.values()) {
            computed.put(
                    r.university.getId(),
                    new ComputedSchoolState(
                            r.university,
                            r.prior,
                            r.rating,
                            r.rd,
                            r.volatility,
                            r.matchCount,
                            r.winCount,
                            r.lossCount));
        }
        return computed;
    }

    @Transactional(readOnly = true)
    public RankingResponse ranking(String boardSlug, int requestedLimit) {
        return ranking(boardSlug, requestedLimit, null);
    }

    @Transactional(readOnly = true)
    public RankingResponse ranking(String boardSlug, int requestedLimit, String kindFilter) {
        int limit = Math.min(500, Math.max(1, requestedLimit));
        RankingBoard board = boards.findBySlugAndActiveTrue(boardSlug)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "활성 랭킹 보드를 찾을 수 없습니다."));

        List<University> activeUniversities = universities.findByActiveTrueOrderByNameAsc();
        Map<Long, ComputedSchoolState> states = computeBoardStates(board, activeUniversities);

        List<ComputedSchoolState> filtered = new ArrayList<>();
        for (ComputedSchoolState s : states.values()) {
            if (UniversityPriorService.matchesKindFilter(s.prior().kind(), kindFilter)) {
                filtered.add(s);
            }
        }

        filtered.sort(Comparator.comparingDouble((ComputedSchoolState r) -> round2(r.rating())).reversed()
                .thenComparing(r -> r.university().getName()));

        List<RankingResponse.UniversityRank> rows = new ArrayList<>();
        int count = Math.min(limit, filtered.size());
        for (int i = 0; i < count; i++) {
            ComputedSchoolState r = filtered.get(i);
            rows.add(new RankingResponse.UniversityRank(
                    i + 1,
                    r.university().getId(),
                    r.university().getName(),
                    round2(r.rating()),
                    r.matchCount(),
                    r.winCount(),
                    r.lossCount(),
                    r.prior().kind().name().toLowerCase(Locale.ROOT),
                    r.prior().categoryBadge()
            ));
        }
        return new RankingResponse(new RankingResponse.Board(board.getSlug(), board.getName()), rows);
    }

    private static double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_EVEN).doubleValue();
    }
}
