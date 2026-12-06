package entity.calculus;

import entity.UncalculableException;
import entity.UncalculableReason;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.DoublePredicate;
import java.util.function.DoubleUnaryOperator;

public final class LimitCalculator {
    private static final int SAMPLES = 30;
    private static final int MIN_SAMPLES = 5;
    private static final int POSITIONS = 40;
    private static final int TAIL = 3;
    private static final int OSCILLATION_TURNS = 3;
    // not a round number so poles dont land on samples
    private static final double FIRST_STEP = 0.0937;
    private static final double SHRINK = 2;
    private static final int RICHARDSON_COLUMNS = 10;
    private static final int WYNN_COLUMNS = 8;
    private static final double SETTLED = 1e-14;
    private static final double ACCEPTED = 1e-8;
    private static final double SIDES_AGREE = 1e-7;
    private static final double NOISE_FACTOR = 10;
    private static final double ROUND_OFF = 1e-12;
    private static final double SAFE = 2;
    private static final int NOISY_ROWS = 2;
    private static final double NOISE_LIMIT = 1e3;
    private static final int GROWTH_WINDOW = 6;
    private static final double STEADY_GROWTH = 0.999;
    private static final double ACCELERATION = 1.5;
    private static final double SWING_SHRINK = 0.5;
    private static final double NOISE_GROWTH = 4;
    private static final double CLEAN = 1e-7;
    private static final int MIN_CLEAN = 3;
    private static final double OVERFLOW_EVIDENCE = 1e10;
    private static final double BLOW_UP = 2;
    private static final int CLEAN_RUN = 4;
    private static final double NOISE_CENTRE = 1e-3;
    private static final double WALKED_OFF = 1e-3;
    private static final double OVERSHOOT = 10;
    // h this small is x=1e300, only when x->0 or x->inf
    private static final double FAR_REACH = 1e-300;
    private static final int EARLY_FAR = 10;

    private LimitCalculator() {
    }

    // side -1/+1/0, NaN = no limit, uncalc = cant tell
    public static double limit(DoubleUnaryOperator f, double target, int side) {
        return limit(f, x -> Double.NaN, target, side);
    }

    // noise = rough float noise of f at x (NaN = unknown), noisy samples are dropped
    public static double limit(DoubleUnaryOperator f, DoubleUnaryOperator noise, double target, int side) {
        return limit(f, noise, x -> false, target, side);
    }

    // absorbed = rounding swallowed part of f at x (x-10^{20} at small x)
    public static double limit(DoubleUnaryOperator f, DoubleUnaryOperator noise, DoublePredicate absorbed,
                               double target, int side) {
        if (Double.isNaN(target)) {
            return Double.NaN;
        }
        if (Double.isInfinite(target)) {
            double sign = Math.signum(target);
            DoubleUnaryOperator x = t -> sign / t;
            LimitSide only = new LimitSide(f.compose(x), noise.compose(x), t -> absorbed.test(x.applyAsDouble(t)),
                    FAR_REACH);
            return unlessLost(oneSided(only), only, only);
        }
        if (side != 0) {
            LimitSide only = near(f, noise, absorbed, target, side > 0 ? 1 : -1);
            return unlessLost(oneSided(only), only, only);
        }
        LimitSide below = near(f, noise, absorbed, target, -1);
        LimitSide above = near(f, noise, absorbed, target, 1);
        double left = oneSided(below);
        if (Double.isNaN(left)) {
            return unlessLost(left, below, above);
        }
        return unlessLost(combine(left, oneSided(above)), below, above);
    }

    private static double unlessLost(double limit, LimitSide below, LimitSide above) {
        if (Double.isNaN(limit) && (below.lostNaN() || above.lostNaN())) {
            throw new UncalculableException(UncalculableReason.TOO_BIG);
        }
        return limit;
    }

    private static LimitSide near(DoubleUnaryOperator f, DoubleUnaryOperator noise, DoublePredicate absorbed,
                                  double target, int direction) {
        double step = direction * Math.max(1, Math.abs(target));
        DoubleUnaryOperator x = h -> target + h * step;
        // next to a nonzero target x+h runs out of digits long before 1e-300
        double reach = target == 0 ? FAR_REACH : Double.POSITIVE_INFINITY;
        return new LimitSide(f.compose(x), noise.compose(x), h -> absorbed.test(x.applyAsDouble(h)), reach);
    }

