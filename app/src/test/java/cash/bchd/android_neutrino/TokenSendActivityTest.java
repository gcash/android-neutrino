package cash.bchd.android_neutrino;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import cash.bchd.android_neutrino.wallet.PaymentLink;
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

    private static final String CATEGORY = "0afd5f9ad130d043f627fad3b422ab17cfb5ff0fc69e4782eea7bd0853948428";
    private static final String OTHER = "aa" + "00".repeat(31);
    private static final String ADDRESS = "zr7fzmep8g7h7ymfxy74lgc0v950j3r295z4y4gq0v";

    private static PaymentLink link(String query) throws Exception {
        return PaymentLink.parse("bitcoincash:" + ADDRESS + "?" + query, 0);
    }

    @Test
    public void paysLinksOnlyAsTheyAsk() throws Exception {
        List<TokenNft> one = Collections.singletonList(A);
        // What the screen can pay.
        assertEquals(0, TokenSendActivity.linkRefusal(link("c=" + CATEGORY + "&f=5"), CATEGORY, false, null));
        assertEquals(0, TokenSendActivity.linkRefusal(link("c=" + CATEGORY + "&n=01"), CATEGORY, true, one));
        assertEquals(0, TokenSendActivity.linkRefusal(link("c=" + CATEGORY), CATEGORY, true, Arrays.asList(A, B)));
        // A link for BCH with nothing beyond an address, a message and a name.
        assertEquals(0, TokenSendActivity.linkRefusal(link("message=rent&label=Shop"), CATEGORY, false, null));
        // What it would pay as something else.
        assertEquals(R.string.payment_link_other_token,
                TokenSendActivity.linkRefusal(link("c=" + OTHER + "&f=5"), CATEGORY, false, null));
        assertEquals(R.string.payment_link_amount_and_nft,
                TokenSendActivity.linkRefusal(link("c=" + CATEGORY + "&f=5&n=01"), CATEGORY, true, one));
        assertEquals(R.string.payment_link_asks_nft,
                TokenSendActivity.linkRefusal(link("c=" + CATEGORY + "&n=01"), CATEGORY, false, null));
        assertEquals(R.string.payment_link_asks_amount,
                TokenSendActivity.linkRefusal(link("c=" + CATEGORY + "&f=5"), CATEGORY, true, one));
        assertEquals(R.string.payment_link_other_nft,
                TokenSendActivity.linkRefusal(link("c=" + CATEGORY + "&n=02"), CATEGORY, true, one));
        // A link for BCH, which a send of tokens would leave unpaid, on either screen.
        assertEquals(R.string.payment_link_asks_bch,
                TokenSendActivity.linkRefusal(link("amount=1"), CATEGORY, false, null));
        assertEquals(R.string.payment_link_asks_bch,
                TokenSendActivity.linkRefusal(link("s=5000"), CATEGORY, true, one));
        assertEquals(R.string.payment_link_asks_bch, TokenSendActivity.linkRefusal(
                PaymentLink.parse("bitcoincash:?r=https://example.com/i/1", 0), CATEGORY, false, null));
        // On a screen for NFTs, an amount is refused before the NFTs are known too.
        assertEquals(R.string.payment_link_asks_amount,
                TokenSendActivity.linkRefusal(link("c=" + CATEGORY + "&f=5"), CATEGORY, true, null));
        // An NFT named is one NFT, not one of several sent.
        assertEquals(R.string.payment_link_other_nft,
                TokenSendActivity.linkRefusal(link("c=" + CATEGORY + "&n=01"), CATEGORY, true, Arrays.asList(A, C)));
    }

    @Test
    public void asksForTheFloorAsNoAmount() throws Exception {
        assertEquals(0, TokenSendActivity.linkSatoshis(link("c=" + CATEGORY)));
        assertEquals(0, TokenSendActivity.linkSatoshis(link("c=" + CATEGORY + "&s=600")));
        assertEquals(0, TokenSendActivity.linkSatoshis(link("c=" + CATEGORY + "&s=1000")));
        assertEquals(1001, TokenSendActivity.linkSatoshis(link("c=" + CATEGORY + "&s=1001")));
    }

    @Test
    public void plansTheCallThatPaysAsAsked() {
        assertEquals(TokenSendActivity.Call.CREATE_AMOUNT, TokenSendActivity.plan(false, false, 0, 0));
        assertEquals(TokenSendActivity.Call.CREATE_AMOUNT, TokenSendActivity.plan(false, false, 0, 5000));
        assertEquals(TokenSendActivity.Call.SWEEP_AMOUNT, TokenSendActivity.plan(true, false, 0, 0));
        assertEquals(TokenSendActivity.Call.SWEEP_NFTS, TokenSendActivity.plan(false, true, 1, 0));
        assertEquals(TokenSendActivity.Call.SWEEP_NFTS, TokenSendActivity.plan(false, true, 3, 0));
        assertEquals(TokenSendActivity.Call.CREATE_NFT, TokenSendActivity.plan(false, true, 1, 5000));
        // The BCH a link asks for has no output to go on.
        assertNull(TokenSendActivity.plan(true, false, 0, 5000));
        assertNull(TokenSendActivity.plan(false, true, 3, 5000));
    }
}
