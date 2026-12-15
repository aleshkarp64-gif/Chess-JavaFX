package chess.game;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClockTextTest {
    private static long ms(long millis) {
        return millis * 1_000_000;
    }

    @Test
    void formatsByRangeAndRoundsUp() {
        assertEquals("03:00", ClockText.format(ms(180_000)));
        assertEquals("02:53", ClockText.format(ms(172_001)));
        assertEquals("1:05:00", ClockText.format(ms(3_900_000)));
        assertEquals("3:00:00", ClockText.format(ms(10_800_000)));
        assertEquals("1:00:00", ClockText.format(ms(3_599_500)));
        assertEquals("01:00", ClockText.format(ms(59_001)));
        assertEquals("00:10", ClockText.format(ms(10_000)));
        assertEquals("00:10", ClockText.format(ms(9_950)));
        assertEquals("00:09,9", ClockText.format(ms(9_900)));
        assertEquals("00:09,8", ClockText.format(ms(9_710)));
        assertEquals("00:00,1", ClockText.format(1), "ноль только после истечения");
        assertEquals("00:00,0", ClockText.format(0));
    }

    @Test
    void widthStaysFixedWithinRange() {
        for (long millis = 1; millis <= 9_900; millis += 37) {
            assertEquals(7, ClockText.format(ms(millis)).length(), Long.toString(millis));
        }
        for (long millis = 10_000; millis < 3_599_000; millis += 997) {
            assertEquals(5, ClockText.format(ms(millis)).length(), Long.toString(millis));
        }
    }

    @Test
    void warningStartsAtTenSeconds() {
        assertTrue(ClockText.low(ms(10_000)));
        assertFalse(ClockText.low(ms(10_001)));
        assertEquals("2 минуты 53 секунды", ClockText.spoken(ms(173_000)));
        assertEquals("8,4 секунды", ClockText.spoken(ms(8_400)));
    }
}