    private static double combine(double left, double right) {
        if (Double.isNaN(right)) {
            return Double.NaN;
        }
        if (left == right) {
            return left;
        }
        if (Double.isInfinite(left) || Double.isInfinite(right)) {
            return Double.NaN;
        }
        double size = Math.max(1, Math.max(Math.abs(left), Math.abs(right)));
        if (Math.abs(left - right) <= SIDES_AGREE * size) {
            return (left + right) / 2;
        }
        return Double.NaN;
    }

    // limit of g(h) as h->0, NaN sample restarts the run
    private static double oneSided(LimitSide side) {
        double h = FIRST_STEP;
        boolean noisyStop = false;
        List<Double> samples = new ArrayList<>();
        List<Double> before = new ArrayList<>();
        Richardson richardson = new Richardson();
        boolean anyFinite = false;
        int badRun = 0;
        double badValue = Double.NaN;
        // first bad sample of the run, later inf/inf NaNs dont matter
        double overflow = Double.NaN;
        boolean farChecked = false;
        // x swallowed by rounding (x-10^{20}): same value again, says nothing about the limit
        int sinceBlind = MIN_SAMPLES;
        double previous = Double.NaN;
        for (int k = 0; k < POSITIONS && samples.size() < SAMPLES; k++) {
            double y = side.valueAt(h);
            double yNoise = Double.isFinite(y) ? side.noiseAt(h) : Double.NaN;
            boolean lostSome = side.absorbedAt(h);
            h = h / SHRINK;
            if (Double.isFinite(yNoise) && yNoise > CLEAN * Math.max(1, Math.abs(y))) {
                // roundoff from here on, (10^6+h)^2-10^12 etc
                noisyStop = true;
                break;
            }
            if (!Double.isFinite(y)) {
                if (Double.isNaN(y) && lostSome) {
                    side.noteLostNaN();
                }
                if (!samples.isEmpty()) {
                    before = samples;
                    samples = new ArrayList<>();
                    richardson = new Richardson();
                }
                if (badRun == 0) {
                    overflow = y;
                }
                badValue = badRun == 0 || y == badValue ? y : Double.NaN;
                badRun++;
                continue;
            }
            anyFinite = true;
            badRun = 0;
            sinceBlind = lostSome && y == previous ? 0 : sinceBlind + 1;
            previous = y;
            samples.add(y);
            richardson.add(y);
            if (departs(samples, richardson.value)) {
                richardson.forget();
            }
            if (samples.size() >= MIN_SAMPLES && (isSettled(samples, richardson)
                    || isRoundoffPlateau(samples, yNoise))) {
                return settledAnswer(side, h, samples, richardson, sinceBlind < MIN_SAMPLES);
            }
            if (!farChecked && samples.size() >= EARLY_FAR && steadyGrowth(samples) != 0
                    && FarLimit.canGoFrom(side, h)) {
                farChecked = true;
                double far = grewFar(side, h, y);
                if (Double.isInfinite(far)) {
                    return far;
                }
            }
        }
        if (noisyStop) {
            return trusted(fromCleanSamples(samples, richardson), samples);
        }
        if (!anyFinite) {
            // all samples same inf or side outside domain
            return Double.isInfinite(badValue) ? badValue : Double.NaN;
        }
        if (samples.size() >= MIN_SAMPLES) {
            boolean oscillates = steadyGrowth(samples) == 0 && turns(samples) >= OSCILLATION_TURNS;
            if (!oscillates && FarLimit.canGoFrom(side, h)) {
                return nearOrFar(side, h, samples, richardson, sinceBlind < MIN_SAMPLES);
            }
            return trusted(fromSamples(samples, richardson), samples);
        }
        if (badRun >= TAIL && Double.isInfinite(overflow) && movesTowards(before, overflow)) {
            return overflow;
        }
        throw new UncalculableException(UncalculableReason.LIMIT);
    }

    // blind or staircase runs only look settled, ask far out
    private static double settledAnswer(LimitSide side, double h, List<Double> samples, Richardson richardson,
                                        boolean blind) {
        double nearest = samples.get(samples.size() - 1);
        double value = snapped(richardson.value, richardson.error, nearest);
        if (!FarLimit.canGoFrom(side, h)) {
            return value;
        }
        if (blind) {
            return farUnlessClosedIn(side, h, samples, value);
        }
        return isStaircase(samples, value) ? farOr(side, h, nearest, value) : value;
    }

