package cash.bchd.android_neutrino.wallet;

/**
 * Addresses are the forms of one of the wallet's addresses: the plain one, the token-aware one,
 * which wallets send CashTokens to as well as BCH, and the legacy one, which older wallets and
 * services ask for.
 */
public final class Addresses {

    public final String plain;
    public final String tokenAware;
    // The legacy form, a 1 address on mainnet, or null if the wallet gives none.
    public final String legacy;

    Addresses(String plain, String tokenAware, String legacy) {
        this.plain = plain;
        this.tokenAware = tokenAware;
        this.legacy = legacy;
    }

    /**
     * Answer is what the wallet says its current address is: in the form asked for, and in the
     * legacy form, empty if it has none.
     */
    static final class Answer {
        final String address;
        final String legacy;

        Answer(String address, String legacy) {
            this.address = address;
            this.legacy = legacy;
        }
    }

    interface Current {
        // address returns the wallet's current address, in its token-aware form if tokenAware.
        Answer address(boolean tokenAware) throws Exception;
    }

    /**
     * current returns the forms of the wallet's current address, which it asks for one at a
     * time. The wallet moves on to its next address once a payment to the current one comes in,
     * so it asks again until the plain form after the token-aware one is the one before it. The
     * legacy form comes with that last plain one, so all three are of one address.
     */
    static Addresses current(Current wallet) throws Exception {
        String plain = wallet.address(false).address;
        while (true) {
            String tokenAware = wallet.address(true).address;
            Answer after = wallet.address(false);
            if (after.address.equals(plain)) {
                String legacy = after.legacy.isEmpty() ? null : after.legacy;
                return new Addresses(plain, tokenAware, legacy);
            }
            plain = after.address;
        }
    }
}
