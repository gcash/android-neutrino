package cash.bchd.android_neutrino;

import walletrpc.Api;

/**
 * AddressRules says whether a send can go to an address, as the wallet checked it, the same for
 * the BCH send screen and a token's.
 */
final class AddressRules {

    private AddressRules() {
    }

    /**
     * problem returns why a send can't go to the address checked, as a string's ID, or 0 if it
     * can: one that isn't valid; a legacy script address, a 3 one, or 2 on the test networks,
     * which may well be a BTC one, wrapping a SegWit script that BCH sent to can't easily be spent
     * from; or, for tokens, one that isn't token-aware. A legacy key address, a 1 one, is fine.
     */
    static int problem(Api.ValidateAddressResponse checked, boolean tokens) {
        if (!checked.getValid()) {
            return R.string.invalid_bitcoin_cash_address;
        }
        if (checked.getLegacy() && checked.getScriptHash()) {
            return R.string.legacy_script_address;
        }
        if (tokens && !checked.getTokenAware()) {
            return R.string.token_address_needed;
        }
        return 0;
    }

    /** Refused is an address a send can't go to, with what to say of it. */
    static final class Refused extends Exception {
        final int message;

        Refused(int message) {
            this.message = message;
        }
    }
}
