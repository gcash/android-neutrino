package cash.bchd.android_neutrino;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import walletrpc.Api;

public class AddressRulesTest {

    private static Api.ValidateAddressResponse checked(boolean valid, boolean tokenAware, boolean legacy,
                                                       boolean scriptHash) {
        return Api.ValidateAddressResponse.newBuilder().setValid(valid).setTokenAware(tokenAware)
                .setLegacy(legacy).setScriptHash(scriptHash).build();
    }

    @Test
    public void sendsToCashAddrAndLegacyKeyAddresses() {
        // q and p, and a legacy 1 address, for BCH.
        assertEquals(0, AddressRules.problem(checked(true, false, false, false), false));
        assertEquals(0, AddressRules.problem(checked(true, false, false, true), false));
        assertEquals(0, AddressRules.problem(checked(true, false, true, false), false));
        // z and r, for tokens and BCH alike.
        assertEquals(0, AddressRules.problem(checked(true, true, false, false), true));
        assertEquals(0, AddressRules.problem(checked(true, true, false, true), true));
        assertEquals(0, AddressRules.problem(checked(true, true, false, false), false));
    }

    @Test
    public void refusesWhatMayNotBeSpendable() {
        assertEquals(R.string.invalid_bitcoin_cash_address, AddressRules.problem(checked(false, false, false, false), false));
        // A legacy 3 address may be BTC's wrapped SegWit.
        assertEquals(R.string.legacy_script_address, AddressRules.problem(checked(true, false, true, true), false));
        assertEquals(R.string.legacy_script_address, AddressRules.problem(checked(true, false, true, true), true));
        // Tokens need a token-aware address, which a legacy one never is.
        assertEquals(R.string.token_address_needed, AddressRules.problem(checked(true, false, false, false), true));
        assertEquals(R.string.token_address_needed, AddressRules.problem(checked(true, false, true, false), true));
    }
}
