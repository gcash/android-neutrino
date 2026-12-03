package cash.bchd.android_neutrino;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.appcompat.app.AppCompatActivity;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.snackbar.Snackbar;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import cash.bchd.android_neutrino.wallet.Amount;
import cash.bchd.android_neutrino.tokens.NftArt;
import cash.bchd.android_neutrino.tokens.NftSheet;
import cash.bchd.android_neutrino.tokens.NftThumbs;
import cash.bchd.android_neutrino.tokens.TokenIcons;
import cash.bchd.android_neutrino.tokens.TokenLabels;
import cash.bchd.android_neutrino.wallet.Network;
import cash.bchd.android_neutrino.wallet.TokenBalance;
import cash.bchd.android_neutrino.wallet.TokenNft;
import cash.bchd.android_neutrino.wallet.TokenSend;
import cash.bchd.android_neutrino.wallet.TransactionData;
import cash.bchd.android_neutrino.wallet.Wallet;
import cash.bchd.android_neutrino.wallet.WalletSecret;
import cash.bchd.android_neutrino.widget.CheckView;
import cash.bchd.android_neutrino.widget.SlideToConfirmView;
import io.grpc.Status;
import walletrpc.Api;

public class ConfirmationActivity extends AppCompatActivity {


    byte[] serializedTx;
    List<Long> inputVals;
    String paymentAddr;
    String memo;
    // What the payment takes from the wallet, the amount sent and the fee, which the list shows.
    private long spent;
    // A send of NFTs: what loads the art of one, or of the row of several.
    private NftArt nftArt;
    private NftThumbs nftThumbs;

    // A send of a token: its category, the wallet's CreateTransactionResponse for it, whose
    // transaction is the one signed and whose outputs are what shows, and what a sweep left of
    // it: the fungible amount Max left, or how many of the NFTs picked didn't fit.
    static final String EXTRA_TOKEN_CATEGORY = "tokenCategory";
    static final String EXTRA_TOKEN_TRANSACTION = "tokenTransaction";
    static final String EXTRA_TOKEN_LEFT = "tokenLeft";
    // What the send was asked to do, which the transaction is checked against again: whether it
    // sends NFTs, and of those, the ones picked, as TokenSend.picks writes them, or none for any
    // of the token's.
    static final String EXTRA_TOKEN_NFTS = "tokenNfts";
    static final String EXTRA_TOKEN_PICKED = "tokenPicked";
    // Saves a payment that was sent, off the main thread.
    private static final ExecutorService STORE_WRITER = Executors.newSingleThreadExecutor();
    SlideToConfirmView swipeButton;
    ScreenLock.Prompt screenLock;
    // The PIN of earlier versions, which unlocks the wallet to sign the payment.
    private final ActivityResultLauncher<Void> enterPin =
            registerForActivityResult(new PinActivity.EnterPin(), pin -> {
                if (pin == null) {
                    swipeButton.reset();
                    return;
                }
                String pw = "";
                try {
                    pw = Wallet.SHA256(pin);
                } catch (Exception e) {
                    e.printStackTrace();
                }
                upgradeAndSign(pw);
            });
    Payment payment;

    /**
     * Payment keeps the screen's payment while it is sent and once it was, through a recreation
     * of the screen, as for a configuration change, so that the recreated screen shows it as
     * sending, sent or failed, rather than as a payment to swipe for.
     */
    public static class Payment extends ViewModel {
        // Set while the payment is signed and sent, and after it was sent.
        final AtomicBoolean sending = new AtomicBoolean(false);
        // The memo of the merchant's acknowledgement once the payment was sent, or "".
        final MutableLiveData<String> sent = new MutableLiveData<>();
        // Why the payment wasn't sent or accepted, until the screen showed it.
        final MutableLiveData<Failure> failure = new MutableLiveData<>();
        // Whether the screen showed the payment as sent, which it marks once with a vibration.
        boolean shownSent;
    }

    // Failure is why a payment wasn't sent or accepted, and whether it may be sent again.
    static final class Failure {
        final String message;
        final boolean retry;

        Failure(String message, boolean retry) {
            this.message = message;
            this.retry = retry;
        }
    }

