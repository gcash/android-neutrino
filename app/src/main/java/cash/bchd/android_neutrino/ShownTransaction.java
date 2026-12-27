package cash.bchd.android_neutrino;

import java.util.List;

import cash.bchd.android_neutrino.wallet.TransactionData;

/**
 * ShownTransaction is the transaction whose details show, as the last list of the wallet's
 * transactions has it, as a block, a reorg or a double spend changes it while they do.
 */
final class ShownTransaction {

    private TransactionData tx;
    // Whether a list had it, as one that's still being read, such as a recreated screen's first,
    // doesn't have it yet.
    private boolean listed;

    ShownTransaction(TransactionData tx) {
        this.tx = tx;
    }

    TransactionData get() {
        return tx;
    }

    /**
     * follow takes the transaction as the list has it, and returns false if it's gone: a list had
     * it before, and this one doesn't.
     */
    boolean follow(List<TransactionData> txs) {
        for (TransactionData listedTx : txs) {
            if (listedTx.getTxid().equals(tx.getTxid())) {
                tx = listedTx;
                listed = true;
                return true;
            }
        }
        return !listed;
    }
}
