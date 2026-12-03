package net.erskrayy.eritemclear.update;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VersionTest {
    @Test
    void onlyStrictlyNewerStableReleasesNotifyStableInstallations() {
        assertTrue(Version.isNewerStable("v2.0.0", "1.9.9"));
        assertFalse(Version.isNewerStable("1.9.9", "v2.0.0"));
        assertFalse(Version.isNewerStable("v2.0.0+build.2", "2.0.0+build.1"));
        assertFalse(Version.isNewerStable("2.1.0-rc.1", "2.0.0"));
        for (String current : List.of("2.0.0-dev", "2.0.0-rc.1", "2.0.0+DEV", "dev", "1.2-SNAPSHOT")) {
            assertFalse(Version.isNewerStable("3.0.0", current), current);
        }
        assertFalse(Version.isNewerStable("3.0.0+dev", "2.0.0"));
    }

    @Test
    void semverPrecedenceUsesNumericIdentifiersAndIgnoresBuildMetadata() {
        List<String> ascending = List.of("1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta",
                "1.0.0-beta", "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0-rc.1", "1.0.0");
        for (int i = 1; i < ascending.size(); i++) {
            assertTrue(version(ascending.get(i)).compareTo(version(ascending.get(i - 1))) > 0);
        }
        assertEquals(0, version("v2.0.0+one").compareTo(version("2.0.0+two")));
        assertTrue(version("10.0.0").compareTo(version("2.99.99")) > 0);
        assertTrue(version("999999999999999999999999.0.0").compareTo(version("2.0.0")) > 0);
    }

    @Test
    void invalidOrPartialVersionsAreRejectedWithoutThrowing() {
        for (String invalid : List.of("", "2", "1.2", "01.2.3", "1.02.3", "1.2.03", "1.2.3-01",
                "1.2.3-", "1.2.3+", "1.2.3-a..b", " 1.2.3", "<red>9.0.0", "1.2.3\n")) {
            assertTrue(Version.parse(invalid).isEmpty(), invalid);
            assertFalse(Version.isNewerStable(invalid, "1.0.0"));
        }
        assertTrue(Version.parse(null).isEmpty());
        assertTrue(Version.parse("1.2.3-0+001").isPresent());
    }

    @Test
    void tagsWithinTheResponseLimitCannotExhaustTheParserStack() {
        String identifiers = "a.".repeat(4_000) + "a";
        try {
            assertTrue(Version.parse("1.2.3-" + identifiers).isPresent());
            assertTrue(Version.parse("1.2.3+" + identifiers).isPresent());
        } catch (StackOverflowError failure) {
            fail("a bounded GitHub tag must not overflow the SemVer parser stack");
        }
    }

    private Version version(String value) { return Version.parse(value).orElseThrow(); }
}
