package cash.bchd.android_neutrino;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.ToggleButton;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;

import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import cash.bchd.android_neutrino.tokens.NftSheet;
import cash.bchd.android_neutrino.tokens.NftThumbs;
import cash.bchd.android_neutrino.tokens.TokenLabels;
import cash.bchd.android_neutrino.wallet.Amount;
import cash.bchd.android_neutrino.wallet.Network;
import cash.bchd.android_neutrino.wallet.TokenAmounts;
import cash.bchd.android_neutrino.wallet.TokenBalance;
import cash.bchd.android_neutrino.wallet.TokenNft;
import cash.bchd.android_neutrino.wallet.TokenSend;
import cash.bchd.android_neutrino.wallet.Wallet;
import io.grpc.Status;
import walletrpc.Api;

/**
 * TokenSendActivity is the send screen in its token mode, which a token's page opens: the BCH send
 * screen's address, scanner and memo, with an amount in the token's decimals and its symbol, or
 * short ID, for a unit, no fiat, and Max in place of Send All. For NFTs, which an NFT's page or a
 * collection's opens, the amount is how many and their art. It builds the transaction with the
 * wallet and opens the confirmation screen, which shows what the transaction does and signs it.
 */
public class TokenSendActivity extends AppCompatActivity {

    static final String EXTRA_CATEGORY = "category";
    static final String EXTRA_FEE_PER_BYTE = "feePerByte";
    // A send of NFTs: the outputs that hold those picked, as txid:index, never none.
    static final String EXTRA_NFTS = "nfts";

