package cash.bchd.android_neutrino;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import cash.bchd.android_neutrino.wallet.Network;

public class PaymentLinksTest {

    private static final String ADDRESS = "qr7fzmep8g7h7ymfxy74lgc0v950j3r2959lhtxxsl";
    private static final String CATEGORY = "0afd5f9ad130d043f627fad3b422ab17cfb5ff0fc69e4782eea7bd0853948428";
    private static final long NOW = 1_800_000_000L;

    @Test
    public void paysLinksForBchOnItsNetwork() {
        PaymentLinks.Check check = PaymentLinks.check("bitcoincash:" + ADDRESS + "?amount=0.1",
                Network.MAINNET, NOW);
        assertEquals(0, check.refused);
        assertEquals(Long.valueOf(10_000_000L), check.link.satoshis);
        // Text that isn't a link is an address, which is no refusal.
        check = PaymentLinks.check(ADDRESS, Network.MAINNET, NOW);
        assertEquals(0, check.refused);
        assertNull(check.link);
    }

    @Test
    public void refusesWhatItCantPayAsAsked() {
        PaymentLinks.Check check = PaymentLinks.check("bchtest:" + ADDRESS, Network.MAINNET, NOW);
        assertEquals(R.string.payment_link_other_network, check.refused);
        assertNotNull(check.linkNetwork);
        assertEquals(R.string.payment_link_btc,
                PaymentLinks.check("bitcoin:1BoatSLRHtKNngkdXEeobR76b53LETtpyT", Network.MAINNET, NOW).refused);
        assertEquals(R.string.payment_link_expired,
                PaymentLinks.check("bitcoincash:" + ADDRESS + "?e=1", Network.MAINNET, NOW).refused);
        check = PaymentLinks.check("bitcoincash:" + ADDRESS + "?req-thing=1", Network.MAINNET, NOW);
        assertEquals(R.string.payment_link_required_parameter, check.refused);
        assertEquals("thing", check.parameter);
        assertEquals(R.string.payment_link_malformed,
                PaymentLinks.check("bitcoincash:" + ADDRESS + "?amount=x", Network.MAINNET, NOW).refused);
        // The BCH screen can't send tokens, so a link for them isn't paid with its BCH alone.
        assertEquals(R.string.payment_link_tokens,
                PaymentLinks.check("bitcoincash:" + ADDRESS + "?c=" + CATEGORY + "&s=1000", Network.MAINNET, NOW).refused);
    }
}