    // far end cant tell (e^x/(e^x+1) is inf/inf there): ok if the samples were closing in before the repeats
    private static double farUnlessClosedIn(LimitSide side, double h, List<Double> samples, double value) {
        double far;
        try {
            far = FarLimit.limit(side, h, samples.get(samples.size() - 1));
        } catch (UncalculableException e) {
            far = Double.NaN;
        }
        if (!Double.isNaN(far)) {
            return far;
        }
        if (closedIn(samples)) {
            return value;
        }
        throw new UncalculableException(UncalculableReason.LIMIT);
    }

    // x-10^{20} repeats from the first sample, e^x/(e^x+1) moved in on 1 before e^x swallowed the 1
    private static boolean closedIn(List<Double> samples) {
        int end = samples.size() - 1;
        double repeated = samples.get(end);
        while (end >= 0 && samples.get(end) == repeated) {
            end--;
        }
        if (end < 0) {
            return false;
        }
        double size = Math.max(1, Math.abs(repeated));
        double last = Math.abs(samples.get(end) - repeated);
        if (last <= ACCEPTED * size) {
            return true;
        }
        return end >= 1 && last <= Math.abs(samples.get(end - 1) - repeated) / 2;
    }

    // still growing at x=1e300 -> thats the answer, anything else the normal run decides
    private static double grewFar(LimitSide side, double h, double nearest) {
        try {
            return FarLimit.limit(side, h, nearest);
        } catch (UncalculableException e) {
            return Double.NaN;
        }
    }

    // exact repeats in a moving run = floor/ceil steps, can look settled long before it is
    private static boolean isStaircase(List<Double> samples, double value) {
        int n = samples.size();
        double gap = 0;
        for (int i = n - MIN_SAMPLES; i < n; i++) {
            gap = Math.max(gap, Math.abs(samples.get(i) - value));
        }
        if (gap <= CLEAN * Math.max(1, Math.abs(value))) {
            // repeats from rounding right at the answer, (x+t)-x etc
            return false;
        }
        boolean repeats = false;
        boolean moves = false;
        for (int i = 1; i < samples.size(); i++) {
            boolean same = (double) samples.get(i) == samples.get(i - 1);
            repeats = repeats || same;
            moves = moves || !same;
        }
        return repeats && moves;
    }

    private static double farOr(LimitSide side, double h, double nearest, double value) {
        try {
            double far = FarLimit.limit(side, h, nearest);
            return Double.isNaN(far) ? value : far;
        } catch (UncalculableException e) {
            return value;
        }
    }

    // growth has to hold up far out, an unsure answer gets checked there too
    private static double nearOrFar(LimitSide side, double h, List<Double> samples, Richardson richardson,
                                    boolean blind) {
        if (!blind && steadyGrowth(samples) == 0) {
            try {
                double value = fromSamples(samples, richardson);
                if (!contradicts(samples, value)) {
                    return value;
                }
            } catch (UncalculableException e) {
                // see what far out says
            }
        }
        double far = FarLimit.limit(side, h, samples.get(samples.size() - 1));
        if (!Double.isNaN(far)) {
            return far;
        }
        // nothing clean far out (cot x), the normal run decides like before
        if (blind && !closedIn(samples)) {
            throw new UncalculableException(UncalculableReason.LIMIT);
        }
        return trusted(fromSamples(samples, richardson), samples);
    }

    // nearest samples walking away from it = not the limit
    private static double trusted(double value, List<Double> samples) {
        if (contradicts(samples, value)) {
            throw new UncalculableException(UncalculableReason.LIMIT);
        }
        return value;
    }

    private static boolean contradicts(List<Double> samples, double value) {
        int n = samples.size();
        if (n < 3 || !Double.isFinite(value)) {
            return false;
        }
        if (departs(samples, value)) {
            return true;
        }
        double last = samples.get(n - 1);
        double step = last - samples.get(n - 2);
        double ratio = step / (samples.get(n - 2) - samples.get(n - 3));
        double gap = value - last;
        if (Math.abs(gap) <= WALKED_OFF * Math.max(1, Math.abs(value)) || step * gap <= 0 || !(ratio > 0 && ratio < 1)) {
            return false;
        }
        // shrinking steps only cover about step*r/(1-r) more
        return Math.abs(gap) > OVERSHOOT * Math.abs(step) * ratio / (1 - ratio);
    }

