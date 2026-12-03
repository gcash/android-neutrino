package cash.bchd.android_neutrino.tokens;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import cash.bchd.android_neutrino.wallet.TokenNft;

public class NftPicksTest {

    private static final TokenNft A = new TokenNft(TokenNft.Capability.NONE, "01", "aa", 0, 1000);
    private static final TokenNft B = new TokenNft(TokenNft.Capability.MINTING, "02", "aa", 1, 1000);
    // The same commitment as A, in another output.
    private static final TokenNft C = new TokenNft(TokenNft.Capability.NONE, "01", "bb", 0, 1000);

    @Test
    public void unpickingTheLastEndsThePicking() {
        NftPicks picks = new NftPicks();
        assertFalse(picks.toggle(A));
        assertFalse(picks.toggle(C));
        assertEquals(2, picks.size());
        assertFalse(picks.toggle(A));
        assertTrue(picks.toggle(C));
        assertEquals(0, picks.size());
    }

    @Test
    public void sendsThePickedInTheRowsOrder() {
        NftPicks picks = new NftPicks();
        picks.toggle(C);
        picks.toggle(A);
        List<TokenNft> rows = Arrays.asList(A, B, C);
        assertEquals(Arrays.asList(A, C), picks.inOrder(rows, rows));
        picks.pickAll(rows);
        assertEquals(rows, picks.inOrder(rows, rows));
        // Picking all again picks none twice.
        picks.pickAll(rows);
        assertEquals(3, picks.size());
    }

    @Test
    public void thoseNoLongerHeldDropOut() {
        NftPicks picks = new NftPicks();
        assertFalse(picks.keepHeld(Collections.emptyList()));
        picks.toggle(A);
        picks.toggle(B);
        assertFalse(picks.keepHeld(Arrays.asList(B, C)));
        assertEquals(Collections.singletonList(B), picks.inOrder(Arrays.asList(A, B, C), Arrays.asList(A, B, C)));
        assertTrue(picks.keepHeld(Collections.singletonList(C)));

        picks.restore(Arrays.asList("aa:0", "bb:0"));
        assertEquals(Arrays.asList(A, C), picks.inOrder(Arrays.asList(A, B, C), Arrays.asList(A, B, C)));
    }

    @Test
    public void picksRestoredBeforeTheRowsStillNameOnlyThem() {
        // A screen made anew has its picks back before its rows: those picked are still sent,
        // and never all of the collection.
        NftPicks picks = new NftPicks();
        picks.restore(Collections.singletonList("bb:0"));
        List<TokenNft> held = Arrays.asList(A, B, C);
        assertEquals(Collections.singletonList(C), picks.inOrder(Collections.emptyList(), held));
        // Rows set the order; those without one follow.
        picks.restore(Arrays.asList("aa:0", "aa:1", "bb:0"));
        assertEquals(Arrays.asList(C, A, B), picks.inOrder(Arrays.asList(C, A), held));
        // None picked, or none of them held, is none.
        picks.restore(Collections.emptyList());
        assertEquals(Collections.emptyList(), picks.inOrder(held, held));
        picks.restore(Collections.singletonList("cc:9"));
        assertEquals(Collections.emptyList(), picks.inOrder(held, held));
    }
}
