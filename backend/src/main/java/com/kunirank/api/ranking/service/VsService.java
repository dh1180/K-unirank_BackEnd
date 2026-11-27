package com.kunirank.api.ranking.service;

import com.kunirank.api.ranking.dto.VsResponse;
import com.kunirank.api.ranking.entity.*;
import com.kunirank.api.ranking.repository.*;
import com.kunirank.api.university.entity.University;
import com.kunirank.api.university.repository.UniversityRepository;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Session-scoped VS matches and votes. No browser-supplied SQL or unverified pair allowed. */
@Service
public class VsService {
    private final RankingBoardRepository boards;
    private final UniversityRepository universities;
    private final UniversityRatingRepository ratings;
    private final VoteSessionRepository sessions;
    private final ComparisonVoteRepository votes;
    private final RankingQueryService rankingQueryService;
    private final UniversityPriorService priorService;
    private final String signingKey;
    private final String allowedOrigin;
    private final boolean secureCookie;
    private static final SecureRandom RANDOM = new SecureRandom();

    public VsService(RankingBoardRepository boards, UniversityRepository universities,
                     UniversityRatingRepository ratings, VoteSessionRepository sessions,
                     ComparisonVoteRepository votes,
                     RankingQueryService rankingQueryService,
                     UniversityPriorService priorService,
                     @Value("${VS_SIGNING_SECRET:}") String signingKey,
                     @Value("${VS_ALLOWED_ORIGIN:}") String allowedOrigin,
                     @Value("${VS_COOKIE_SECURE:true}") boolean secureCookie) {
        this.boards = boards;
        this.universities = universities;
        this.ratings = ratings;
        this.sessions = sessions;
        this.votes = votes;
        this.rankingQueryService = rankingQueryService;
        this.priorService = priorService;
        this.signingKey = signingKey.strip();
        this.allowedOrigin = allowedOrigin;
        this.secureCookie = secureCookie;
    }

