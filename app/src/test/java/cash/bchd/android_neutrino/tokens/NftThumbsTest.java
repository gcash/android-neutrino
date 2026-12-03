package cash.bchd.android_neutrino.tokens;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class NftThumbsTest {

    @Test
    public void showsFiveThenCountsTheRest() {
        assertEquals(1, NftThumbs.shown(1));
        assertEquals(0, NftThumbs.more(1));
        assertEquals(5, NftThumbs.shown(5));
        assertEquals(0, NftThumbs.more(5));
        // "+1" rather than five and a sixth that would need more room.
        assertEquals(5, NftThumbs.shown(6));
        assertEquals(1, NftThumbs.more(6));
        assertEquals(5, NftThumbs.shown(12));
        assertEquals(7, NftThumbs.more(12));
    }
}
