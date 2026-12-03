package cash.bchd.android_neutrino;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import cash.bchd.android_neutrino.wallet.TokenNft;

public class TokenSendActivityTest {

    private static final TokenNft A = new TokenNft(TokenNft.Capability.NONE, "01", "aa", 0, 1000);
    private static final TokenNft B = new TokenNft(TokenNft.Capability.MINTING, "02", "aa", 1, 1000);
    private static final TokenNft C = new TokenNft(TokenNft.Capability.NONE, "01", "bb", 0, 1000);

    @Test
    public void picksTheNamedInTheirOrder() {
        List<TokenNft> held = Arrays.asList(A, B, C);
        // None named is none picked, never all of them.
        assertEquals(Collections.emptyList(), TokenSendActivity.pick(held, Collections.emptyList()));
        // In the order named, told apart by output, though two share a commitment.
        assertEquals(Arrays.asList(C, A), TokenSendActivity.pick(held, Arrays.asList("bb:0", "aa:0")));
        // One no longer held is left out, and one named twice is picked once.
        assertEquals(Collections.singletonList(B),
                TokenSendActivity.pick(held, Arrays.asList("cc:3", "aa:1", "aa:1")));
    }
}
