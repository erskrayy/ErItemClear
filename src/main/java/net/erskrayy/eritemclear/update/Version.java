package net.erskrayy.eritemclear.update;

import java.math.BigInteger;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Strict SemVer precedence; an optional v prefix is accepted for GitHub tags. */
public final class Version implements Comparable<Version> {
    private static final String NUMBER = "(0|[1-9][0-9]*)";
    private static final Pattern SEMVER = Pattern.compile("v?" + NUMBER + "\\." + NUMBER + "\\." + NUMBER
            + "(?:-([^+]+))?(?:\\+(.+))?");
    private static final Pattern IDENTIFIER = Pattern.compile("[0-9A-Za-z-]+");
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private final List<BigInteger> core;
    private final List<String> prerelease;
    private final boolean developmentBuild;

    private Version(List<BigInteger> core, List<String> prerelease, String build) {
        this.core = core;
        this.prerelease = prerelease;
        this.developmentBuild = build != null && build.toLowerCase(Locale.ROOT).contains("dev");
    }

    public static Optional<Version> parse(String value) {
        if (value == null) return Optional.empty();
        var matcher = SEMVER.matcher(value);
        if (!matcher.matches()) return Optional.empty();
        List<String> prerelease = matcher.group(4) == null ? List.of() : List.of(matcher.group(4).split("\\.", -1));
        for (String identifier : prerelease) {
            if (!IDENTIFIER.matcher(identifier).matches()
                    || DIGITS.matcher(identifier).matches() && identifier.length() > 1 && identifier.startsWith("0")) {
                return Optional.empty();
            }
        }
        // Iteration avoids regex recursion for long but bounded untrusted GitHub tags.
        if (matcher.group(5) != null) {
            for (String identifier : matcher.group(5).split("\\.", -1)) {
                if (!IDENTIFIER.matcher(identifier).matches()) return Optional.empty();
            }
        }
        return Optional.of(new Version(List.of(new BigInteger(matcher.group(1)),
                new BigInteger(matcher.group(2)), new BigInteger(matcher.group(3))), prerelease, matcher.group(5)));
    }

    public boolean isStable() { return prerelease.isEmpty() && !developmentBuild; }

    public static boolean isNewerStable(String latest, String current) {
        Optional<Version> candidate = parse(latest);
        Optional<Version> installed = parse(current);
        return candidate.isPresent() && installed.isPresent()
                && candidate.get().isStable() && installed.get().isStable()
                && candidate.get().compareTo(installed.get()) > 0;
    }

    @Override
    public int compareTo(Version other) {
        for (int i = 0; i < core.size(); i++) {
            int compared = core.get(i).compareTo(other.core.get(i));
            if (compared != 0) return compared;
        }
        if (prerelease.isEmpty() || other.prerelease.isEmpty()) {
            return Boolean.compare(prerelease.isEmpty(), other.prerelease.isEmpty());
        }
        for (int i = 0; i < Math.min(prerelease.size(), other.prerelease.size()); i++) {
            String left = prerelease.get(i);
            String right = other.prerelease.get(i);
            boolean leftNumeric = DIGITS.matcher(left).matches();
            boolean rightNumeric = DIGITS.matcher(right).matches();
            int compared = leftNumeric && rightNumeric ? new BigInteger(left).compareTo(new BigInteger(right))
                    : leftNumeric != rightNumeric ? (leftNumeric ? -1 : 1) : left.compareTo(right);
            if (compared != 0) return compared;
        }
        return Integer.compare(prerelease.size(), other.prerelease.size());
    }
}