    private static boolean departs(List<Double> samples, double value) {
        int n = samples.size();
        if (n < 3 || !Double.isFinite(value)) {
            return false;
        }
        double last = Math.abs(samples.get(n - 1) - value);
        double before = Math.abs(samples.get(n - 2) - value);
        return last > WALKED_OFF * Math.max(1, Math.abs(value)) && last > before
                && before > Math.abs(samples.get(n - 3) - value);
    }

    // only the samples before roundoff took over, answer to the digits they back
    private static double fromCleanSamples(List<Double> samples, Richardson richardson) {
        if (samples.size() >= MIN_SAMPLES) {
            try {
                return fromSamples(samples, richardson);
            } catch (UncalculableException e) {
                // try the looser check below
            }
        }
        double accuracy = richardson.accuracy();
        if (samples.size() < MIN_CLEAN || accuracy > CLEAN) {
            throw new UncalculableException(UncalculableReason.LIMIT);
        }
        int digits = Math.max(1, (int) Math.floor(-Math.log10(Math.max(accuracy, ROUND_OFF))));
        return snapped(Rounding.toSignificant(richardson.value, digits), richardson.error, richardson.value);
    }

    /**
     * A converging quotient can reach machine precision before the generic
     * Richardson detector settles. E.g. cosh(x)/exp(x) approaches 1/2, but at
     * x ~ 100 the reported derivative/noise dwarfs the tiny upward rounding
     * drift. Require an actual approach from earlier samples, plus a run whose
     * differences are bounded by measured floating-point noise: this does not
     * accept a constant swallowed by a much larger term (x - 1e20).
     */
    private static boolean isRoundoffPlateau(List<Double> samples, double noise) {
        int n = samples.size();
        if (n < MIN_SAMPLES + 1 || !Double.isFinite(noise) || noise < 0
                || !closedIn(samples)) {
            return false;
        }
        double last = samples.get(n - 1);
        double tolerance = Math.max(16 * noise, 32 * Math.ulp(last));
        if (!Double.isFinite(last) || !Double.isFinite(tolerance)) {
            return false;
        }
        for (int i = n - 4; i < n; i++) {
            if (Math.abs(samples.get(i) - last) > tolerance) {
                return false;
            }
        }
        return true;
    }

    // small rel error not enough, oscillating goes to fromSamples
    private static boolean isSettled(List<Double> samples, Richardson richardson) {
        List<Double> recent = samples.subList(Math.max(0, samples.size() - GROWTH_WINDOW), samples.size());
        if (steadyGrowth(samples) != 0 || turns(recent) > 0) {
            return false;
        }
        boolean exact = richardson.accuracy() <= SETTLED && stepsDoNotGrow(samples);
        boolean noisy = richardson.accuracy() <= ACCEPTED && richardson.worseRows >= NOISY_ROWS
                && nearValue(samples.get(samples.size() - 1), richardson.value);
        return exact || noisy;
    }

    // roundoff wobbles, it doesnt shoot off to 1e72
    private static boolean nearValue(double sample, double value) {
        return Math.abs(sample - value) <= NOISE_LIMIT * Math.max(1, Math.abs(value));
    }

    private static boolean stepsDoNotGrow(List<Double> samples) {
        int n = samples.size();
        for (int i = n - MIN_SAMPLES + 2; i < n; i++) {
            double step = Math.abs(samples.get(i) - samples.get(i - 1));
            if (step > Math.abs(samples.get(i - 1) - samples.get(i - 2))) {
                return false;
            }
        }
        return true;
    }

    private static double fromSamples(List<Double> samples, Richardson richardson) {
        double growth = steadyGrowth(samples);
        if (growth != 0) {
            // slow growth might level off, fast wont
            if (Math.signum(samples.get(samples.size() - 1)) != growth && !accelerates(samples)) {
                throw new UncalculableException(UncalculableReason.LIMIT);
            }
            return growth * Double.POSITIVE_INFINITY;
        }
        double nearest = samples.get(samples.size() - 1);
        if (turns(samples) >= OSCILLATION_TURNS) {
            return fromOscillation(samples, richardson, nearest);
        }
        if (richardson.accuracy() <= ACCEPTED) {
            return snapped(richardson.value, richardson.error, nearest);
        }
        double[] wynn = wynn(samples);
        if (relativeError(wynn[0], wynn[1]) <= ACCEPTED) {
            return snapped(wynn[0], wynn[1], nearest);
        }
        throw new UncalculableException(UncalculableReason.LIMIT);
    }

