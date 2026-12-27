package org.haruyq.mediasystems.screen;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ScreenSoundTest {
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "CMS_NATIVE_TEST", matches = "1")
    void invalidSourceStopsWithoutExitingTheGame() throws Exception {
        try (var sound = new ScreenSound(java.util.List.of(java.util.List.of("include", "0")), () -> 100, bytes -> { })) {
            assertEquals(0, sound.level);
        }
    }

    @Test
    void resolvesSupportedPlatforms() {
        assertEquals("windows-x86_64", ScreenSound.platform("Windows 11", "amd64"));
        assertEquals("windows-aarch64", ScreenSound.platform("Windows 11", "aarch64"));
        assertEquals("linux-x86_64", ScreenSound.platform("Linux", "amd64"));
        assertEquals("linux-aarch64", ScreenSound.platform("Linux", "aarch64"));
        assertEquals("macos-x86_64", ScreenSound.platform("Mac OS X", "x86_64"));
        assertEquals("macos-aarch64", ScreenSound.platform("Mac OS X", "aarch64"));
        assertNull(ScreenSound.platform("FreeBSD", "amd64"));
        assertNull(ScreenSound.platform("Linux", "x86"));
    }
}
