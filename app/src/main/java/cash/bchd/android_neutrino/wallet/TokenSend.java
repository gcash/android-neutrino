package cash.bchd.android_neutrino.wallet;

import com.google.common.io.BaseEncoding;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import walletrpc.Api;

/**
 * TokenSend is what a transaction that sends a token does, as the confirmation screen shows it,
 * read from the outputs the wallet describes for the transaction it created, which is the one the
 * screen signs: the token's fungible amount or NFTs it pays, the BCH that goes with them, and the
 * fee.
 *
 * It refuses a transaction that does anything else, so that the screen never shows one thing and
 * signs another: every output that isn't change must pay the recipient, hold only the token sent,
 * and the token must go, as an NFT or a fungible amount, never both at once.
 */
public final class TokenSend {

    /** Sent is an NFT the transaction pays, by its commitment and capability. */
    public static final class Sent {
        public final String commitment;
        public final TokenNft.Capability capability;

        Sent(String commitment, TokenNft.Capability capability) {
            this.commitment = commitment;
            this.capability = capability;
        }
    }

    /** UnexpectedTransaction is thrown for a transaction that doesn't do what was asked. */
    public static final class UnexpectedTransaction extends Exception {
        UnexpectedTransaction(String message) {
            super(message);
        }
    }

    public final String category;
    /** The fungible amount the transaction pays the recipient, in base units. */
    public final long fungibleSent;
    /** The NFTs it pays the recipient, in the transaction's order. */
    public final List<Sent> nftsSent;
    /** The BCH, in satoshis, that goes to the recipient with the tokens. */
    public final long bchSent;
    /** The network fee, in satoshis. */
    public final long fee;

    private TokenSend(String category, long fungibleSent, List<Sent> nftsSent, long bchSent, long fee) {
        this.category = category;
        this.fungibleSent = fungibleSent;
        this.nftsSent = Collections.unmodifiableList(nftsSent);
        this.bchSent = bchSent;
        this.fee = fee;
    }

    /** sendsNfts returns whether the transaction sends NFTs, rather than a fungible amount. */
    public boolean sendsNfts() {
        return !nftsSent.isEmpty();
    }

    /** total returns the BCH the send costs the wallet: what goes with the tokens and the fee. */
    public long total() {
        return bchSent + fee;
    }

    /**
     * nftRows returns the NFTs sent as rows of the collection's list show them, by commitment and
     * capability, each told apart by its place in the transaction, as the outputs aren't the
     * wallet's yet.
     */
    public List<TokenNft> nftRows() {
        List<TokenNft> rows = new ArrayList<>(nftsSent.size());
        for (int i = 0; i < nftsSent.size(); i++) {
            Sent nft = nftsSent.get(i);
            rows.add(new TokenNft(nft.capability, nft.commitment, "", i, 0));
        }
        return rows;
    }

    /**
     * expect throws unless the send is the kind asked for: NFTs, each one of picked, unless picked
     * is null for any of the token's, or else a fungible amount.
     */
    public void expect(boolean nfts, List<TokenNft> picked) throws UnexpectedTransaction {
        if (sendsNfts() != nfts) {
            throw new UnexpectedTransaction(nfts ? "a fungible amount, not NFTs" : "NFTs, not a fungible amount");
        }
        if (nfts && picked != null && !sendsOnly(picked)) {
            throw new UnexpectedTransaction("an NFT that wasn't picked");
        }
    }

    /**
     * picks writes NFTs picked for a send as an intent carries them, by capability and commitment,
     * which is what sendsOnly compares, for the confirmation screen to check the send against.
     */
    public static ArrayList<String> picks(List<TokenNft> picked) {
        ArrayList<String> out = new ArrayList<>(picked.size());
        for (TokenNft nft : picked) {
            out.add(nft.capability.name() + ":" + nft.commitment);
        }
        return out;
    }

    /**
     * fromPicks reads what picks wrote, or returns null for null, any of the token's NFTs.
     */
    public static List<TokenNft> fromPicks(List<String> picks) {
        if (picks == null) {
            return null;
        }
        List<TokenNft> out = new ArrayList<>(picks.size());
        for (String pick : picks) {
            int colon = pick.indexOf(':');
            out.add(new TokenNft(TokenNft.Capability.valueOf(pick.substring(0, colon)),
                    pick.substring(colon + 1), "", 0, 0));
        }
        return out;
    }

    /**
     * sendsOnly returns whether every NFT sent is one of those picked, each at most once, by its
     * commitment and capability, as a send of picked NFTs must send no other.
     */
    public boolean sendsOnly(List<TokenNft> picked) {
        List<TokenNft> left = new ArrayList<>(picked);
        for (Sent nft : nftsSent) {
            boolean found = false;
            for (int i = 0; i < left.size(); i++) {
                TokenNft candidate = left.get(i);
                if (candidate.commitment.equals(nft.commitment) && candidate.capability == nft.capability) {
                    left.remove(i);
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    /**
     * of reads the outputs of a transaction that sends category to recipient, with fee, or throws
     * if it does more or other than that.
     */
    public static TokenSend of(String category, String recipient, List<Api.CreatedOutput> outputs, long fee)
            throws UnexpectedTransaction {
        String to = bare(recipient);
        long fungibleSent = 0;
        List<Sent> nftsSent = new ArrayList<>();
        long bchSent = 0;
        for (Api.CreatedOutput out : outputs) {
            if (out.getChange()) {
                continue;
            }
            boolean holdsToken = out.hasToken();
            if (!bare(out.getAddress()).equals(to)) {
                throw new UnexpectedTransaction("an output pays " + out.getAddress() + ", not " + recipient);
            }
            if (!holdsToken || !out.getToken().getCategory().equals(category)) {
                throw new UnexpectedTransaction("an output to the recipient doesn't hold the token");
            }
            Api.TokenData token = out.getToken();
            if (token.getHasNft()) {
                if (token.getAmount() != 0) {
                    throw new UnexpectedTransaction("an NFT goes with a fungible amount");
                }
                nftsSent.add(new Sent(BaseEncoding.base16().lowerCase().encode(token.getCommitment().toByteArray()),
                        TokenBalance.capability(token.getCapability())));
            } else {
                fungibleSent = Math.addExact(fungibleSent, token.getAmount());
            }
            bchSent = Math.addExact(bchSent, out.getAmount());
        }
        if (nftsSent.isEmpty() == (fungibleSent == 0)) {
            throw new UnexpectedTransaction("the transaction sends the token's NFTs and fungible amount, or neither");
        }
        if (fee < 0) {
            throw new UnexpectedTransaction("a negative fee");
        }
        return new TokenSend(category, fungibleSent, nftsSent, bchSent, fee);
    }

    // bare returns an address without its prefix, lowercased, as the wallet writes one with its
    // prefix and the user may write it without, or in capitals.
    static String bare(String address) {
        String lower = address.trim().toLowerCase(Locale.ROOT);
        int colon = lower.indexOf(':');
        return colon < 0 ? lower : lower.substring(colon + 1);
    }
}
