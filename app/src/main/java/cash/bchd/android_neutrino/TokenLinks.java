package cash.bchd.android_neutrino;

import android.content.Context;
import android.content.Intent;
import android.view.View;

import com.google.android.material.snackbar.Snackbar;

import java.util.List;

import cash.bchd.android_neutrino.wallet.PaymentLink;
import cash.bchd.android_neutrino.wallet.TokenBalance;
import cash.bchd.android_neutrino.wallet.TokenNft;

/**
 * TokenLinks opens a payment link that asks for tokens, from the main screen's scanner or a link
 * opened: the page of the token, or of the NFT it asks for, which opens its send screen filled in
 * from the link, and which Back goes to, or of a collection, to pick the NFTs to send to it. It says
 * so when the wallet doesn't hold what the link asks for.
 */
final class TokenLinks {

    private TokenLinks() {
    }

    /**
     * Route is where a link that asks for tokens goes, among the tokens the wallet holds: the
     * screen of an NFT, of the token, or of its collection to pick NFTs on, or, with why, nowhere.
     */
    static final class Route {
        /** The NFT whose screen opens, or null for the token's. */
        final TokenNft nft;
        /** The token whose screen opens, or null for none. */
        final TokenBalance token;
        /** Why the link opens nothing, or 0. */
        final int refused;

        private Route(TokenNft nft, TokenBalance token, int refused) {
            this.nft = nft;
            this.token = token;
            this.refused = refused;
        }
    }

    /**
     * route returns where the link goes among the tokens held: the NFT it names; for a token held
     * only as NFTs, its only NFT, or else its collection, to pick them on; or the token's screen,
     * for an amount. A link for an NFT, a token or an amount the wallet doesn't hold goes nowhere.
     */
    static Route route(PaymentLink link, List<TokenBalance> held) {
        TokenBalance token = TokenBalance.find(held, link.category);
        if (link.commitment != null) {
            TokenNft nft = token == null ? null : pickNft(token.collection, link.commitment);
            return nft == null ? new Route(null, null, R.string.payment_link_nft_not_held)
                    : new Route(nft, token, 0);
        }
        if (token == null || (token.amount == 0 && token.nfts == 0)) {
            return new Route(null, null, R.string.payment_link_token_not_held);
        }
        if (token.amount == 0) {
            if (link.fungible != null) {
                return new Route(null, null, R.string.payment_link_amount_not_held);
            }
            if (token.collection.size() == 1) {
                return new Route(token.collection.get(0), token, 0);
            }
        }
        return new Route(null, token, 0);
    }

    /**
     * open opens the link, text as it was read, among the tokens the wallet holds, or says on
     * layout why it can't. The screen it opens opens the send screen filled in from the link, or
     * a collection's has NFTs picked to send to it.
     */
    static void open(Context context, View layout, PaymentLink link, String text, List<TokenBalance> held) {
        Route route = route(link, held);
        if (route.refused != 0) {
            say(layout, route.refused);
            return;
        }
        Intent page = route.nft != null ? NftActivity.intent(context, link.category, route.nft)
                : TokenActivity.pageIntent(context, route.token);
        page.putExtra(TokenActivity.EXTRA_SEND_LINK, text);
        context.startActivity(page);
    }

    /**
     * pickNft returns an NFT of the collection with the commitment, or null: one with no
     * capability first, then a mutable one, and a minting one only when there's no other, as a
     * link that names a commitment can't say which of those it means.
     */
    static TokenNft pickNft(List<TokenNft> collection, String commitment) {
        TokenNft best = null;
        for (TokenNft nft : collection) {
            if (nft.commitment.equals(commitment) && (best == null || rank(nft) < rank(best))) {
                best = nft;
            }
        }
        return best;
    }

    private static int rank(TokenNft nft) {
        switch (nft.capability) {
            case NONE:
                return 0;
            case MUTABLE:
                return 1;
            default:
                return 2;
        }
    }

    private static void say(View layout, int message) {
        Snackbar snackbar = Snackbar.make(layout, message, Snackbar.LENGTH_LONG);
        snackbar.setTextMaxLines(5);
        snackbar.show();
    }
}