    private void enabled() {
        if (signingKey.length() < 32) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "VS signing key missing");
        }
    }

    private RankingBoard board(String slug) {
        // Only the overall board is offered publicly; legacy historical boards are read-only.
        if (!"overall".equals(slug)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return boards.findBySlugAndActiveTrue(slug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static String newKey() {
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    private Optional<VoteSession> session(String cookie) {
        return cookie == null || cookie.isBlank()
                ? Optional.empty() : sessions.findFirstBySessionKeyOrderByLastSeenAtDesc(cookie);
    }

    private static ResponseStatusException bad(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private String sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC unavailable", e);
        }
    }

    private String challenge(VoteSession session, RankingBoard board, Long a, Long b) {
        String payload = session.getId() + ":" + board.getId() + ":" + session.getVoteCount()
                + ":" + a + ":" + b + ":" + Instant.now().getEpochSecond();
        return payload + "." + sign(payload);
    }

    private void validateChallenge(String token, VoteSession session, RankingBoard board,
                                   Long a, Long b) {
        if (token == null || token.length() > 512) throw bad("대진 인증이 누락되었습니다.");
        int sep = token.lastIndexOf('.');
        if (sep < 0) throw bad("대진 인증이 유효하지 않습니다.");
        String payload = token.substring(0, sep);
        String signature = token.substring(sep + 1);
        if (!MessageDigest.isEqual(sign(payload).getBytes(StandardCharsets.US_ASCII),
                                   signature.getBytes(StandardCharsets.US_ASCII))) {
            throw bad("대진 인증이 유효하지 않습니다.");
        }
        String[] parts = payload.split(":");
        try {
            if (parts.length != 6 || !UUID.fromString(parts[0]).equals(session.getId())
                    || Long.parseLong(parts[1]) != board.getId()
                    || Long.parseLong(parts[2]) != session.getVoteCount()
                    || Long.parseLong(parts[3]) != a || Long.parseLong(parts[4]) != b) {
                throw bad("대진 정보가 세션과 일치하지 않습니다.");
            }
            long age = Instant.now().getEpochSecond() - Long.parseLong(parts[5]);
            if (age < 0 || age > 300) throw bad("대진 유효 시간이 지났습니다.");
        } catch (IllegalArgumentException ex) {
            throw bad("대진 인증 형식이 잘못되었습니다.");
        }
    }

    private record Candidate(
            University university,
            UniversityPriorService.Prior prior,
            double rating,
            double rd,
            long matches
    ) {}

    @Transactional
    public VsResponse.Pair next(String slug, String cookie, HttpServletResponse response) {
        return next(slug, null, cookie, response);
    }

    @Transactional
    public VsResponse.Pair next(String slug, String kindFilter, String cookie, HttpServletResponse response) {
        enabled();
        RankingBoard board = board(slug);
        VoteSession session = session(cookie).orElseGet(() -> {
            VoteSession created = sessions.save(new VoteSession(newKey()));
            ResponseCookie newCookie = ResponseCookie.from("kunirank_vs", created.getSessionKey())
                    .httpOnly(true).secure(secureCookie).sameSite("Lax").path("/")
                    .maxAge(java.time.Duration.ofDays(30)).build();
            response.addHeader(HttpHeaders.SET_COOKIE, newCookie.toString());
            return created;
        });
        List<University> active = universities.findByActiveTrueOrderByNameAsc();
        if (active.size() < 2) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "대학이 부족합니다.");

        // Use the exact same live computed rating ladder as RankingQueryService (no split-brain)
        Map<Long, RankingQueryService.ComputedSchoolState> states =
                rankingQueryService.computeBoardStates(board, active);
        List<Candidate> allCandidates = active.stream().map(u -> {
            RankingQueryService.ComputedSchoolState s = states.get(u.getId());
            if (s != null) {
                return new Candidate(u, s.prior(), s.rating(), s.rd(), s.matchCount());
            }
            UniversityPriorService.Prior fallback = new UniversityPriorService.Prior(
                    UniversityPriorService.SchoolKind.FOUR_YEAR, "4년제", 1500.0, 350.0, false);
            return new Candidate(u, fallback, 1500.0, 350.0, 0L);
        }).toList();

        List<Candidate> filteredPool = allCandidates.stream()
                .filter(c -> UniversityPriorService.matchesKindFilter(c.prior.kind(), kindFilter))
                .toList();
        List<Candidate> candidates = filteredPool.size() >= 2 ? filteredPool : allCandidates;

        List<Candidate> ladder = new ArrayList<>(candidates);
        ladder.sort(Comparator.comparingDouble(Candidate::rating).reversed()
                .thenComparing(c -> c.university.getName()));
        Map<Long, Integer> rank = new HashMap<>();
        for (int i = 0; i < ladder.size(); i++) rank.put(ladder.get(i).university.getId(), i);

        List<ComparisonVote> history = votes.recent(session.getId(), board.getId(), PageRequest.of(0, 80));
        Map<Long, Integer> age = new HashMap<>();
        Set<String> pairs = new HashSet<>();
        for (int i = 0; i < history.size(); i++) {
            var v = history.get(i);
            long a = v.getUniversityA().getId(), b = v.getUniversityB().getId();
            age.putIfAbsent(a, i);
            age.putIfAbsent(b, i);
            if (i < 60) pairs.add(Math.min(a, b) + ":" + Math.max(a, b));
        }

        List<Candidate> sorted = new ArrayList<>(candidates);
        Map<Long, Double> jitter = new HashMap<>();
        candidates.forEach(c -> jitter.put(c.university.getId(), RANDOM.nextDouble() * 34.0));
        sorted.sort(Comparator.comparingDouble(c -> {
            int last = age.getOrDefault(c.university.getId(), 100);
            double cooldown = last < 4 ? 10000 : last < 10 ? 900 : 0;
            // Balanced sampling across tiers while still prioritizing under-sampled schools
            return cooldown + Math.min(c.matches, 50) * 5.5 - Math.min(c.rd, 350) * 0.22
                    - (c.matches == 0 ? 120 : Math.max(0, 10 - c.matches) * 9)
                    + jitter.get(c.university.getId());
        }));
        Candidate first = sorted.get(RANDOM.nextInt(Math.min(18, sorted.size())));
        double roll = RANDOM.nextDouble();
        List<Candidate> opponents = new ArrayList<>(candidates);
        opponents.removeIf(c -> c.university.getId().equals(first.university.getId()));
        Map<Long, Double> opponentJitter = new HashMap<>();
        opponents.forEach(c -> opponentJitter.put(c.university.getId(), RANDOM.nextDouble() * 18.0));
        opponents.sort(Comparator.comparingDouble(c -> {
            long a = first.university.getId(), b = c.university.getId();
            int last = age.getOrDefault(b, 100);
            double gap = Math.abs(first.rating - c.rating);
            int rankGap = Math.abs(rank.get(a) - rank.get(b));
            double repeat = pairs.contains(Math.min(a, b) + ":" + Math.max(a, b)) ? 50000 : 0;
            double cooldown = last < 3 ? 5000 : last < 7 ? 500 : 0;
            // Strongly keep 4-year vs 4-year and college vs college even in "all" mode
            double crossKindPenalty = first.prior.kind() != c.prior.kind() ? 8000 : 0;
            // 75% close rival (<=85 pts), 20% adjacent tier challenge (85~165 pts), 5% bounded explore (<=220 pts)
            double mode = roll < 0.75
                    ? gap * 0.65 + rankGap * 9.0
                        + Math.max(0, gap - 85) * 6.0 + Math.max(0, rankGap - 6) * 95.0
                    : roll < 0.95
                        ? Math.abs(gap - 115) * 0.75 + rankGap * 3.5
                            + Math.max(0, gap - 170) * 5.0 + Math.max(0, rankGap - 16) * 70.0
                        : gap * 0.35 + rankGap * 2.0 + Math.max(0, gap - 220) * 6.0
                            - Math.min(c.rd, 350) * 0.25 - Math.max(0, 12 - c.matches) * 8.0;
            return repeat + cooldown + crossKindPenalty + mode + opponentJitter.get(c.university.getId());
        }));
        Candidate second = opponents.get(RANDOM.nextInt(Math.min(5, opponents.size())));
        List<Candidate> chosenPair = new ArrayList<>(List.of(first, second));
        Collections.shuffle(chosenPair, RANDOM);
        List<VsResponse.School> schools = chosenPair.stream().map(c ->
                new VsResponse.School(
                        c.university.getId(),
                        c.university.getName(),
                        c.university.getLogoPath(),
                        c.university.getRegion(),
                        c.prior.kind().name().toLowerCase(Locale.ROOT),
                        c.prior.categoryBadge())
        ).toList();
        return new VsResponse.Pair(
                new VsResponse.Board(board.getSlug(), board.getName()),
                schools,
                challenge(session, board, chosenPair.get(0).university.getId(), chosenPair.get(1).university.getId()),
                session.getVoteCount());
    }

    @Transactional
    public VsResponse.VoteReceipt vote(String slug, String cookie, String origin, VsResponse.VoteRequest req) {
        enabled();
        if (origin != null && !origin.isBlank() && !Arrays.asList(allowedOrigin.split(",")).contains(origin)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "허용되지 않은 사이트입니다.");
        }
        // Serialize all rating updates on this board, including first-time rating creation.
        RankingBoard board = boards.lockActive(slug)
                .filter(b -> "overall".equals(b.getSlug()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        VoteSession session = session(cookie).orElseThrow(() -> bad("투표 세션이 없습니다."));
        validateChallenge(req.challenge(), session, board, req.universityA(), req.universityB());
        if (req.universityA().equals(req.universityB())) throw bad("동일 대학 투표는 허용되지 않습니다.");
        if (req.skipped() ? req.selectedUniversity() != null
                : !req.universityA().equals(req.selectedUniversity())
                    && !req.universityB().equals(req.selectedUniversity())) {
            throw bad("선택 대학이 대진과 일치하지 않습니다.");
        }
        University a = universities.findById(req.universityA()).filter(University::isActive)
                .orElseThrow(() -> bad("비활성 대학입니다."));
        University b = universities.findById(req.universityB()).filter(University::isActive)
                .orElseThrow(() -> bad("비활성 대학입니다."));
        University selected = req.skipped() ? null : req.selectedUniversity().equals(a.getId()) ? a : b;
        long previous = votes.previous(session.getId(), board.getId(), a.getId(), b.getId());
        long prevA = votes.previousForUniversity(session.getId(), board.getId(), a.getId());
        long prevB = votes.previousForUniversity(session.getId(), board.getId(), b.getId());

        List<University> active = req.skipped() ? List.of() : universities.findByActiveTrueOrderByNameAsc();
        Map<Long, RankingQueryService.ComputedSchoolState> statesBefore = req.skipped()
                ? Map.of()
                : rankingQueryService.computeBoardStates(board, active);

        ComparisonVote vote = votes.saveAndFlush(new ComparisonVote(board, session, a, b, selected, req.skipped()));
        session.increment();
        if (!req.skipped()) {
            Map<Long, UniversityPriorService.Prior> priors = priorService.loadPriors(active);
            UniversityPriorService.Prior priorA = priors.getOrDefault(
                    a.getId(), new UniversityPriorService.Prior(UniversityPriorService.SchoolKind.FOUR_YEAR, "4년제", 1500.0, 350.0, false));
            UniversityPriorService.Prior priorB = priors.getOrDefault(
                    b.getId(), new UniversityPriorService.Prior(UniversityPriorService.SchoolKind.FOUR_YEAR, "4년제", 1500.0, 350.0, false));

            RankingQueryService.ComputedSchoolState liveA = statesBefore.get(a.getId());
            RankingQueryService.ComputedSchoolState liveB = statesBefore.get(b.getId());
            double curRatingA = liveA != null ? liveA.rating() : priorA.rating();
            double curRdA = liveA != null ? liveA.rd() : priorA.rd();
            double curVolA = liveA != null ? liveA.volatility() : 0.06;
            long curMatchesA = liveA != null ? liveA.matchCount() : 0L;

            double curRatingB = liveB != null ? liveB.rating() : priorB.rating();
            double curRdB = liveB != null ? liveB.rd() : priorB.rd();
            double curVolB = liveB != null ? liveB.volatility() : 0.06;
            long curMatchesB = liveB != null ? liveB.matchCount() : 0L;

            University low = a.getId() < b.getId() ? a : b, high = low == a ? b : a;
            UniversityPriorService.Prior lowPrior = low == a ? priorA : priorB;
            UniversityPriorService.Prior highPrior = low == a ? priorB : priorA;

            UniversityRating lowRating = ratings.findForVote(board.getId(), low.getId())
                    .orElseGet(() -> ratings.saveAndFlush(new UniversityRating(board, low, lowPrior.rating(), 0, 0, 0)));
            UniversityRating highRating = ratings.findForVote(board.getId(), high.getId())
                    .orElseGet(() -> ratings.saveAndFlush(new UniversityRating(board, high, highPrior.rating(), 0, 0, 0)));
            UniversityRating ratingA = low == a ? lowRating : highRating;
            UniversityRating ratingB = low == a ? highRating : lowRating;

            double weightA = Glicko2.sessionFatigueWeight(previous, prevA);
            double weightB = Glicko2.sessionFatigueWeight(previous, prevB);
            double weight = Math.min(weightA, weightB);
            if (priorA.kind() != priorB.kind()) {
                weight *= 0.25;
            }

            boolean aWon = selected.getId().equals(a.getId());
            double newLiveA = curRatingA;
            double newLiveB = curRatingB;

            if (weight > 0) {
                Glicko2.State beforeA = Glicko2.effective(new Glicko2.State(curRatingA, curRdA, curVolA));
                Glicko2.State beforeB = Glicko2.effective(new Glicko2.State(curRatingB, curRdB, curVolB));
                Glicko2.State afterA = Glicko2.update(beforeA, beforeB, aWon ? 1 : 0);
                Glicko2.State afterB = Glicko2.update(beforeB, beforeA, aWon ? 0 : 1);
                newLiveA = priorA.seeded()
                        ? Glicko2.seededCappedRating(curRatingA, afterA.rating(), curMatchesA, weight)
                        : Glicko2.cappedRating(curRatingA, afterA.rating(), curMatchesA, weight);
                newLiveB = priorB.seeded()
                        ? Glicko2.seededCappedRating(curRatingB, afterB.rating(), curMatchesB, weight)
                        : Glicko2.cappedRating(curRatingB, afterB.rating(), curMatchesB, weight);
                ratingA.record(
                        newLiveA,
                        Glicko2.weightedStep(beforeA.rd(), afterA.rd(), weight),
                        Glicko2.weightedStep(beforeA.volatility(), afterA.volatility(), weight),
                        aWon);
                ratingB.record(
                        newLiveB,
                        Glicko2.weightedStep(beforeB.rd(), afterB.rd(), weight),
                        Glicko2.weightedStep(beforeB.volatility(), afterB.volatility(), weight),
                        !aWon);
            } else {
                ratingA.record(curRatingA, curRdA, curVolA, aWon);
                ratingB.record(curRatingB, curRdB, curVolB, !aWon);
            }

            UniversityPriorService.Prior selPrior = aWon ? priorA : priorB;
            double selBefore = round2(aWon ? curRatingA : curRatingB);
            double selAfter = round2(aWon ? newLiveA : newLiveB);
            double selDelta = round2(selAfter - selBefore);

            int rankInKind = 1;
            for (RankingQueryService.ComputedSchoolState other : statesBefore.values()) {
                long oid = other.university().getId();
                if (oid == selected.getId() || other.prior().kind() != selPrior.kind()) {
                    continue;
                }
                double otherScore = round2(oid == a.getId() ? newLiveA : oid == b.getId() ? newLiveB : other.rating());
                if (otherScore > selAfter
                        || (otherScore == selAfter && other.university().getName().compareTo(selected.getName()) < 0)) {
                    rankInKind++;
                }
            }

            return new VsResponse.VoteReceipt(
                    vote.getId(),
                    session.getVoteCount(),
                    selected.getId(),
                    selected.getName(),
                    selAfter,
                    selDelta,
                    rankInKind,
                    selPrior.kind().name().toLowerCase(Locale.ROOT));
        }
        return new VsResponse.VoteReceipt(vote.getId(), session.getVoteCount());
    }

    private static double round2(double value) {
        return java.math.BigDecimal.valueOf(value)
                .setScale(2, java.math.RoundingMode.HALF_EVEN)
                .doubleValue();
    }
}