    // The confirmation screen, which closes this screen too once the payment is sent.
    private final ActivityResultLauncher<Intent> confirmationScreen =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    setResult(RESULT_OK);
                    finish();
                }
            });
    private final ActivityResultLauncher<Void> scanner =
            registerForActivityResult(new ScannerActivity.Scan(), qrdata -> {
                if (qrdata != null) {
                    fillAddress(qrdata);
                }
            });

    // The wallet's answers come off the main thread: one address check at a time, and the
    // balance and the transaction in turn.
    private final ExecutorService addressChecks = Executors.newSingleThreadExecutor();
    private final AtomicInteger addressEdits = new AtomicInteger();
    private final ListeningExecutorService walletCalls =
            MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());

    private String category;
    private int satPerByte;
    private int decimals;
    private String unit;
    // What the wallet can send of the token, or null until it says.
    private Long available;
    private boolean max;
    private boolean preparing;
    // A send of NFTs: those picked, by their outputs, those the wallet holds of them, or null
    // until it says, and of those, the ones that fit in one transaction, which the screen shows.
    private boolean nftMode;
    private List<String> picked;
    private List<TokenNft> sending;
    private List<TokenNft> fitting;
    private NftThumbs thumbs;

    private View sendLayout;
    private TextView availableView;
    private TextInputEditText amountInput;
    private ToggleButton maxButton;
    private TextInputEditText address;
    private TextInputLayout addressLayout;
    private TextInputEditText memo;
    private TextView note;
    private TextView error;
    // Why the amount can't be sent, under the amount row, as the field is too narrow to hold it.
    private TextView amountError;
    private Button sendButton;
    private ProgressBar sendProgress;

    /**
     * fungible returns the intent that opens the screen to send the fungible amount of category.
     * The screen's result is RESULT_OK once the payment is sent.
     */
    static Intent fungible(Context context, String category, int feePerByte) {
        Intent intent = new Intent(context, TokenSendActivity.class);
        intent.putExtra(EXTRA_CATEGORY, category);
        intent.putExtra(EXTRA_FEE_PER_BYTE, feePerByte);
        return intent;
    }

    /**
     * nfts returns the intent that opens the screen to send NFTs of category: those of nfts, in
     * their order, which must name at least one, as no list ever stands for all of them. The
     * screen's result is RESULT_OK once the payment is sent.
     */
    static Intent nfts(Context context, String category, List<TokenNft> nfts, int feePerByte) {
        if (nfts.isEmpty()) {
            throw new IllegalArgumentException("no NFTs to send");
        }
        ArrayList<String> outputs = new ArrayList<>();
        for (TokenNft nft : nfts) {
            outputs.add(nft.outpoint());
        }
        Intent intent = new Intent(context, TokenSendActivity.class);
        intent.putExtra(EXTRA_CATEGORY, category);
        intent.putExtra(EXTRA_FEE_PER_BYTE, feePerByte);
        intent.putStringArrayListExtra(EXTRA_NFTS, outputs);
        return intent;
    }

    /**
     * pick returns the NFTs of held that the outputs name, in the outputs' order, each once.
     * Those the wallet no longer holds are left out, so none named returns none.
     */
    static List<TokenNft> pick(List<TokenNft> held, List<String> outputs) {
        Map<String, TokenNft> byOutput = new HashMap<>();
        for (TokenNft nft : held) {
            byOutput.put(nft.outpoint(), nft);
        }
        List<TokenNft> found = new ArrayList<>();
        for (String output : outputs) {
            TokenNft nft = byOutput.remove(output);
            if (nft != null) {
                found.add(nft);
            }
        }
        return found;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_send);
        SystemBars.apply(this);

        Intent intent = getIntent();
        category = intent.getStringExtra(EXTRA_CATEGORY);
        satPerByte = intent.getIntExtra(EXTRA_FEE_PER_BYTE, 1);
        picked = intent.getStringArrayListExtra(EXTRA_NFTS);
        nftMode = picked != null;
        decimals = TokenLabels.decimals(category);
        unit = TokenLabels.unit(category);

        Network network = Settings.get(this).getNetwork();
        Networks.showBadge(this, network);
        Toolbar toolbar = findViewById(R.id.sendToolbar);
        setSupportActionBar(toolbar);
        ActionBar bar = getSupportActionBar();
        if (bar != null) {
            bar.setDisplayShowTitleEnabled(false);
            bar.setDisplayHomeAsUpEnabled(true);
            bar.setDisplayShowHomeEnabled(true);
        }
        TextView title = findViewById(R.id.toolbar_title);
        title.setText(getString(R.string.send_token, TokenLabels.title(category)));

        sendLayout = findViewById(R.id.sendLayout);
        availableView = findViewById(R.id.sendBalance);
        availableView.setText(R.string.token_available_loading);
        // NFTs say how many are being sent instead.
        availableView.setVisibility(nftMode ? View.GONE : View.VISIBLE);
        if (nftMode) {
            // The line keeps the space below the badge that Available gave it.
            View divider = findViewById(R.id.divider);
            ViewGroup.MarginLayoutParams above = (ViewGroup.MarginLayoutParams) divider.getLayoutParams();
            above.topMargin = ((ViewGroup.MarginLayoutParams) availableView.getLayoutParams()).bottomMargin;
            divider.setLayoutParams(above);
        }
        // No fiat for a token, so no switch to it, nor a rate.
        findViewById(R.id.toggleImage).setVisibility(View.GONE);
        findViewById(R.id.conversionRate).setVisibility(View.GONE);
        TextView symbol = findViewById(R.id.symbolLabel);
        symbol.setText(unit);
        symbol.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        symbol.setPaddingRelative(0, 0, (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 8,
                getResources().getDisplayMetrics()), 0);

        amountInput = findViewById(R.id.amountInput);
        amountError = findViewById(R.id.amountError);
        amountInput.addTextChangedListener(new Edited() {
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                amountError.setVisibility(View.GONE);
                if (!max) {
                    note.setVisibility(View.GONE);
                }
                error.setVisibility(View.GONE);
                updateSendable();
            }
        });

        note = findViewById(R.id.sendNote);
        error = findViewById(R.id.sendError);

        if (nftMode) {
            // How many NFTs and their art, in place of the amount and Max.
            findViewById(R.id.amountRow).setVisibility(View.GONE);
            findViewById(R.id.nftSend).setVisibility(View.VISIBLE);
            thumbs = new NftThumbs(findViewById(R.id.nftThumbs), category,
                    ContextCompat.getColor(this, R.color.neonPurple));
            findViewById(R.id.nftThumbs).setOnClickListener(v -> {
                if (fitting != null && !fitting.isEmpty()) {
                    NftSheet.show(this, category, fitting);
                }
            });
        }

        maxButton = findViewById(R.id.sendAllBtn);
        maxButton.setVisibility(nftMode ? View.GONE : View.VISIBLE);
        maxButton.setTextOn(getString(R.string.token_max));
        maxButton.setTextOff(getString(R.string.token_max));
        maxButton.setText(R.string.token_max);
        maxButton.setOnCheckedChangeListener((button, checked) -> {
            max = checked;
            amountInput.setEnabled(!checked);
            note.setVisibility(View.GONE);
            if (checked) {
                showAmount(available);
                askMax();
            } else {
                amountInput.setText("");
            }
        });

        address = findViewById(R.id.addressInput);
        addressLayout = findViewById(R.id.addressLayout);
        // Tokens go only to a token address, which the field says before one is entered.
        addressLayout.setHint(getString(R.string.to_token_address));
        addressLayout.setEndIconOnClickListener(v -> scanner.launch(null));
        address.addTextChangedListener(new Edited() {
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                error.setVisibility(View.GONE);
                checkAddress(false);
                updateSendable();
            }
        });
        memo = findViewById(R.id.memoInput);

        TextView feeText = findViewById(R.id.feeText);
        feeText.setText(getResources().getQuantityString(R.plurals.network_fee_sat_per_byte, satPerByte, satPerByte));

        sendButton = findViewById(R.id.sendBtn);
        sendProgress = findViewById(R.id.sendProgress);
        sendButton.setOnClickListener(v -> send());

        askAvailable();
    }

    @Override
    protected void onStart() {
        super.onStart();
        WalletStarter.restartIfGone(this);
    }

    // fillAddress puts a scanned address in the field and checks it.
    private void fillAddress(String text) {
        address.setText(text);
        checkAddress(true);
    }

    // askAvailable asks the wallet what it can send of the token, and shows it: its fungible
    // amount, or the NFTs picked that it holds.
    private void askAvailable() {
        ListenableFuture<TokenBalance> request = Futures.transformAsync(Wallet.whenRunning(),
                wallet -> walletCalls.submit(() -> {
                    TokenBalance held = TokenBalance.find(wallet.tokenBalances(), category);
                    return held != null ? held : new TokenBalance(category, 0, 0, 0, Collections.emptyList());
                }), MoreExecutors.directExecutor());
        Futures.addCallback(request, new FutureCallback<TokenBalance>() {
            @Override
            public void onSuccess(TokenBalance held) {
                if (isDestroyed()) {
                    return;
                }
                if (nftMode) {
                    showNfts(held);
                } else {
                    available = held.amount;
                    availableView.setText(getString(R.string.token_available, formatted(held.amount)));
                    if (max) {
                        showAmount(held.amount);
                    }
                }
                updateSendable();
            }

            @Override
            public void onFailure(@NonNull Throwable t) {
                if (t instanceof CancellationException || isDestroyed()) {
                    return;
                }
                t.printStackTrace();
                sendLayout.postDelayed(() -> {
                    if (!isDestroyed()) {
                        askAvailable();
                    }
                }, 1000);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    // showNfts shows the NFTs being sent, those picked that the wallet holds, or that it holds
    // none of them any more.
    private void showNfts(TokenBalance held) {
        sending = pick(held.collection, picked);
        available = (long) sending.size();
        if (sending.isEmpty()) {
            fitting = sending;
            TextView what = findViewById(R.id.nftSending);
            what.setText(R.string.nfts_gone);
            // Nothing is left to send, so nothing is left to fill in.
            address.setEnabled(false);
            memo.setEnabled(false);
            findViewById(R.id.nftThumbs).setVisibility(View.GONE);
            findViewById(R.id.nftTitle).setVisibility(View.GONE);
            findViewById(R.id.nftCapabilities).setVisibility(View.GONE);
            return;
        }
        showFitting(sending);
        // An address entered meanwhile is checked again, for how many fit.
        if (!text(address).isEmpty()) {
            checkAddress(false);
        }
    }

    // showFitting shows the NFTs that one transaction sends: how many, of which token, their art,
    // the name of one alone, and what those with a capability are.
    private void showFitting(List<TokenNft> nfts) {
        fitting = nfts;
        TextView what = findViewById(R.id.nftSending);
        what.setText(getResources().getQuantityString(R.plurals.sending_nfts, nfts.size(), nfts.size(),
                TokenLabels.title(category)));
        thumbs.show(nfts);
        TextView title = findViewById(R.id.nftTitle);
        if (nfts.size() == 1) {
            title.setText(TokenTexts.nftTitle(this, category, nfts.get(0).commitment));
            title.setVisibility(View.VISIBLE);
        } else {
            title.setVisibility(View.GONE);
        }
        List<TokenNft.Capability> capabilities = new ArrayList<>();
        for (TokenNft nft : nfts) {
            capabilities.add(nft.capability);
        }
        String said = TokenTexts.capabilities(this, capabilities);
        TextView capabilityLines = findViewById(R.id.nftCapabilities);
        capabilityLines.setText(said);
        capabilityLines.setVisibility(said == null ? View.GONE : View.VISIBLE);
    }

    // askMax has the wallet work out, for the address entered, how much of the token one
    // transaction can send, which Max fills in, with a note of what it leaves, or how many of the
    // NFTs, with a note of how many would remain. The wallet refuses an address that can't take
    // tokens, which leaves the screen as it is.
    private void askMax() {
        Wallet wallet = Wallet.getInstance();
        String to = text(address);
        if (wallet == null || to.isEmpty() || (nftMode && (sending == null || sending.isEmpty()))) {
            return;
        }
        List<TokenNft> nfts = nftMode ? sending : null;
        ListenableFuture<Api.SweepTokensResponse> request = walletCalls.submit(
                () -> nfts != null ? wallet.sweepNfts(to, category, nfts, satPerByte)
                        : wallet.sweepFungible(to, category, satPerByte));
        Futures.addCallback(request, new FutureCallback<Api.SweepTokensResponse>() {
            @Override
            public void onSuccess(Api.SweepTokensResponse sweep) {
                if (isDestroyed() || !to.equals(text(address))) {
                    return;
                }
                if (nftMode) {
                    // The sweep sends the NFTs in their order, as many as fit.
                    int sent = sweep.getSentNfts();
                    if (sending != null && sent > 0 && sent <= sending.size()) {
                        showFitting(sending.subList(0, sent));
                    }
                    showLeftNfts(sweep.getLeftNfts());
                } else if (max) {
                    showAmount(sweep.getSentFungible());
                    showLeft(sweep.getLeftFungible());
                }
            }

            @Override
            public void onFailure(@NonNull Throwable t) {
                // Send asks again, and says why it can't.
            }
        }, ContextCompat.getMainExecutor(this));
    }

    // updateSendable has Send wait for what's available and for a send being built, which its
    // spinner shows.
    private void updateSendable() {
        sendButton.setEnabled(available != null && available > 0 && !preparing
                && error.getVisibility() != View.VISIBLE);
        sendProgress.setVisibility(preparing ? View.VISIBLE : View.GONE);
        maxButton.setEnabled(available != null && !preparing);
    }

    // send checks what it can at once, then has the wallet check the address and build the
    // transaction, and opens the confirmation screen with it.
    private void send() {
        if (preparing || available == null) {
            return;
        }
        Wallet wallet = Wallet.getInstance();
        if (wallet == null || !wallet.isRunning()) {
            Snackbar.make(sendLayout, R.string.wallet_is_not_loaded_yet, Snackbar.LENGTH_LONG).show();
            return;
        }
        Long amount = max || nftMode ? available : TokenAmounts.parse(text(amountInput), decimals);
        if (amount == null || amount == 0) {
            showAmountError(R.string.invalid_amount);
            return;
        }
        if (amount > available) {
            showAmountError(R.string.more_than_held);
            return;
        }

        String to = text(address);
        String memoText = text(memo);
        boolean all = max || nftMode;
        boolean nfts = nftMode;
        // Those picked that the wallet holds, in their order, of which a sweep sends those that
        // fit.
        List<TokenNft> named = nftMode ? sending : null;
        preparing = true;
        updateSendable();
        ListenableFuture<Intent> built = walletCalls.submit(() -> {
            Api.ValidateAddressResponse checked = wallet.checkAddress(to);
            if (!checked.getValid()) {
                throw new BadAddress(R.string.invalid_bitcoin_cash_address);
            }
            if (!checked.getTokenAware()) {
                throw new BadAddress(R.string.token_address_needed);
            }
            Api.CreateTransactionResponse tx;
            long left = 0;
            if (all) {
                Api.SweepTokensResponse sweep = nfts ? wallet.sweepNfts(to, category, named, satPerByte)
                        : wallet.sweepFungible(to, category, satPerByte);
                left = nfts ? sweep.getLeftNfts() : sweep.getLeftFungible();
                tx = Api.CreateTransactionResponse.newBuilder()
                        .setSerializedTransaction(sweep.getSerializedTransaction())
                        .addAllInputValues(sweep.getInputValuesList())
                        .setFee(sweep.getFee())
                        .addAllOutputs(sweep.getOutputsList())
                        .build();
            } else {
                tx = wallet.createTokenTransaction(to, category, amount, 0, satPerByte);
            }
            // As the confirmation screen does again, as what it shows must be what it signs, and
            // the kind asked for, and of NFTs picked, only those.
            TokenSend.of(category, to, tx.getOutputsList(), tx.getFee()).expect(nfts, named);
            Intent confirm = new Intent(getApplicationContext(), ConfirmationActivity.class);
            confirm.putExtra(ConfirmationActivity.EXTRA_TOKEN_CATEGORY, category);
            confirm.putExtra(ConfirmationActivity.EXTRA_TOKEN_NFTS, nfts);
            if (named != null) {
                confirm.putStringArrayListExtra(ConfirmationActivity.EXTRA_TOKEN_PICKED, TokenSend.picks(named));
            }
            confirm.putExtra(ConfirmationActivity.EXTRA_TOKEN_TRANSACTION, tx.toByteArray());
            confirm.putExtra(ConfirmationActivity.EXTRA_TOKEN_LEFT, left);
            confirm.putExtra("paymentAddress", to);
            if (!memoText.isEmpty()) {
                confirm.putExtra("memo", memoText);
            }
            return confirm;
        });
        Futures.addCallback(built, new FutureCallback<Intent>() {
            @Override
            public void onSuccess(Intent confirm) {
                preparing = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                updateSendable();
                addressLayout.setError(null);
                confirmationScreen.launch(confirm);
            }

            @Override
            public void onFailure(@NonNull Throwable t) {
                preparing = false;
                if (t instanceof CancellationException || isFinishing() || isDestroyed()) {
                    return;
                }
                updateSendable();
                failed(wallet, t, to, all);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    // failed says why the send couldn't be built: an address that can't take it, too little BCH
    // for the fee, more coins than fit, with how much one transaction can send, or the wallet's
    // reason.
    private void failed(Wallet wallet, Throwable t, String to, boolean all) {
        if (t instanceof BadAddress) {
            addressLayout.setError(getString(((BadAddress) t).message));
            return;
        }
        if (t instanceof TokenSend.UnexpectedTransaction) {
            showError(getString(R.string.token_send_unexpected));
            return;
        }
        Wallet.FundsShort funds = Wallet.fundsShort(t);
        if (funds != null) {
            // What's missing, as the BCH the wallet has includes that of the coins holding the
            // tokens, which its balance leaves out.
            showError(getString(R.string.not_enough_bch, new Amount(funds.needed - funds.available).toString()));
            return;
        }
        if (!all && Wallet.isTooLarge(t)) {
            sayMostThatFits(wallet, to);
            return;
        }
        String message;
        if (Status.fromThrowable(t).getCode() == Status.Code.UNAVAILABLE) {
            message = getString(R.string.wallet_is_not_loaded_yet);
        } else {
            String reason = Wallet.reasonFor(t);
            message = reason != null
                    ? getString(R.string.error_creating_transaction_reason, reason)
                    : getString(R.string.error_creating_transaction);
        }
        Snackbar snackbar = Snackbar.make(sendLayout, message, Snackbar.LENGTH_LONG);
        snackbar.setTextMaxLines(5);
        snackbar.show();
        t.printStackTrace();
    }

    // sayMostThatFits says, under the amount, how much of the token one transaction can send, as
    // the amount asked needs more coins than fit.
    private void sayMostThatFits(Wallet wallet, String to) {
        ListenableFuture<Api.SweepTokensResponse> request =
                walletCalls.submit(() -> wallet.sweepFungible(to, category, satPerByte));
        Futures.addCallback(request, new FutureCallback<Api.SweepTokensResponse>() {
            @Override
            public void onSuccess(Api.SweepTokensResponse sweep) {
                if (isDestroyed()) {
                    return;
                }
                note.setText(getString(R.string.token_send_up_to, formatted(sweep.getSentFungible())));
                note.setVisibility(View.VISIBLE);
            }

            @Override
            public void onFailure(@NonNull Throwable t) {
                if (!isDestroyed()) {
                    failed(wallet, t, to, true);
                }
            }
        }, ContextCompat.getMainExecutor(this));
    }

    // showAmountError says, under the amount row, why the amount can't be sent.
    private void showAmountError(int message) {
        amountError.setText(message);
        amountError.setVisibility(View.VISIBLE);
    }

    // showError says, above Send, why the send can't be made, with Send off until the amount or
    // address changes.
    private void showError(String message) {
        error.setText(message);
        error.setVisibility(View.VISIBLE);
        updateSendable();
    }

    // showLeft says, under the amount, what Max leaves, as more coins than fit in one transaction.
    private void showLeft(long left) {
        if (left <= 0) {
            note.setVisibility(View.GONE);
            return;
        }
        note.setText(getString(R.string.token_will_remain, formatted(left)));
        note.setVisibility(View.VISIBLE);
    }

    // showLeftNfts says, under the NFTs, how many would remain, as more coins than fit in one
    // transaction.
    private void showLeftNfts(int left) {
        if (left <= 0) {
            note.setVisibility(View.GONE);
            return;
        }
        note.setText(getString(R.string.token_will_remain,
                getResources().getQuantityString(R.plurals.token_nfts, left, left)));
        note.setVisibility(View.VISIBLE);
    }

    // showAmount fills in an amount of the token, in its decimals.
    private void showAmount(Long amount) {
        amountInput.setText(amount == null ? "" : TokenAmounts.plain(amount, decimals));
    }

    // formatted shows an amount of the token with its unit.
    private String formatted(long amount) {
        return getString(R.string.token_amount_unit,
                TokenLabels.number(category, new BigInteger(Long.toUnsignedString(amount))), unit);
    }

    /**
     * checkAddress has the wallet check the address in the field, off the main thread: it clears
     * the field's error for an address that can take tokens, and, with showInvalid or for a valid
     * address that can't take tokens, says what's wrong.
     */
    private void checkAddress(boolean showInvalid) {
        int edit = addressEdits.incrementAndGet();
        String text = text(address);
        addressChecks.execute(() -> {
            if (edit != addressEdits.get()) {
                return;
            }
            Api.ValidateAddressResponse checked;
            try {
                Wallet wallet = Wallet.getInstance();
                if (wallet == null) {
                    return;
                }
                checked = wallet.checkAddress(text);
            } catch (Exception e) {
                // The wallet is starting or stopping, and Send checks again.
                return;
            }
            runOnUiThread(() -> {
                if (edit != addressEdits.get() || isFinishing()) {
                    return;
                }
                if (checked.getValid() && checked.getTokenAware()) {
                    addressLayout.setError(null);
                    if (max || nftMode) {
                        askMax();
                    }
                } else if (checked.getValid()) {
                    addressLayout.setError(getString(R.string.token_address_needed));
                } else if (showInvalid) {
                    addressLayout.setError(getString(R.string.invalid_bitcoin_cash_address));
                }
            });
        });
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() {
        if (thumbs != null) {
            thumbs.stop();
        }
        addressChecks.shutdownNow();
        walletCalls.shutdownNow();
        super.onDestroy();
    }

    private static String text(TextInputEditText field) {
        return field.getText() == null ? "" : field.getText().toString().trim();
    }

    // BadAddress is an address the send can't go to, with what to say of it.
    private static final class BadAddress extends Exception {
        final int message;

        BadAddress(int message) {
            this.message = message;
        }
    }

    // Edited is a TextWatcher that only needs onTextChanged.
    private abstract static class Edited implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void afterTextChanged(Editable s) {
        }
    }
}
