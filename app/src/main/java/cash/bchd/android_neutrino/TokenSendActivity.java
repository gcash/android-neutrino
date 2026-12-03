package cash.bchd.android_neutrino;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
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
import cash.bchd.android_neutrino.wallet.PaymentLink;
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
    // A payment link to fill the form in from, as the main screen's scanner read it.
    static final String EXTRA_LINK = "link";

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
    // Whether the wallet found the address in the field one the tokens can go to.
    private boolean addressOk;
    // Whether the error says that a payment link's BCH can't go with this send.
    private boolean linkProblemShown;
    private Network network;
    // What a payment link filled in that the form has no field for, while its address is the
    // one in the field: the BCH it asks to go with the tokens, or 0 for the floor, which the
    // wallet puts on them anyway, and the payee's name. A link for NFTs waits for them to load.
    private long linkSatoshis;
    private String linkLabel;
    private String linkAddress;
    private String waitingLink;
    private static final String STATE_WAITING_LINK = "waitingLink";
    private static final String STATE_LINK_SATOSHIS = "linkSatoshis";
    private static final String STATE_LINK_LABEL = "linkLabel";
    private static final String STATE_LINK_ADDRESS = "linkAddress";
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

        network = Settings.get(this).getNetwork();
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
        availableView.setText(R.string.available_loading);
        // NFTs say how many are being sent instead.
        availableView.setVisibility(nftMode ? View.GONE : View.VISIBLE);
        if (nftMode) {
            // The line keeps the space below the badge that Available gave it.
            View divider = findViewById(R.id.divider);
            ViewGroup.MarginLayoutParams above = (ViewGroup.MarginLayoutParams) divider.getLayoutParams();
            above.topMargin = ((ViewGroup.MarginLayoutParams) availableView.getLayoutParams()).bottomMargin;
            divider.setLayoutParams(above);
        }
        // No fiat for a token, so no switch to it, nor a rate, and no room kept for the switch.
        findViewById(R.id.toggleImage).setVisibility(View.GONE);
        findViewById(R.id.conversionRate).setVisibility(View.GONE);
        View amountLine = findViewById(R.id.amountLine);
        ViewGroup.MarginLayoutParams line = (ViewGroup.MarginLayoutParams) amountLine.getLayoutParams();
        line.setMarginStart(0);
        line.setMarginEnd(0);
        amountLine.setLayoutParams(line);
        // The token's unit after the amount, where the BCH screen has BCH.
        TextView unitLabel = findViewById(R.id.unitLabel);
        unitLabel.setText(unit);

        amountInput = findViewById(R.id.amountInput);
        amountError = findViewById(R.id.amountError);
        amountInput.addTextChangedListener(new Edited() {
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                showAmountProblem();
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
                // A payment link pasted in, with what it asks for, fills in the form, in place of
                // the field's text. One typed is an address as it's typed.
                String text = s.toString().trim();
                if (count > 1 && PaymentLink.hasParameters(text)) {
                    address.post(() -> {
                        if (text.equals(text(address))) {
                            address.setText("");
                            fillAddress(text);
                        }
                    });
                    return;
                }
                // What was said of the address before goes, and Send waits for the wallet's check.
                addressOk = false;
                addressLayout.setError(null);
                // What a link asked for goes with its address only.
                if (linkAddress != null && !text.equals(linkAddress)) {
                    clearLink();
                }
                checkAddress(false);
                updateSendable();
            }
        });
        // An address typed in that isn't one is told of once the field is left.
        address.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                checkAddress(true);
            }
        });
        memo = findViewById(R.id.memoInput);

        TextView feeText = findViewById(R.id.feeText);
        feeText.setText(getResources().getQuantityString(R.plurals.network_fee_sat_per_byte, satPerByte, satPerByte));

        sendButton = findViewById(R.id.sendBtn);
        sendProgress = findViewById(R.id.sendProgress);
        sendButton.setOnClickListener(v -> send());

        if (savedInstanceState != null) {
            linkAddress = savedInstanceState.getString(STATE_LINK_ADDRESS);
            linkSatoshis = savedInstanceState.getLong(STATE_LINK_SATOSHIS);
            linkLabel = savedInstanceState.getString(STATE_LINK_LABEL);
            // A link still waiting for the NFTs is filled in once they're known.
            waitingLink = savedInstanceState.getString(STATE_WAITING_LINK);
            showLinkBch();
        }
        askAvailable();
        String link = intent.getStringExtra(EXTRA_LINK);
        if (savedInstanceState == null && link != null) {
            fillAddress(link);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_LINK_ADDRESS, linkAddress);
        outState.putLong(STATE_LINK_SATOSHIS, linkSatoshis);
        outState.putString(STATE_LINK_LABEL, linkLabel);
        outState.putString(STATE_WAITING_LINK, waitingLink);
    }

    @Override
    protected void onStart() {
        super.onStart();
        WalletStarter.restartIfGone(this);
    }

    // fillAddress fills in a scanned or pasted address, or the form from a payment link for this
    // token, and checks the address.
    private void fillAddress(String text) {
        if (PaymentLink.isLink(text)) {
            PaymentLinks.Read read = PaymentLinks.read(sendLayout, text, network, true);
            if (read.refused) {
                return;
            }
            if (read.link != null) {
                if (fillLink(read.link, text)) {
                    checkAddress(true);
                }
                return;
            }
        }
        address.setText(text);
        checkAddress(true);
    }

    // fillLink fills in the form from a payment link: its address, message as the memo and
    // payee's name, and for one for this token, the amount it asks for and the BCH it asks to go
    // with the tokens. A link that this screen can't pay as it asks fills in nothing, and says
    // why, as linkRefusal does. On a screen for NFTs, any link waits for them to load.
    private boolean fillLink(PaymentLink link, String text) {
        // On a screen for NFTs, any link waits for them, as what it can pay depends on them.
        if (nftMode && sending == null) {
            waitingLink = text;
            return false;
        }
        int refused = linkRefusal(link, category, nftMode, sending);
        if (refused != 0) {
            addressLayout.setError(getString(refused));
            return false;
        }
        clearLink();
        if (!nftMode && link.fungible != null && link.fungible > 0) {
            maxButton.setChecked(false);
            amountInput.setText(TokenAmounts.plain(link.fungible, decimals));
        }
        if (link.message != null) {
            memo.setText(link.message);
        }
        linkSatoshis = linkSatoshis(link);
        linkLabel = link.label;
        linkAddress = link.fullAddress();
        showLinkBch();
        address.setText(link.fullAddress());
        return true;
    }

    /**
     * linkRefusal returns why a send of category can't pay link as it asks, as a string's ID, or
     * 0 if it can: a link for BCH, with an amount or a payment request, which a send of tokens
     * would leave unpaid; one for another token, for an amount and an NFT together, for an NFT
     * where the screen sends an amount, for an amount where it sends NFTs, or for an NFT other
     * than the one it sends, or not yet known. nfts says whether the screen sends NFTs, those of
     * sending, or null until they're known.
     */
    static int linkRefusal(PaymentLink link, String category, boolean nfts, List<TokenNft> sending) {
        if (link.category == null && (link.satoshis != null || link.r != null)) {
            return R.string.payment_link_asks_bch;
        } else if (link.category != null && !link.category.equals(category)) {
            return R.string.payment_link_other_token;
        } else if (link.fungible != null && link.commitment != null) {
            return R.string.payment_link_amount_and_nft;
        } else if (!nfts && link.commitment != null) {
            return R.string.payment_link_asks_nft;
        } else if (nfts && link.fungible != null) {
            return R.string.payment_link_asks_amount;
        } else if (nfts && link.commitment != null && (sending == null
                || !(sending.size() == 1 && sending.get(0).commitment.equals(link.commitment)))) {
            return R.string.payment_link_other_nft;
        }
        return 0;
    }

    /**
     * linkSatoshis returns the BCH a payment link asks to go with the tokens, or 0 for the floor
     * at or below it, as the wallet's own floor, which can be more for a large NFT, is then the
     * most it asks.
     */
    static long linkSatoshis(PaymentLink link) {
        return link.satoshis != null && link.satoshis > TokenBalance.FLOOR ? link.satoshis : 0;
    }

    /** Call is the wallet call that builds a send. */
    enum Call {
        /** An amount, with the BCH a link asks for. */
        CREATE_AMOUNT,
        /** One NFT, with the BCH a link asks for. */
        CREATE_NFT,
        /** Max: as much of the amount as fits in one transaction. */
        SWEEP_AMOUNT,
        /** The NFTs named, as many as fit. */
        SWEEP_NFTS,
    }

    /**
     * plan returns the call that builds a send of the amount, with max for all of it, or of
     * named NFTs, with the BCH a link asks for, or null where none can: that BCH goes on the
     * output of an amount, or of one NFT, which Max and a sweep of several don't have.
     */
    static Call plan(boolean max, boolean nfts, int named, long satoshis) {
        if (nfts) {
            if (named == 1 && satoshis > 0) {
                return Call.CREATE_NFT;
            }
            return satoshis > 0 ? null : Call.SWEEP_NFTS;
        }
        if (max) {
            return satoshis > 0 ? null : Call.SWEEP_AMOUNT;
        }
        return Call.CREATE_AMOUNT;
    }

    // clearLink forgets what a payment link asked for beyond the form's fields.
    private void clearLink() {
        linkSatoshis = 0;
        linkLabel = null;
        linkAddress = null;
        showLinkBch();
    }

    // showLinkBch says, under the amount, the BCH that a payment link asks to go with the tokens,
    // when it's more than the floor.
    private void showLinkBch() {
        TextView line = findViewById(R.id.linkBch);
        line.setText(getString(R.string.token_link_bch, new Amount(linkSatoshis).exact()));
        line.setVisibility(linkSatoshis > 0 ? View.VISIBLE : View.GONE);
        updateSendable();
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
                    showAmountProblem();
                }
                // What the wallet couldn't check before it ran.
                checkAddress(false);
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
            waitingLink = null;
            return;
        }
        showFitting(sending);
        // A payment link that waited, checked against the NFTs this screen sends, now they're
        // known.
        if (waitingLink != null) {
            String link = waitingLink;
            waitingLink = null;
            fillAddress(link);
            return;
        }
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
        String said = TokenTexts.capabilities(this, nfts);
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

    // updateSendable has Send on only for a send that can be made: of something the wallet
    // holds, to an address it checked, of an amount it holds, with a link's BCH where it can go,
    // and not while one is being built, which its spinner shows.
    private void updateSendable() {
        Long amount = TokenAmounts.parse(text(amountInput), decimals);
        boolean amountOk = nftMode || max || (amount != null && amount > 0 && available != null && amount <= available);
        // The BCH a payment link asks for, which Max and several NFTs have no one output for, is
        // said of at once, and Send waits until it can go.
        boolean planOk = plan(max, nftMode, nftMode && sending != null ? sending.size() : 1, linkSatoshis) != null;
        if (!planOk) {
            error.setText(nftMode ? R.string.payment_link_bch_one_nft : R.string.payment_link_bch_max);
            error.setVisibility(View.VISIBLE);
        } else if (linkProblemShown) {
            error.setVisibility(View.GONE);
        }
        linkProblemShown = !planOk;
        sendButton.setEnabled(available != null && available > 0 && !preparing
                && error.getVisibility() != View.VISIBLE && addressOk && amountOk);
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
            showAmountError(R.string.exceeds_balance);
            return;
        }

        String to = text(address);
        String memoText = text(memo);
        long satoshis = linkSatoshis;
        boolean nfts = nftMode;
        // Those picked that the wallet holds, in their order, of which a sweep sends those that
        // fit.
        List<TokenNft> named = nftMode ? sending : null;
        Call call = plan(max, nfts, nfts ? named.size() : 0, satoshis);
        if (call == null) {
            showError(getString(nfts ? R.string.payment_link_bch_one_nft : R.string.payment_link_bch_max));
            return;
        }
        // A sweep sends what fits, so it's never too large.
        boolean all = max || nfts;
        String label = linkLabel;
        preparing = true;
        updateSendable();
        ListenableFuture<Intent> built = walletCalls.submit(() -> {
            int problem = AddressRules.problem(wallet.checkAddress(to), true);
            if (problem != 0) {
                throw new AddressRules.Refused(problem);
            }
            Api.CreateTransactionResponse tx;
            long left = 0;
            if (call == Call.CREATE_NFT) {
                tx = wallet.createNftTransaction(to, category, named.get(0), satoshis, satPerByte);
            } else if (call != Call.CREATE_AMOUNT) {
                Api.SweepTokensResponse sweep = call == Call.SWEEP_NFTS
                        ? wallet.sweepNfts(to, category, named, satPerByte)
                        : wallet.sweepFungible(to, category, satPerByte);
                left = nfts ? sweep.getLeftNfts() : sweep.getLeftFungible();
                tx = Api.CreateTransactionResponse.newBuilder()
                        .setSerializedTransaction(sweep.getSerializedTransaction())
                        .addAllInputValues(sweep.getInputValuesList())
                        .setFee(sweep.getFee())
                        .addAllOutputs(sweep.getOutputsList())
                        .build();
            } else {
                tx = wallet.createTokenTransaction(to, category, amount, satoshis, satPerByte);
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
            if (label != null && !label.isEmpty()) {
                confirm.putExtra("label", label);
            }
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
        if (t instanceof AddressRules.Refused) {
            addressLayout.setError(getString(((AddressRules.Refused) t).message));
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

    // showAmountProblem says under the amount what's wrong with it as it's typed: that it isn't
    // one, or is more than the wallet holds.
    private void showAmountProblem() {
        String text = text(amountInput);
        Long amount = TokenAmounts.parse(text, decimals);
        // A point alone is the start of an amount.
        if (nftMode || max || text.isEmpty() || text.equals(".") || text.equals(",")) {
            amountError.setVisibility(View.GONE);
        } else if (amount == null) {
            showAmountError(R.string.invalid_amount);
        } else if (available != null && amount > available) {
            showAmountError(R.string.exceeds_balance);
        } else {
            amountError.setVisibility(View.GONE);
        }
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
                int problem = AddressRules.problem(checked, true);
                addressOk = problem == 0;
                if (problem == 0) {
                    addressLayout.setError(null);
                    if (max || nftMode) {
                        askMax();
                    }
                } else if ((showInvalid && !text.isEmpty()) || problem != R.string.invalid_bitcoin_cash_address) {
                    addressLayout.setError(getString(problem));
                }
                updateSendable();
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
