package cash.bchd.android_neutrino;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import cash.bchd.android_neutrino.wallet.PaymentLink;
import cash.bchd.android_neutrino.wallet.TokenBalance;
import cash.bchd.android_neutrino.wallet.TokenNft;

public class TokenLinksTest {

    private static TokenNft nft(TokenNft.Capability capability, String commitment, int index) {
        return new TokenNft(capability, commitment, "aa", index, 1000);
    }

    @Test
    public void takesAnNftWithNoCapabilityFirstThenMutableThenMinting() {
        TokenNft minting = nft(TokenNft.Capability.MINTING, "01", 0);
        TokenNft mutable = nft(TokenNft.Capability.MUTABLE, "01", 1);
        TokenNft plain = nft(TokenNft.Capability.NONE, "01", 2);
        TokenNft other = nft(TokenNft.Capability.NONE, "02", 3);
        assertSame(plain, TokenLinks.pickNft(Arrays.asList(minting, mutable, plain, other), "01"));
        assertSame(mutable, TokenLinks.pickNft(Arrays.asList(minting, mutable, other), "01"));
        assertSame(minting, TokenLinks.pickNft(Arrays.asList(other, minting), "01"));
        assertNull(TokenLinks.pickNft(Arrays.asList(minting, mutable, plain), "02aa"));
        assertNull(TokenLinks.pickNft(Collections.emptyList(), ""));
        // An empty commitment is one too.
        TokenNft empty = nft(TokenNft.Capability.NONE, "", 4);
        assertSame(empty, TokenLinks.pickNft(Arrays.asList(plain, empty), ""));
    }

    private static final String ADDRESS = "zr7fzmep8g7h7ymfxy74lgc0v950j3r295z4y4gq0v";
    private static final String FUNGIBLE = "aa" + "00".repeat(31);
    private static final String COLLECTION = "bb" + "00".repeat(31);
    private static final String BOTH = "cc" + "00".repeat(31);
    private static final String ONE = "dd" + "00".repeat(31);

    private static PaymentLink link(String query) throws Exception {
        return PaymentLink.parse("bitcoincash:" + ADDRESS + "?" + query, 0);
    }

    @Test
    public void routesLinksToWhatTheyAskFor() throws Exception {
        TokenNft first = nft(TokenNft.Capability.NONE, "01", 0);
        TokenNft second = nft(TokenNft.Capability.NONE, "02", 1);
        TokenNft only = nft(TokenNft.Capability.NONE, "05", 2);
        List<TokenBalance> held = Arrays.asList(
                new TokenBalance(FUNGIBLE, 500, 0, 0, Collections.emptyList()),
                new TokenBalance(COLLECTION, 0, 2, 0, Arrays.asList(first, second)),
                new TokenBalance(BOTH, 300, 1, 0, Collections.singletonList(first)),
                new TokenBalance(ONE, 0, 1, 0, Collections.singletonList(only)));

        // An amount goes to the token's screen.
        TokenLinks.Route route = TokenLinks.route(link("c=" + FUNGIBLE + "&f=10"), held);
        assertEquals(0, route.refused);
        assertNull(route.nft);
        assertEquals(FUNGIBLE, route.token.category);
        // An NFT named goes to its screen.
        route = TokenLinks.route(link("c=" + COLLECTION + "&n=02"), held);
        assertSame(second, route.nft);
        // A collection's link that names none goes to the collection, to pick them.
        route = TokenLinks.route(link("c=" + COLLECTION), held);
        assertNull(route.nft);
        assertEquals(COLLECTION, route.token.category);
        // One NFT alone is the one, as there's nothing to pick.
        assertSame(only, TokenLinks.route(link("c=" + ONE), held).nft);
        // A token held both ways goes to its screen, for an amount.
        assertEquals(BOTH, TokenLinks.route(link("c=" + BOTH), held).token.category);

        // What the wallet doesn't hold goes nowhere, saying why.
        assertEquals(R.string.payment_link_nft_not_held,
                TokenLinks.route(link("c=" + COLLECTION + "&n=09"), held).refused);
        assertEquals(R.string.payment_link_token_not_held,
                TokenLinks.route(link("c=" + "ee" + "00".repeat(31)), held).refused);
        assertEquals(R.string.payment_link_amount_not_held,
                TokenLinks.route(link("c=" + COLLECTION + "&f=5"), held).refused);
        assertEquals(R.string.payment_link_amount_not_held,
                TokenLinks.route(link("c=" + ONE + "&f=5"), held).refused);
    }
}
