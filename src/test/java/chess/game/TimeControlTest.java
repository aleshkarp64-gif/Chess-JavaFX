package chess.game;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TimeControlTest {
    @Test
    void eightPresetsHaveLabelsGroupsAndEqualStart() {
        assertEquals(List.of("1+0", "2+1", "3+0", "3+2", "5+0", "10+0", "15+10", "30+0"),
                TimeControl.PRESETS.stream().map(TimeControl::label).toList());
        assertEquals(List.of("Пуля", "Пуля", "Блиц", "Блиц", "Блиц", "Рапид", "Рапид", "Рапид"),
                TimeControl.PRESETS.stream().map(TimeControl::category).toList());
        TimeControl blitz = TimeControl.minutes(3, 2);
        assertEquals(180_000, blitz.initialMillis());
        assertEquals(2_000, blitz.incrementMillis());
        assertEquals("3 минуты каждому, ещё 2 секунды за каждый сделанный ход.", blitz.description());
        assertEquals("1 минута каждому, без прибавки.", TimeControl.minutes(1, 0).description());
        assertTrue(TimeControl.PRESETS.stream().allMatch(TimeControl::allowed));
    }

    @Test
    void freePlayIsNotZeroTime() {
        assertFalse(TimeControl.NONE.timed());
        assertEquals("Без времени", TimeControl.NONE.label());
        assertTrue(TimeControl.NONE.allowed());
        assertFalse(TimeControl.custom("0", "0", "0").valid(), "ноль не заменяет «Без времени»");
    }

    @Test
    void customBoundsAreInclusive() {
        assertFalse(TimeControl.custom("0", "9", "0").valid());
        assertEquals(new TimeControl(10_000, 0), TimeControl.custom("0", "10", "0").control());
        assertEquals(new TimeControl(10_800_000, 60_000), TimeControl.custom("180", "0", "60").control());
        assertEquals("1:30+5", TimeControl.custom("1", "30", "5").control().label());
        assertEquals("0:10+0", TimeControl.custom("0", "10", "0").control().label());
        assertEquals("Классика", TimeControl.custom("180", "0", "0").control().category());

        var tooLong = TimeControl.custom("180", "1", "0");
        assertFalse(tooLong.valid());
        assertTrue(tooLong.errors().containsKey(TimeControl.Field.MINUTES));
        var increment = TimeControl.custom("3", "0", "61");
        assertEquals(List.of(TimeControl.Field.INCREMENT), List.copyOf(increment.errors().keySet()));
    }

    @Test
    void onlyPlainIntegersAreAccepted() {
        for (String bad : new String[]{"", " ", "-1", "1.5", "1,5", "abc", "+3", "12345", "99999999999999999999"}) {
            var check = TimeControl.custom(bad, "0", "0");
            assertFalse(check.valid(), bad);
            assertTrue(check.errors().containsKey(TimeControl.Field.MINUTES), bad);
        }
        var empty = TimeControl.custom("3", "", "2");
        assertEquals("Введи число.", empty.errors().get(TimeControl.Field.SECONDS));
        assertNull(empty.errors().get(TimeControl.Field.MINUTES), "остальные поля без ошибок");
        assertFalse(TimeControl.custom("3", "60", "0").valid());
        assertFalse(TimeControl.custom("181", "0", "0").valid());
    }

    @Test
    void hostRejectsConditionsOutsideTheRules() {
        assertFalse(new TimeControl(9_000, 0).allowed());
        assertFalse(new TimeControl(10_800_001, 0).allowed());
        assertFalse(new TimeControl(60_000, 61_000).allowed());
        assertFalse(new TimeControl(60_500, 0).allowed());
        assertThrows(IllegalArgumentException.class, () -> new TimeControl(-1, 0));
    }
}
