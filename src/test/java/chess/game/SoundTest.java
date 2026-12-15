package chess.game;

import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioSystem;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class SoundTest {
    @Test
    void bothSoundsAreDistinctShortPcmRecordings() throws Exception {
        assertFalse(Arrays.equals(samples("move"), samples("capture")));
        assertFalse(Arrays.equals(samples("low-time"), samples("move")));
    }

    private byte[] samples(String name) throws Exception {
        var file = SoundTest.class.getResource("/sounds/" + name + ".wav");
        assertNotNull(file);
        try (var stream = AudioSystem.getAudioInputStream(file)) {
            assertEquals(16, stream.getFormat().getSampleSizeInBits());
            assertEquals(1, stream.getFormat().getChannels());
            assertTrue(stream.getFrameLength() < stream.getFormat().getFrameRate() / 2);
            byte[] bytes = stream.readAllBytes();
            assertTrue(bytes.length > 100);
            assertFalse(Arrays.equals(bytes, new byte[bytes.length]));
            return bytes;
        }
    }
}
