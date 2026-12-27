package cash.bchd.android_neutrino;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import cash.bchd.android_neutrino.wallet.TransactionData;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ShownTransactionTest {

    private static TransactionData tx(String txid, int height) {
        return new TransactionData(txid, true, "", 1000, "$0.01", "usd", 1600000000L, "", height);
    }

    // It's unmined, mined, and unmined again as a reorg takes its block out of the chain.
    @Test
    public void followsTheTransactionThroughItsBlocks() {
        ShownTransaction shown = new ShownTransaction(tx("a", 0));
        assertEquals(0, TransactionRows.confirmations(shown.get(), 100));

        assertTrue(shown.follow(Arrays.asList(tx("b", 101), tx("a", 101))));
        assertEquals("a", shown.get().getTxid());
        assertEquals(1, TransactionRows.confirmations(shown.get(), 101));
        assertEquals(10, TransactionRows.confirmations(shown.get(), 110));

        assertTrue(shown.follow(Collections.singletonList(tx("a", 0))));
        assertEquals(0, TransactionRows.confirmations(shown.get(), 110));
    }

    @Test
    public void isGoneOnceAListThatHadItDoesnt() {
        ShownTransaction shown = new ShownTransaction(tx("a", 0));
        // A recreated screen's list is empty until it's read.
        assertTrue(shown.follow(Collections.emptyList()));
        assertEquals("a", shown.get().getTxid());

        assertTrue(shown.follow(Collections.singletonList(tx("a", 0))));
        assertFalse(shown.follow(Collections.singletonList(tx("b", 0))));
    }
}