    // Enabled once the payment is sent, to leave the send screen on back.
    OnBackPressedCallback afterPayment = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            leaveAfterPayment();
        }
    };

    boolean isPaymentRequest;
    int paymentProtocol;
    byte[] merchantData;
    String paymentURL;
    String refundAddress;
    long refundAmount;

    @Override
    protected void onDestroy() {
        if (nftArt != null) {
            nftArt.stop();
        }
        if (nftThumbs != null) {
            nftThumbs.stop();
        }
        super.onDestroy();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_confirmation);
        SystemBars.apply(this);
        getOnBackPressedDispatcher().addCallback(this, afterPayment);

        Networks.showBadge(this, Settings.get(this).getNetwork());

        Intent intent = getIntent();
        swipeButton = findViewById(R.id.swipe_btn);
        screenLock = ScreenLock.prompt(this, new ScreenLock.Callback() {
            @Override
            public void onConfirmed() {
                signWithScreenLock();
            }

            @Override
            public void onCancelled() {
                swipeButton.reset();
            }
        });
        if (!ScreenLock.isSet(this)) {
            findViewById(R.id.noScreenLockNotice).setVisibility(View.VISIBLE);
        }

        paymentAddr = intent.getStringExtra("paymentAddress");
        String tokenCategory = intent.getStringExtra(EXTRA_TOKEN_CATEGORY);
        long txFee;
        if (tokenCategory != null) {
            txFee = showTokenSend(intent, tokenCategory);
        } else {
            txFee = showBchSend(intent);
        }

        // Extra data if payment request
        isPaymentRequest = intent.getBooleanExtra("isPaymentRequest", false);
        paymentProtocol = intent.getIntExtra("paymentProtocol", Api.PaymentProtocol.BIP70_VALUE);
        merchantData = intent.getByteArrayExtra("merchantData");
        paymentURL = intent.getStringExtra("paymentURL");
        refundAddress = intent.getStringExtra("refundAddress");
        refundAmount = intent.getLongExtra("refundAmount", 0);

        memo = intent.getStringExtra("memo");
        String label = intent.getStringExtra("label");

        TextView payTo = findViewById(R.id.payTo);
        if (label != null && !label.equals("")) {
            payTo.setText(label);
        } else {
            TextView payToLabel = findViewById(R.id.payToLabel);
            View div7 = findViewById(R.id.divider7);
            payTo.setVisibility(View.GONE);
            payToLabel.setVisibility(View.GONE);
            div7.setVisibility(View.GONE);
            TextView paymentAddrLabel = findViewById(R.id.paymentAddrLabel);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) paymentAddrLabel.getLayoutParams();
            params.setMargins(params.leftMargin, 30, params.rightMargin, params.bottomMargin);
            paymentAddrLabel.setLayoutParams(params);
        }
        if (isPaymentRequest) {
            payTo.setCompoundDrawablesWithIntrinsicBounds(R.drawable.small_shield, 0, 0, 0);
        }

        TextView paymentAddress = findViewById(R.id.paymentAddress);
        if (tokenCategory == null) {
            paymentAddress.setText(paymentAddr);
        }

        // A token send's BCH rows, the BCH with the tokens, the fee and the total, line up.
        TextView networkFee = findViewById(R.id.networkFee);
        Amount fee = new Amount(txFee);
        networkFee.setText(getString(R.string.bch_amount, tokenCategory != null ? fee.exact() : fee.toString()));

        TextView memoTxtView = findViewById(R.id.memoConfirmation);
        if (memo != null && !memo.equals("")) {
            memoTxtView.setText(memo);
        } else {
            TextView memoLabel = findViewById(R.id.memoLabel);
            memoTxtView.setVisibility(View.GONE);
            memoLabel.setVisibility(View.GONE);
        }


        swipeButton.setOnConfirmListener(this::unlockAndSign);

        payment = new ViewModelProvider(this).get(Payment.class);
        if (payment.sending.get()) {
            swipeButton.showConfirmed();
        }
        payment.sent.observe(this, this::showPaymentSent);
        payment.failure.observe(this, failure -> {
            if (failure == null) {
                return;
            }
            payment.failure.setValue(null);
            if (failure.message != null) {
                CoordinatorLayout layout = findViewById(R.id.confirmationMainLayout);
                Snackbar snackbar = Snackbar.make(layout, failure.message, Snackbar.LENGTH_LONG);
                snackbar.setTextMaxLines(5);
                snackbar.show();
            }
            if (failure.retry) {
                swipeButton.reset();
            }
        });
    }

    // showBchSend shows a send of BCH as the send screen worked it out, and returns its fee.
    private long showBchSend(Intent intent) {
        String bchAmount = intent.getStringExtra("amountBCH");
        String formattedFiat = intent.getStringExtra("amountFiat");
        long txFee = intent.getLongExtra("fee", 0);
        spent = Amount.fromBCH(bchAmount).getSatoshis() + txFee;
        serializedTx = intent.getByteArrayExtra("serializedTransaction");
        inputVals = new ArrayList<>();
        for (String s : intent.getStringArrayListExtra("inputVals")) {
            inputVals.add(Long.valueOf(s));
        }

        TextView amountTxtView = findViewById(R.id.confirmBchAmount);
        amountTxtView.setText(getString(R.string.bch_amount, bchAmount));

        TextView fiatAmountTxtView = findViewById(R.id.confirmFiatAmount);
        fiatAmountTxtView.setText(formattedFiat);

        // Send All, when not all the coins fit in one transaction: what this one sends is the
        // amount above, and the rest stays for another send.
        long left = intent.getLongExtra("leftAmount", 0);
        if (left > 0) {
            TextView note = findViewById(R.id.sweepLeftNote);
            note.setText(getString(R.string.sweep_left, new Amount(left).toString()));
            note.setVisibility(View.VISIBLE);
        }
        return txFee;
    }

    /**
     * showTokenSend shows a send of the token category from what the wallet says of the
     * transaction it created, which is the one signed, and returns its fee. A transaction that
     * doesn't match the send isn't shown as one, and can't be signed.
     */
    private long showTokenSend(Intent intent, String category) {
        Api.CreateTransactionResponse tx;
        TokenSend send;
        try {
            tx = Api.CreateTransactionResponse.parseFrom(intent.getByteArrayExtra(EXTRA_TOKEN_TRANSACTION));
            send = TokenSend.of(category, paymentAddr, tx.getOutputsList(), tx.getFee());
            send.expect(intent.getBooleanExtra(EXTRA_TOKEN_NFTS, false),
                    TokenSend.fromPicks(intent.getStringArrayListExtra(EXTRA_TOKEN_PICKED)));
        } catch (Exception e) {
            e.printStackTrace();
            swipeButton.setEnabled(false);
            CoordinatorLayout layout = findViewById(R.id.confirmationMainLayout);
            Snackbar snackbar = Snackbar.make(layout, R.string.token_send_unexpected, Snackbar.LENGTH_INDEFINITE);
            snackbar.setTextMaxLines(5);
            snackbar.show();
            serializedTx = null;
            inputVals = new ArrayList<>();
            return 0;
        }
        serializedTx = tx.getSerializedTransaction().toByteArray();
        inputVals = new ArrayList<>(tx.getInputValuesList());
        spent = send.total();

        // The token's icon and the amount sent; or one NFT's art, large, and what it's called; or
        // a row of the NFTs' art, which a tap lists in full, and how many.
        findViewById(R.id.confirmArt).setVisibility(View.VISIBLE);
        ImageView icon = findViewById(R.id.confirmTokenIcon);
        TextView amount = findViewById(R.id.confirmBchAmount);
        if (!send.sendsNfts()) {
            TokenIcons.showIcon(icon, category, getResources().getDimensionPixelSize(R.dimen.token_screen_icon));
            icon.setVisibility(View.VISIBLE);
            amount.setText(tokenAmount(category, send.fungibleSent));
        } else if (send.nftsSent.size() == 1) {
            String commitment = send.nftsSent.get(0).commitment;
            int size = getResources().getDimensionPixelSize(R.dimen.nft_send_art);
            icon.getLayoutParams().width = size;
            icon.getLayoutParams().height = size;
            TokenIcons.showNft(icon, category, commitment, size);
            nftArt = new NftArt(this, (loadedCategory, loaded) -> TokenIcons.showNft(icon, category, commitment, size));
            nftArt.request(category, commitment);
            icon.setVisibility(View.VISIBLE);
            amount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            amount.setMaxLines(2);
            amount.setEllipsize(TextUtils.TruncateAt.END);
            amount.setText(TokenTexts.nftTitle(this, category, commitment));
        } else {
            List<TokenNft> rows = send.nftRows();
            LinearLayout row = findViewById(R.id.confirmNftThumbs);
            nftThumbs = new NftThumbs(row, category, ContextCompat.getColor(this, android.R.color.white));
            nftThumbs.show(rows);
            row.setVisibility(View.VISIBLE);
            row.setOnClickListener(v -> NftSheet.show(this, category, rows));
            amount.setText(getResources().getQuantityString(R.plurals.token_nfts, rows.size(), rows.size()));
        }

        // The token's name, up to two lines, and on a line of its own under it, how far to trust
        // it and its short ID, which a long name never cuts off. The ID shows once: a token
        // without a name has none to show, and one whose amount has the ID for its unit has it
        // there.
        String shortId = TokenBalance.shortId(category);
        TextView name = findViewById(R.id.confirmFiatAmount);
        String title = TokenLabels.title(category);
        if (title.equals(shortId)) {
            name.setVisibility(View.GONE);
        } else {
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            TokenLabels.showTitle(name, category, title, false);
        }
        TextView badge = findViewById(R.id.confirmTokenBadge);
        int trust = TokenLabels.badge(category);
        boolean idShown = !send.sendsNfts() && TokenLabels.unit(category).equals(shortId);
        if (trust == 0) {
            badge.setText(shortId);
            badge.setVisibility(idShown ? View.GONE : View.VISIBLE);
        } else {
            badge.setText(idShown ? getString(trust) : getString(R.string.token_badge_and_id, getString(trust), shortId));
            badge.setVisibility(View.VISIBLE);
        }

        // What NFTs with a capability can do, as sending them gives that away.
        List<TokenNft.Capability> capabilities = new ArrayList<>();
        for (TokenSend.Sent nft : send.nftsSent) {
            capabilities.add(nft.capability);
        }
        String said = TokenTexts.capabilities(this, capabilities);
        if (said != null) {
            TextView capabilityLines = findViewById(R.id.confirmCapabilities);
            capabilityLines.setText(said);
            capabilityLines.setVisibility(View.VISIBLE);
        }

        long left = intent.getLongExtra(EXTRA_TOKEN_LEFT, 0);
        if (left > 0) {
            TextView note = findViewById(R.id.sweepLeftNote);
            note.setText(getString(R.string.token_will_remain, send.sendsNfts()
                    ? getResources().getQuantityString(R.plurals.token_nfts, (int) left, (int) left)
                    : tokenAmount(category, left)));
            note.setVisibility(View.VISIBLE);
        }

        findViewById(R.id.tokenBchRows).setVisibility(View.VISIBLE);
        TextView bch = findViewById(R.id.tokenBch);
        bch.setText(getString(R.string.bch_amount, new Amount(send.bchSent).exact()));
        findViewById(R.id.tokenTotalRows).setVisibility(View.VISIBLE);
        TextView total = findViewById(R.id.tokenTotal);
        total.setText(getString(R.string.bch_amount, new Amount(send.total()).exact()));

        // The recipient, its first and last four characters in bold, as a copied address is
        // told apart by its ends.
        TextView address = findViewById(R.id.paymentAddress);
        address.setText(emphasizeEnds(paymentAddr));
        return tx.getFee();
    }

    // tokenAmount shows an amount of the token with its unit, as the send screen does.
    private String tokenAmount(String category, long amount) {
        return getString(R.string.token_amount_unit,
                TokenLabels.number(category, BigInteger.valueOf(amount)), TokenLabels.unit(category));
    }

    /**
     * emphasizeEnds returns an address with the first and last four characters of its payload, the
     * part after its prefix, in bold, as those are what a person compares.
     */
    static CharSequence emphasizeEnds(String address) {
        SpannableString text = new SpannableString(address);
        int start = address.indexOf(':') + 1;
        if (address.length() - start < 8) {
            return text;
        }
        text.setSpan(new StyleSpan(Typeface.BOLD), start, start + 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new StyleSpan(Typeface.BOLD), address.length() - 4, address.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    @Override
    protected void onStart() {
        super.onStart();
        WalletStarter.restartIfGone(this);
    }

    // unlockAndSign gets the wallet's private passphrase the way the wallet keeps it: after the
    // screen lock, or from the PIN or fingerprint of earlier versions, which it then replaces.
    private void unlockAndSign() {
        Settings settings = Settings.getInstance();
        CoordinatorLayout layout = findViewById(R.id.confirmationMainLayout);
        // Android can bring this screen back without the wallet, which starts again meanwhile.
        Wallet wallet = Wallet.getInstance();
        if (wallet == null || !wallet.isRunning()) {
            Snackbar.make(layout, R.string.wallet_is_not_loaded_yet, Snackbar.LENGTH_LONG).show();
            swipeButton.reset();
            return;
        }
        switch (settings.getEncryptionType()) {
            case PIN:
                if (settings.pinLockedOut()) {
                    Snackbar snackbar = Snackbar.make(layout, R.string.pin_locked_out, Snackbar.LENGTH_LONG);
                    snackbar.show();
                    swipeButton.reset();
                    return;
                }
                enterPin.launch(null);
                return;
            case FINGERPRINT:
                LegacyFingerprint.read(this, settings, new LegacyFingerprint.Callback() {
                    @Override
                    public void onPassphrase(String passphrase) {
                        upgradeAndSign(passphrase);
                    }

                    @Override
                    public void onFailed(CharSequence message) {
                        Snackbar snackbar = Snackbar.make(layout, message, Snackbar.LENGTH_LONG);
                        snackbar.setTextMaxLines(5);
                        snackbar.show();
                        swipeButton.reset();
                    }
                });
                return;
            default:
                screenLock.confirm(getString(R.string.screen_lock_confirm_payment));
        }
    }

    // signWithScreenLock signs with the wallet's passphrase once the screen lock was confirmed,
    // which a sealed passphrase needs to be opened.
    private void signWithScreenLock() {
        Settings settings = Settings.getInstance();
        String passphrase = Wallet.DEFAULT_PASSPHRASE;
        if (settings.getEncryptionType() == EncryptionType.KEYSTORE) {
            try {
                passphrase = WalletSecret.open(settings.getSealedPassphrase());
            } catch (Exception e) {
                e.printStackTrace();
                CoordinatorLayout layout = findViewById(R.id.confirmationMainLayout);
                Snackbar snackbar = Snackbar.make(layout, R.string.wallet_key_missing, Snackbar.LENGTH_LONG);
                snackbar.setTextMaxLines(5);
                snackbar.show();
                swipeButton.reset();
                return;
            }
        }
        signTransaction(serializedTx, paymentAddr, memo, inputVals, passphrase);
    }

    // upgradeAndSign replaces the passphrase of an earlier version with a sealed one, if the phone
    // has a screen lock to ask for from now on, and signs with whichever the wallet then has. A
    // wrong PIN fails the upgrade, and signing with it counts the failed attempt.
    private void upgradeAndSign(String oldPassphrase) {
        if (!ScreenLock.isSet(this)) {
            signTransaction(serializedTx, paymentAddr, memo, inputVals, oldPassphrase);
            return;
        }
        PassphraseUpgrade.run(Wallet.getInstance(), Settings.getInstance(), oldPassphrase,
                ContextCompat.getMainExecutor(this), new PassphraseUpgrade.Callback() {
                    @Override
                    public void onUpgraded(String passphrase) {
                        signTransaction(serializedTx, paymentAddr, memo, inputVals, passphrase);
                    }

                    @Override
                    public void onFailed(Throwable t) {
                        signTransaction(serializedTx, paymentAddr, memo, inputVals, oldPassphrase);
                    }
                });
    }

    // Once the payment is sent, leave the send screen too, which closes on this result, so that
    // going back does not show the filled in payment again.
    private void leaveAfterPayment() {
        setResult(RESULT_OK);
        finish();
    }

    // showPaymentSent shows that the payment was sent, with the memo of the merchant's
    // acknowledgement when it has one.
    private void showPaymentSent(String merchantMemo) {
        RelativeLayout rLayout = findViewById(R.id.confirmationLayout);
        CheckView checkView = findViewById(R.id.check);
        LinearLayout checkLayout = findViewById(R.id.checkLayout);
        checkLayout.setOnClickListener(v -> leaveAfterPayment());
        if (merchantMemo != null && !merchantMemo.isEmpty()) {
            TextView memoView = findViewById(R.id.merchantMemo);
            memoView.setText(merchantMemo);
            memoView.setVisibility(View.VISIBLE);
        }
        rLayout.setVisibility(View.GONE);
        checkLayout.setVisibility(View.VISIBLE);
        checkView.check();
        afterPayment.setEnabled(true);
        if (payment.shownSent) {
            return;
        }
        payment.shownSent = true;
        Vibrations.buzz(getApplicationContext());
    }

    // signTransaction signs and sends the payment, and tells the screen's Payment how that went,
    // which tells the screen showing then.
    private void signTransaction(byte[] serializedTx, String paymentAddr, String memo, List<Long> inputVals, String password) {
        // Sign and send the payment once, also when the user confirms again or the fingerprint
        // is read again before the first attempt has finished (gcash/android-neutrino#23).
        Payment payment = this.payment;
        if (!payment.sending.compareAndSet(false, true)) {
            return;
        }
        // The wallet that runs now, which may have stopped since the payment was confirmed.
        Wallet wallet = Wallet.getInstance();
        if (wallet == null || !wallet.isRunning()) {
            payment.sending.set(false);
            payment.failure.setValue(new Failure(getString(R.string.wallet_is_not_loaded_yet), true));
            return;
        }
        ListenableFuture<Api.SignTransactionResponse> res = wallet.signTransactionAsync(serializedTx, inputVals, password);
        Futures.addCallback(res, new FutureCallback<Api.SignTransactionResponse>() {
            @Override
            public void onSuccess(Api.SignTransactionResponse result) {
                Settings.getInstance().setInvalidPinCount(0);
                if (result.getUnsignedInputIndexesList().size() > 0) {
                    payment.sending.set(false);
                    payment.failure.setValue(new Failure(getString(R.string.sign_failed), true));
                    return;
                }

                // A BIP70 request may have no payment URL to send the payment to, and is then
                // paid as an address is.
                if (!isPaymentRequest || paymentURL == null || paymentURL.isEmpty()) {
                    publishTransaction(wallet, result, payment);
                } else {
                    postPaymentToMerchant(wallet, result, payment);
                }
            }

            @Override
            public void onFailure(Throwable t) {
                Status status = Status.fromThrowable(t);
                String errStr = status.getDescription();
                Settings settings = Settings.getInstance();
                if (settings.getEncryptionType() == EncryptionType.PIN && Wallet.isWrongPassphrase(t)) {
                    errStr = getString(R.string.wrong_pin);
                    settings.countInvalidPin();
                }
                // Nothing was sent, so the user may try again.
                payment.sending.set(false);
                payment.failure.setValue(new Failure(errStr, true));
            }
        }, ContextCompat.getMainExecutor(ConfirmationActivity.this));
    }

    private void publishTransaction(Wallet wallet, Api.SignTransactionResponse result, Payment payment) {
        ListenableFuture<Api.PublishTransactionResponse> resp = wallet.publishTransactionAsync(result.getTransaction().toByteArray(), memo);
        Futures.addCallback(resp, new FutureCallback<Api.PublishTransactionResponse>() {
            @Override
            public void onSuccess(Api.PublishTransactionResponse reply) {
                keepSent(result, payment, "");
            }

            @Override
            public void onFailure(Throwable t) {
                Status status = Status.fromThrowable(t);
                payment.failure.setValue(new Failure(status.getDescription(), false));
            }
        }, ContextCompat.getMainExecutor(ConfirmationActivity.this));
    }

    // keepSent saves the payment, with its memo, off the main thread, before it shows as sent, as
    // the memo is the app's alone until the wallet tells of the payment, a moment later.
    private void keepSent(Api.SignTransactionResponse signed, Payment payment, String merchantMemo) {
        byte[] tx = signed.getTransaction().toByteArray();
        TransactionData sent = new TransactionData(Wallet.txidOf(tx), false, memo == null ? "" : memo,
                -spent, "", "", System.currentTimeMillis() / 1000, "", 0);
        sent.setRecipients(paymentAddr, 0, false);
        Context app = getApplicationContext();
        Network network = Settings.getInstance().getNetwork();
        STORE_WRITER.execute(() -> {
            TransactionStore.keepSent(app, network, sent);
            payment.sent.postValue(merchantMemo);
        });
    }

    private void postPaymentToMerchant(Wallet wallet, Api.SignTransactionResponse result, Payment payment) {
        ListenableFuture<Api.PostPaymentResponse> resp = wallet.postPaymentAsync(refundAddress, refundAmount, result.getTransaction().toByteArray(), paymentURL, paymentProtocol, merchantData, memo);
        Futures.addCallback(resp, new FutureCallback<Api.PostPaymentResponse>() {
            @Override
            public void onSuccess(Api.PostPaymentResponse reply) {
                keepSent(result, payment, reply.getMemo());
            }

            @Override
            public void onFailure(Throwable t) {
                Status status = Status.fromThrowable(t);
                // The wallet records the payment only once the merchant has accepted it,
                // so it can be sent again.
                payment.sending.set(false);
                payment.failure.setValue(new Failure(status.getDescription(), true));
            }
        }, ContextCompat.getMainExecutor(ConfirmationActivity.this));
    }

}