package com.kunirank.api.ranking.service;

/**
 * Numerical port of K-unirank_v2/rankings/services.py, with identical
 * Glicko-2 tau, epsilon, effective RD and per-vote caps.
 */
public final class Glicko2 {
    private Glicko2() {}
    private static final double SCALE = 173.7178;
    private static final double TAU = 0.5;
    private static final double EPS = 0.000001;

    public record State(double rating, double rd, double volatility) {}

    private static double g(double phi) {
        return 1 / Math.sqrt(1 + 3 * phi * phi / (Math.PI * Math.PI));
    }

    private static double expectation(double mu, double otherMu, double otherPhi) {
        return 1 / (1 + Math.exp(-g(otherPhi) * (mu - otherMu)));
    }

    private static double f(double x, double phi, double delta, double v, double a) {
        double ex = Math.exp(x);
        return ex * (delta * delta - phi * phi - v - ex)
                / (2 * Math.pow(phi * phi + v + ex, 2))
                - (x - a) / (TAU * TAU);
    }

    private static double newVolatility(double phi, double sigma, double delta, double v) {
        double a = Math.log(sigma * sigma);
        double left = a;
        double right;
        if (delta * delta > phi * phi + v) {
            right = Math.log(delta * delta - phi * phi - v);
        } else {
            int k = 1;
            while (f(a - k * TAU, phi, delta, v, a) < 0) {
                k++;
                if (k > 10000) throw new IllegalStateException("Glicko volatility did not bracket");
            }
            right = a - k * TAU;
        }
        double fLeft = f(left, phi, delta, v, a);
        double fRight = f(right, phi, delta, v, a);
        for (int i = 0; Math.abs(right - left) > EPS; i++) {
            if (i > 10000) throw new IllegalStateException("Glicko volatility did not converge");
            double candidate = left + (left - right) * fLeft / (fRight - fLeft);
            double fCandidate = f(candidate, phi, delta, v, a);
            if (fCandidate * fRight < 0) {
                left = right;
                fLeft = fRight;
            } else {
                fLeft /= 2;
            }
            right = candidate;
            fRight = fCandidate;
        }
        return Math.exp(left / 2);
    }

    public static State update(State self, State opponent, double score) {
        double mu = (self.rating - 1500) / SCALE;
        double phi = self.rd / SCALE;
        double otherMu = (opponent.rating - 1500) / SCALE;
        double otherPhi = opponent.rd / SCALE;
        double g = g(otherPhi);
        double expected = expectation(mu, otherMu, otherPhi);
        double v = 1 / (g * g * expected * (1 - expected));
        double delta = v * g * (score - expected);
        double sigma = newVolatility(phi, self.volatility, delta, v);
        double phiStar = Math.sqrt(phi * phi + sigma * sigma);
        double newPhi = 1 / Math.sqrt(1 / (phiStar * phiStar) + 1 / v);
        double newMu = mu + newPhi * newPhi * g * (score - expected);
        return new State(
                1500 + SCALE * newMu,
                Math.max(30, Math.min(350, SCALE * newPhi)),
                sigma
        );
    }

    public static State effective(State s) {
        return new State(s.rating, Math.max(35, Math.min(350, s.rd)), Math.max(0.03, Math.min(0.15, s.volatility)));
    }

    public static double cappedRating(double before, double proposed, long matches, double weight) {
        if (weight <= 0) return before;
        double cap = matches < 10 ? 32.0 : matches < 30 ? 22.0 : 14.0;
        double delta = Math.max(-cap * weight, Math.min(cap * weight, (proposed - before) * weight));
        return before + delta;
    }

    /**
     * Bounded rating update for admissions-seeded universities so small sample schedule luck
     * cannot invert established tiers while sustained community preference still converges.
     */
    public static double seededCappedRating(double before, double proposed, long matches, double weight) {
        if (weight <= 0) return before;
        double cap = matches < 20 ? 14.0 : matches < 50 ? 11.0 : 8.0;
        double delta = Math.max(-cap * weight, Math.min(cap * weight, (proposed - before) * weight));
        return before + delta;
    }

    public static double weightedStep(double before, double proposed, double weight) {
        if (weight <= 0) return before;
        double clamped = Math.min(1.0, weight);
        return before + (proposed - before) * clamped;
    }

    public static double sessionFatigueWeight(long pairRepeats, long schoolAppearances) {
        double pairWeight = pairRepeats == 0 ? 1.0 : pairRepeats == 1 ? 0.35 : 0.0;
        if (pairWeight <= 0) return 0.0;
        double fatigue = Math.max(0.25, 1.0 / (1.0 + 0.15 * Math.max(0L, schoolAppearances)));
        return pairWeight * fatigue;
    }
}
