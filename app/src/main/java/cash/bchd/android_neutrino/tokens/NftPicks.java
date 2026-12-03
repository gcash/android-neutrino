package cash.bchd.android_neutrino.tokens;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cash.bchd.android_neutrino.wallet.TokenNft;

/**
 * NftPicks is the NFTs of a collection picked to send, by the outputs that hold them. Unpicking
 * the last ends the picking, and those the wallet no longer holds drop out.
 */
public final class NftPicks {

    private final Set<String> keys = new LinkedHashSet<>();

    /**
     * toggle picks the NFT, or unpicks it if it was, and returns whether that left none picked,
     * which ends the picking.
     */
    public boolean toggle(TokenNft nft) {
        String key = nft.outpoint();
        if (keys.remove(key)) {
            return keys.isEmpty();
        }
        keys.add(key);
        return false;
    }

    /** pickAll picks all of the NFTs. */
    public void pickAll(List<TokenNft> nfts) {
        for (TokenNft nft : nfts) {
            keys.add(nft.outpoint());
        }
    }

    /**
     * keepHeld drops those picked that aren't among the NFTs held, and returns whether that left
     * none of some picked, as when they were sent elsewhere.
     */
    public boolean keepHeld(List<TokenNft> held) {
        if (keys.isEmpty()) {
            return false;
        }
        Set<String> heldKeys = new HashSet<>();
        for (TokenNft nft : held) {
            heldKeys.add(nft.outpoint());
        }
        keys.retainAll(heldKeys);
        return keys.isEmpty();
    }

    /**
     * inOrder returns the NFTs of held that are picked, in the order of the rows shown, and after
     * them, in held's order, those picked that have no row yet, as when picks restored with the
     * screen come back before its rows. It never returns more than is picked, so none picked, or
     * none of them held, returns none.
     */
    public List<TokenNft> inOrder(List<TokenNft> shown, List<TokenNft> held) {
        Map<String, TokenNft> pickedHeld = new LinkedHashMap<>();
        for (TokenNft nft : held) {
            String key = nft.outpoint();
            if (keys.contains(key)) {
                pickedHeld.put(key, nft);
            }
        }
        List<TokenNft> picked = new ArrayList<>();
        for (TokenNft nft : shown) {
            TokenNft found = pickedHeld.remove(nft.outpoint());
            if (found != null) {
                picked.add(found);
            }
        }
        picked.addAll(pickedHeld.values());
        return picked;
    }

    public int size() {
        return keys.size();
    }

    /** keys returns the outputs of those picked, which the rows check. */
    public Set<String> keys() {
        return keys;
    }

    /** restore picks again the NFTs of keys, as for a screen made anew. */
    public void restore(Collection<String> saved) {
        keys.clear();
        keys.addAll(saved);
    }
}