    // swing not shrinking = no limit
    private static double fromOscillation(List<Double> samples, Richardson richardson, double nearest) {
        int n = samples.size();
        List<Double> earlier = samples.subList(0, n / 2);
        List<Double> later = samples.subList(n / 2, n);
        double swing = max(later) - min(later);
        double earlierSwing = max(earlier) - min(earlier);
        if (swing >= NOISE_GROWTH * earlierSwing && swing < Math.abs(median(later))) {
            // swing blows up but stays on one side = roundoff (big x+h), real wobble crosses 0
            double[] early = beforeNoise(samples);
            if (early != null) {
                return snapped(early[0], early[1], early[0]);
            }
            throw new UncalculableException(UncalculableReason.LIMIT);
        }
        if (swing >= SWING_SHRINK * earlierSwing) {
            return Double.NaN;
        }
        double[] wynn = wynn(samples);
        double[][] candidates = {{richardson.value, richardson.error}, wynn};
        for (double[] candidate : candidates) {
            double value = candidate[0];
            double error = candidate[1];
            if (Double.isFinite(value) && Double.isFinite(error) && error <= ACCEPTED * Math.max(Math.abs(value), swing)
                    && value >= min(later) - error && value <= max(later) + error) {
                return snapped(value, error, nearest);
            }
        }
        // swing already closed in
        List<Double> last = samples.subList(n - MIN_SAMPLES, n);
        double middle = (max(last) + min(last)) / 2;
        double halfWidth = (max(last) - min(last)) / 2;
        if (relativeError(middle, halfWidth) <= ACCEPTED) {
            return snapped(middle, halfWidth, nearest);
        }
        throw new UncalculableException(UncalculableReason.LIMIT);
    }

    // richardson on the run before the first turn, null if that isnt enough
    private static double[] beforeNoise(List<Double> samples) {
        int end = 1;
        double direction = 0;
        while (end < samples.size()) {
            double step = samples.get(end) - samples.get(end - 1);
            if (direction != 0 && step * direction < 0) {
                break;
            }
            if (step != 0) {
                direction = Math.signum(step);
            }
            end++;
        }
        if (end < CLEAN_RUN) {
            return null;
        }
        Richardson clean = new Richardson();
        for (int i = 0; i < end; i++) {
            clean.add(samples.get(i));
        }
        List<Double> rest = samples.subList(end, samples.size());
        if (clean.accuracy() > ACCEPTED
                || Math.abs(median(rest) - clean.value) > NOISE_CENTRE * Math.max(1, Math.abs(clean.value))) {
            return null;
        }
        return new double[]{clean.value, clean.error};
    }

    private static double median(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }

    private static double max(List<Double> values) {
        double result = Double.NEGATIVE_INFINITY;
        for (double value : values) {
            result = Math.max(result, value);
        }
        return result;
    }

    private static double min(List<Double> values) {
        double result = Double.POSITIVE_INFINITY;
        for (double value : values) {
            result = Math.min(result, value);
        }
        return result;
    }

    // overflowed going to that inf, and was already shooting off (not 0.89 creeping up)
    private static boolean movesTowards(List<Double> samples, double infinity) {
        int n = samples.size();
        if (n == 0 || Math.signum(samples.get(n - 1)) != Math.signum(infinity)) {
            return false;
        }
        if (n == 1) {
            return true;
        }
        double last = Math.abs(samples.get(n - 1));
        boolean blowingUp = last >= OVERFLOW_EVIDENCE || last >= BLOW_UP * Math.abs(samples.get(n - 2));
        return blowingUp && Math.signum(samples.get(n - 1) - samples.get(n - 2)) == Math.signum(infinity);
    }

    private static boolean accelerates(List<Double> samples) {
        int n = samples.size();
        double last = Math.abs(samples.get(n - 1) - samples.get(n - 2));
        return last >= ACCELERATION * Math.abs(samples.get(n - 2) - samples.get(n - 3));
    }

    // count direction changes, ignore roundoff steps
    private static int turns(List<Double> samples) {
        int turns = 0;
        double previousStep = 0;
        for (int i = 1; i < samples.size(); i++) {
            double step = samples.get(i) - samples.get(i - 1);
            if (Math.abs(step) <= ROUND_OFF * Math.max(1, Math.abs(samples.get(i)))) {
                continue;
            }
            if (step * previousStep < 0) {
                turns++;
            }
            previousStep = step;
        }
        return turns;
    }

    // +1/-1 if samples keep moving same way, else 0
    private static double steadyGrowth(List<Double> samples) {
        int start = Math.max(0, samples.size() - GROWTH_WINDOW);
        double direction = 0;
        double previousStep = 0;
        for (int i = start + 1; i < samples.size(); i++) {
            double step = samples.get(i) - samples.get(i - 1);
            if (step == 0 || !Double.isFinite(step)) {
                return 0;
            }
            if (direction == 0) {
                direction = Math.signum(step);
            } else if (Math.signum(step) != direction || Math.abs(step) < STEADY_GROWTH * Math.abs(previousStep)) {
                return 0;
            }
            previousStep = step;
        }
        return direction;
    }

    // wynn epsilon, handles fractional powers + h log h
    private static double[] wynn(List<Double> samples) {
        int n = samples.size();
        double[] older = new double[n + 1];
        double[] current = new double[n];
        for (int i = 0; i < n; i++) {
            current[i] = samples.get(i);
        }
        double bestValue = Double.NaN;
        double bestError = Double.POSITIVE_INFINITY;
        for (int k = 1; k <= WYNN_COLUMNS && current.length > 1; k++) {
            double[] next = new double[current.length - 1];
            for (int m = 0; m < next.length; m++) {
                next[m] = older[m + 1] + 1 / (current[m + 1] - current[m]);
            }
            older = current;
            current = next;
            if (k % 2 == 1) {
                continue;
            }
            for (int m = 2; m < current.length; m++) {
                double value = current[m];
                double error = Math.max(Math.abs(value - current[m - 1]), Math.abs(value - current[m - 2]));
                if (Double.isFinite(value) && Double.isFinite(error)
                        && relativeError(value, error) <= relativeError(bestValue, bestError)) {
                    bestValue = value;
                    bestError = error;
                }
            }
        }
        return new double[]{bestValue, bestError};
    }

    // within error of 0 -> just 0
    static double snapped(double value, double error, double nearestSample) {
        if (Math.abs(value) <= Math.max(NOISE_FACTOR * error, ROUND_OFF * Math.abs(nearestSample))) {
            return 0;
        }
        return value;
    }

    private static double relativeError(double value, double error) {
        if (!Double.isFinite(value) || !Double.isFinite(error)) {
            return Double.POSITIVE_INFINITY;
        }
        return error / Math.max(1, Math.abs(value));
    }

    // richardson extrap, keep best entry, count bad rows
    private static final class Richardson {
        private final List<double[]> rows = new ArrayList<>();
        private double value = Double.NaN;
        private double error = Double.POSITIVE_INFINITY;
        private int worseRows = 0;
        private double rowValue;
        private double rowError;

        void add(double sample) {
            int i = rows.size();
            double[] row = new double[Math.min(i, RICHARDSON_COLUMNS) + 1];
            row[0] = sample;
            rowValue = Double.NaN;
            rowError = Double.POSITIVE_INFINITY;
            if (i >= 2) {
                consider(sample, Math.max(Math.abs(sample - rows.get(i - 1)[0]),
                        Math.abs(sample - rows.get(i - 2)[0])));
            }
            double factor = 1;
            for (int j = 1; j < row.length; j++) {
                double[] up = rows.get(i - 1);
                factor = factor * SHRINK;
                row[j] = row[j - 1] + (row[j - 1] - up[j - 1]) / (factor - 1);
                double estimate = Math.max(Math.abs(row[j] - row[j - 1]), Math.abs(row[j] - up[j - 1]));
                if (j < up.length) {
                    estimate = Math.max(estimate, Math.abs(row[j] - up[j]));
                }
                consider(row[j], estimate);
            }
            rows.add(row);
            double rowAccuracy = relativeError(rowValue, rowError);
            if (rowAccuracy > SAFE * accuracy()) {
                worseRows++;
            } else {
                worseRows = 0;
            }
            if (rowAccuracy <= accuracy()) {
                value = rowValue;
                error = rowError;
            }
        }

        // best entry is from rows the samples since left behind
        void forget() {
            value = Double.NaN;
            error = Double.POSITIVE_INFINITY;
            worseRows = 0;
        }

        private void consider(double candidate, double candidateError) {
            if (relativeError(candidate, candidateError) <= relativeError(rowValue, rowError)) {
                rowValue = candidate;
                rowError = candidateError;
            }
        }

        double accuracy() {
            return relativeError(value, error);
        }
    }
}
