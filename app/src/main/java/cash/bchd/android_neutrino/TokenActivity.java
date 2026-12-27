package cash.bchd.android_neutrino;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.view.ActionMode;
import androidx.appcompat.widget.Toolbar;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.FutureCallback;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import cash.bchd.android_neutrino.tokens.TokenIcons;
import cash.bchd.android_neutrino.tokens.TokenLabels;
import cash.bchd.android_neutrino.tokens.NftAdapter;
import cash.bchd.android_neutrino.tokens.NftPicks;
import cash.bchd.android_neutrino.wallet.Amount;
import cash.bchd.android_neutrino.wallet.Network;
import cash.bchd.android_neutrino.wallet.TokenBalance;
import cash.bchd.android_neutrino.wallet.TokenMeta;
import cash.bchd.android_neutrino.wallet.TokenNft;
import cash.bchd.android_neutrino.wallet.TransactionData;
import cash.bchd.android_neutrino.wallet.TransactionList;
import cash.bchd.android_neutrino.wallet.Wallet;
import cash.bchd.android_neutrino.wallet.WalletEventListener;
import walletrpc.Api;

/**
 * TokenActivity shows a token the wallet holds, under a header like the main screen's: its
 * identicon, how much the wallet holds of it, the BCH that its outputs carry above the floor, and
 * its token ID, which a tap copies. Below are the transactions that changed it, and for a
 * collection, or a token held both as a fungible amount and as NFTs, its NFTs on a tab before
 * them. Send, at the foot of the header, sends the fungible amount, or the NFTs picked, which a
 * long press or Select in its menu starts. Its menu also copies the token ID, and hides the
 * token from the main screen.
 * While it's in front, it takes the wallet's notifications, which the main screen takes back when
 * it comes back.
 */
public class TokenActivity extends AppCompatActivity {

    static final String EXTRA_CATEGORY = "category";
    // Whether the screen shows the token's NFTs, rather than its history.
    static final String EXTRA_COLLECTION = "collection";
    // A payment link for the token, which the screen opens its send screen with as it opens, so
    // that Back from that goes to it, or, for a collection, sends the NFTs picked to.
    static final String EXTRA_SEND_LINK = "sendLink";
    // The kind the screen became, which a screen made anew keeps, whatever the wallet last saved.
    private static final String EXTRA_KIND = "kind";

    private String category;

    // What a screen shows of the token: its fungible amount, a collection's NFTs, or, for a token
    // held both ways, its amount with its NFTs on a tab, as a collection's are.
    private enum Kind {
        FUNGIBLE,
        NFTS,
        BOTH
    }

    // What the wallet held of the token as the screen opened; the screen becomes another kind's
    // when that changes.
    private Kind kind;
    private Settings settings;
    private Network network;
    private CoordinatorLayout layout;
    private TokenHistoryAdapter history;
    private NftAdapter nfts;
    // The screen's pages, a collection's NFTs and the token's Activity, and which is Activity.
    private TokenPages pages;
    private int activityPage;
    private ViewPager2 pager;
    // What the wallet holds of the token, as last shown, of which the NFTs picked are sent.
    private TokenBalance held;
    // NFTs of a collection being picked to send: those picked, and the bar over the toolbar
    // while they're picked, or null.
    private final NftPicks picks = new NftPicks();
    private ActionMode picking;
    // The send screen, after whose payment the picking is over, and with none of the token left,
    // the main screen's tokens are next.
    private final ActivityResultLauncher<Intent> sendScreen =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    sent = true;
                    // A link is paid once, also by the screen made anew.
                    sendLink = null;
                    getIntent().removeExtra(EXTRA_SEND_LINK);
                    if (picking != null) {
                        picking.finish();
                    }
                }
            });
    // Whether a payment was sent from the screen, kept with it when it's made anew.
    private boolean sent;
    private static final String STATE_SENT = "sent";
    // An NFT's screen, which says when the NFT was sent from it, as this one's send screen does.
    private final ActivityResultLauncher<Intent> nftScreen =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    sent = true;
                }
            });
    private static final String STATE_PICKED = "picked";
    // The payment link the screen opened with, which the NFTs picked on a collection's go to.
    private String sendLink;
    // Those of the transactions the main screen saved that changed the token, as they keep the
    // fiat values and memos that the wallet doesn't have, with what the wallet told since, or null
    // until the screen has them.
    private List<TokenHistoryAdapter.Change> changes;
    private int blockHeight;
    private TransactionDetailsPopup detailsPopup;
    private final WalletEventListener listener = new Listener(this);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final ExecutorService STORE_READER = Executors.newSingleThreadExecutor();
    // Whether the user asked for the token's metadata on this screen.
    private boolean fetched;
    // Until when the screen keeps asking for what Fetch metadata finds, as an uptime.
    private long fetchedUntil;
    // Whether to ask for a collection's NFT types though the screen has some, as a fetch is over,
    // which can have read a registry with others.
    private boolean typesAgain;
    // Whether the collection's NFTs can show, as they sort by the names the wallet says, and
    // shouldn't jump to their places once it has.
    private boolean nftsReady;
    // The wallet's tokens as last told, which saved ones can be behind of.
    private List<TokenBalance> tokens;
    // The labels and images drawn, to tell when another screen learned more.
    private long drawnLabels;
    private long drawnIcons = TokenIcons.version();
    private final Runnable askAgain = this::askWallet;
    // The wallet stops while the app is away, and takes a moment when it comes back to this screen.
    private final Runnable walletReady = () -> runOnUiThread(() -> {
        if (getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) {
            attach();
            askWallet();
        }
    });
    private static final long ASK_INTERVAL_MS = 5_000;
    // How long the screen keeps asking after Fetch metadata, as the registry is read after the
    // wallet answers it, and can take a while to download.
    static final long FETCH_WAIT_MS = 120_000;

    /**
     * open opens the screen of a token on the Tokens page: its only NFT's for a category held as
     * one NFT alone, and the token's own otherwise, a collection's for one held only as NFTs.
     */
    static void open(Context context, TokenBalance token) {
        if (token.amount == 0 && token.nfts > 0 && token.collection.size() == 1) {
            NftActivity.open(context, token.category, token.collection.get(0));
            return;
        }
        context.startActivity(pageIntent(context, token));
    }

    /**
     * pageIntent returns the intent that opens the token's screen, a collection's for one held
     * only as NFTs.
     */
    static Intent pageIntent(Context context, TokenBalance token) {
        Intent intent = new Intent(context, TokenActivity.class);
        intent.putExtra(EXTRA_CATEGORY, token.category);
        intent.putExtra(EXTRA_COLLECTION, token.amount == 0 && token.nfts > 0);
        return intent;
    }

    /**
     * hide hides the token from the main screen, and goes back to it, closing the token's screens
     * on the way.
     */
    static void hide(Activity screen, Settings settings, String category) {
        settings.hideToken(category);
        Intent intent = new Intent(screen, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_HIDDEN_TOKEN, category);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        screen.startActivity(intent);
        screen.finish();
    }

    /**
     * copyTokenId copies the token ID, and says so on the screen's layout.
     */
    static void copyTokenId(Activity screen, View layout, String category) {
        ClipboardManager clipboard = (ClipboardManager) screen.getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(screen.getString(R.string.source_text), category));
            Snackbar.make(layout, R.string.token_id_copied, Snackbar.LENGTH_LONG).show();
        }
    }

    /**
     * showTokenId shows a token ID on two lines of the same length, as it has 64 digits, and
     * copies it when tapped.
     */
    static void showTokenId(Activity screen, TextView view, View layout, String category) {
        view.setText(category.length() == 64
                ? screen.getString(R.string.token_id_lines, category.substring(0, 32), category.substring(32)) : category);
        view.setOnClickListener(v -> copyTokenId(screen, layout, category));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sent = savedInstanceState != null && savedInstanceState.getBoolean(STATE_SENT);
        setContentView(R.layout.activity_token);
        SystemBars.apply(this);
        category = getIntent().getStringExtra(EXTRA_CATEGORY);
        boolean collection = getIntent().getBooleanExtra(EXTRA_COLLECTION, false);
        settings = Settings.get(this);
        // As the screen became, or else as the wallet last held the token.
        String became = getIntent().getStringExtra(EXTRA_KIND);
        TokenBalance known = TokenBalance.find(settings.getLastTokens(), category);
        kind = became != null ? Kind.valueOf(became) : collection ? Kind.NFTS
                : known != null && known.amount > 0 && known.nfts > 0 ? Kind.BOTH : Kind.FUNGIBLE;
        network = settings.getNetwork();
        Networks.showBadge(this, network);
        layout = findViewById(R.id.tokenLayout);

        Toolbar toolbar = findViewById(R.id.tokenToolbar);
        setSupportActionBar(toolbar);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayShowTitleEnabled(false);
            actionBar.setDisplayHomeAsUpEnabled(true);
        }

        tokens = settings.getLastTokens();
        showIcon();
        showTokenId(this, findViewById(R.id.tokenId), layout, category);
        DescriptionToggle.attach(findViewById(R.id.tokenDescription), true);

        // A token's transactions, and a collection's NFTs before them, on pages that tabs switch
        // between, as the main screen's, opening on the NFTs.
        history = new TokenHistoryAdapter(this, tx ->
                detailsPopup = TransactionDetailsPopup.show(this, layout, tx, blockHeight, network));
        // As the main screen's lists, rows that change just update.
        Consumer<RecyclerView> historyRows = list -> {
            if (list.getItemAnimator() instanceof SimpleItemAnimator) {
                ((SimpleItemAnimator) list.getItemAnimator()).setSupportsChangeAnimations(false);
            }
        };
        List<RecyclerView.Adapter<?>> lists = new ArrayList<>();
        List<Consumer<RecyclerView>> setUps = new ArrayList<>();
        if (kind != Kind.FUNGIBLE) {
            // A tap opens an NFT, or while NFTs are being picked, picks it or unpicks it, and a
            // long press starts picking them.
            nfts = new NftAdapter(this, category, nft -> {
                if (picking != null) {
                    toggle(nft);
                } else {
                    nftScreen.launch(NftActivity.intent(this, category, nft));
                }
            });
            nfts.setOnLongClick(nft -> {
                if (picking == null) {
                    startPicking();
                    toggle(nft);
                }
            });
            nftsReady = TokenLabels.hasNftTypes(category);
            lists.add(nfts);
            setUps.add(list -> list.setItemAnimator(null));
        }
        activityPage = lists.size();
        lists.add(history);
        setUps.add(historyRows);
        pages = new TokenPages(lists, setUps, savedInstanceState);
        pager = findViewById(R.id.tokenPages);
        pager.setAdapter(pages);
        if (kind != Kind.FUNGIBLE) {
            TabLayout tabs = findViewById(R.id.tokenTabs);
            new TabLayoutMediator(tabs, pager, (tab, position) ->
                    tab.setText(position == activityPage ? R.string.tab_activity : R.string.tab_nfts)).attach();
            tabs.setVisibility(View.VISIBLE);
            // The tabs take the bottom of the header, as the main screen's do.
            View header = findViewById(R.id.tokenHeader);
            header.setPaddingRelative(header.getPaddingStart(), header.getPaddingTop(), header.getPaddingEnd(), 0);
        }
        blockHeight = settings.getLastBlockHeight();
        // Until the rows are ready, as finding them takes a while in a long history.
        pages.setLoading(activityPage, true);
        readTransactions();
        findViewById(R.id.tokenSend).setOnClickListener(v -> send());
        showToken(tokens);
        askWallet();
        sendLink = getIntent().getStringExtra(EXTRA_SEND_LINK);
        if (kind != Kind.FUNGIBLE && savedInstanceState != null && savedInstanceState.getStringArrayList(STATE_PICKED) != null) {
            picks.restore(savedInstanceState.getStringArrayList(STATE_PICKED));
            startPicking();
        } else if (savedInstanceState == null && sendLink != null) {
            if (kind == Kind.NFTS) {
                // A link that names no NFT, for a collection: the NFTs to send are picked.
                startPicking();
                Snackbar snackbar = Snackbar.make(layout, R.string.payment_link_pick_nfts, Snackbar.LENGTH_LONG);
                snackbar.setTextMaxLines(5);
                snackbar.show();
            } else {
                sendScreen.launch(TokenSendActivity.fungible(this, category, settings.getFeePerByte())
                        .putExtra(TokenSendActivity.EXTRA_LINK, sendLink));
            }
        }
    }

    // send opens the send screen for the NFTs picked, while there are some, or else for the
    // fungible amount. The NFTs are those of the wallet's that are picked, in the order of their
    // rows, so that picks restored before the rows are back still name them, and none is never
    // taken for all.
    private void send() {
        if (picking != null && picks.size() > 0) {
            List<TokenNft> picked = held != null ? picks.inOrder(nfts.nfts(), held.collection)
                    : Collections.emptyList();
            if (!picked.isEmpty()) {
                Intent sendNfts = TokenSendActivity.nfts(this, category, picked, settings.getFeePerByte());
                // Only a collection's link, which started the picking, goes to the NFTs picked; a
                // token held both ways opened its send screen for the amount with it.
                if (sendLink != null && kind == Kind.NFTS) {
                    sendNfts.putExtra(TokenSendActivity.EXTRA_LINK, sendLink);
                }
                sendScreen.launch(sendNfts);
            }
        } else if (picking == null && kind != Kind.NFTS && held != null && held.amount > 0) {
            sendScreen.launch(TokenSendActivity.fungible(this, category, settings.getFeePerByte()));
        }
    }

    // startPicking starts picking NFTs to send: the bar over the toolbar says how many are
    // picked, with Select all until all are, the tabs stay on the NFTs, and the rows show checks.
    private void startPicking() {
        picking = startSupportActionMode(new ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                mode.getMenuInflater().inflate(R.menu.nft_selection, menu);
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                MenuItem selectAll = menu.findItem(R.id.selectAll);
                boolean show = held == null || picks.size() < held.collection.size();
                if (selectAll.isVisible() == show) {
                    return false;
                }
                selectAll.setVisible(show);
                return true;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (item.getItemId() == R.id.selectAll && held != null) {
                    picks.pickAll(held.collection);
                    showPicks();
                    return true;
                }
                return false;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
                // X, Back, or the last unpicked: the picking is over.
                picking = null;
                picks.restore(Collections.emptyList());
                holdTabs(false);
                nfts.setPicked(null);
                updateSend();
            }
        });
        pager.setCurrentItem(0, false);
        holdTabs(true);
        showPicks();
    }

    // toggle picks an NFT, or unpicks it, which ends the picking if it was the last.
    private void toggle(TokenNft nft) {
        if (picks.toggle(nft)) {
            picking.finish();
            return;
        }
        showPicks();
    }

    // showPicks shows how many NFTs are picked, checks their rows, shows Select all while some
    // aren't, and has Send send them.
    private void showPicks() {
        if (picking == null) {
            return;
        }
        picking.setTitle(getResources().getQuantityString(R.plurals.nfts_selected, picks.size(), picks.size()));
        // Picked to pay a payment link, which the bar says while they're picked.
        picking.setSubtitle(sendLink != null && kind == Kind.NFTS ? getString(R.string.picking_for_link) : null);
        picking.invalidate();
        nfts.setPicked(picks.keys());
        updateSend();
    }

    // holdTabs keeps the pager on the NFTs while they're picked, and lets it go after.
    private void holdTabs(boolean hold) {
        pager.setUserInputEnabled(!hold);
        TabLayout tabs = findViewById(R.id.tokenTabs);
        for (int i = 0; i < tabs.getTabCount(); i++) {
            TabLayout.Tab tab = tabs.getTabAt(i);
            if (tab != null) {
                tab.view.setClickable(!hold);
            }
        }
    }

    // updateSend shows the header's one button: Send and how many, for the NFTs picked, while
    // there are some; none while NFTs are being picked but none are, as a tap then can't mean
    // the fungible amount; or else Send, for the fungible amount, while the wallet holds some.
    private void updateSend() {
        Button send = findViewById(R.id.tokenSend);
        if (held != null && picking != null && picks.size() > 0) {
            send.setText(getString(R.string.send_n, picks.size()));
            send.setVisibility(View.VISIBLE);
        } else if (held != null && picking == null && kind != Kind.NFTS && held.amount > 0) {
            send.setText(R.string.send);
            send.setVisibility(View.VISIBLE);
        } else {
            send.setVisibility(View.GONE);
        }
    }

    // readTransactions shows those of the transactions the main screen saved that changed the
    // token, read and found off the main thread, as a wallet with many takes a while to, unless the
    // wallet told newer ones meanwhile.
    private void readTransactions() {
        Context app = getApplicationContext();
        Network network = this.network;
        String category = this.category;
        WeakReference<TokenActivity> ref = new WeakReference<>(this);
        STORE_READER.execute(() -> {
            List<TransactionData> saved = new TransactionStore(app, network).getData();
            Collections.sort(saved, Collections.reverseOrder());
            List<TokenHistoryAdapter.Change> found = TokenHistoryAdapter.changes(saved, category);
            TokenActivity screen = ref.get();
            if (screen == null) {
                return;
            }
            screen.runOnUiThread(() -> {
                if (screen.isDestroyed() || screen.changes != null) {
                    return;
                }
                screen.showChanges(found);
            });
        });
    }

    // showChanges shows the token's changes, in place of the spinner.
    private void showChanges(List<TokenHistoryAdapter.Change> found) {
        // As the main screen's list, it scrolls to show a transaction added at the top when it
        // showed the newest before, and stays put otherwise.
        LinearLayoutManager rows = pages.rows(activityPage);
        boolean scroll = rows != null && rows.findFirstVisibleItemPosition() == 0
                && changes != null && TokenHistoryAdapter.newTop(changes, found);
        changes = found;
        history.setChanges(found, blockHeight);
        if (scroll) {
            rows.scrollToPosition(0);
        }
        pages.setLoading(activityPage, false);
    }

    // showIcon shows the token's icon, which is its identicon until one is loaded.
    private void showIcon() {
        TokenIcons.configure(settings.getTokenImages(), settings.getLoadedIcons());
        ImageView icon = findViewById(R.id.tokenIcon);
        TokenIcons.showIcon(icon, category, getResources().getDimensionPixelSize(R.dimen.token_screen_icon));
    }

    // askWallet shows what the wallet can say of the token now. A collection's NFT types, which can
    // be large, are asked for only once it has metadata and the screen doesn't have them, as when
    // the wallet first reads them, or reads another registry, or again once a fetch is over.
    private void askWallet() {
        Wallet wallet = Wallet.getInstance();
        if (wallet == null || !wallet.isRunning()) {
            showLabels();
            showNftsAnyway();
            return;
        }
        TokenMeta known = TokenLabels.get(category);
        boolean types = nfts != null && known != null && known.hasMetadata
                && (typesAgain || !TokenLabels.hasNftTypes(category));
        typesAgain = false;
        Futures.addCallback(wallet.tokenMetadataAsync(Collections.singletonList(category), types),
                new FutureCallback<List<TokenMeta>>() {
                    @Override
                    public void onSuccess(List<TokenMeta> metadata) {
                        boolean changed = TokenLabels.update(metadata, types);
                        // The types, now that there's metadata to have them with.
                        boolean typesNow = !types && nfts != null && !metadata.isEmpty()
                                && metadata.get(0).hasMetadata && !TokenLabels.hasNftTypes(category);
                        if (typesNow) {
                            runOnUiThread(() -> {
                                if (!isDestroyed()) {
                                    askWallet();
                                }
                            });
                            return;
                        }
                        runOnUiThread(() -> {
                            if (isDestroyed()) {
                                return;
                            }
                            showLabels();
                            nftsReady = true;
                            showToken(tokens);
                            redrawLabels();
                            if (nfts != null) {
                                nfts.labelsChanged();
                            }
                            if (fetchOver(fetchedUntil, SystemClock.elapsedRealtime(), changed && readOver(category))) {
                                fetchedUntil = 0;
                                if (nfts != null && readOver(category)) {
                                    typesAgain = true;
                                    handler.removeCallbacks(askAgain);
                                    askWallet();
                                    return;
                                }
                            }
                            boolean searching = !metadata.isEmpty()
                                    && metadata.get(0).status == TokenMeta.Status.SEARCHING
                                    && (metadata.get(0).loadsByItself || fetched);
                            if (searching || SystemClock.elapsedRealtime() < fetchedUntil) {
                                handler.removeCallbacks(askAgain);
                                handler.postDelayed(askAgain, ASK_INTERVAL_MS);
                            }
                        });
                    }

                    @Override
                    public void onFailure(Throwable t) {
                        t.printStackTrace();
                        runOnUiThread(TokenActivity.this::showNftsAnyway);
                    }
                }, MoreExecutors.directExecutor());
    }

    // showNftsAnyway shows the NFTs without waiting for names that aren't coming.
    private void showNftsAnyway() {
        if (!nftsReady) {
            nftsReady = true;
            showToken(tokens);
        }
    }

    // showLabels shows the token's name, how far to trust it, and its description, which are
    // only there once the wallet has them.  A look-alike shows its name, under its warning, but
    // not its symbol or description, which are made to mislead.
    private void showLabels() {
        TokenMeta token = TokenLabels.get(category);
        boolean has = token != null && token.hasMetadata;
        boolean lookAlike = has && token.lookAlike;
        TextView name = findViewById(R.id.tokenName);
        name.setText(!has ? "" : lookAlike ? token.name : token.name + " (" + token.symbol + ")");
        name.setVisibility(has ? View.VISIBLE : View.GONE);
        TextView description = findViewById(R.id.tokenDescription);
        boolean described = has && !lookAlike && !token.description.isEmpty();
        description.setText(described ? token.description : "");
        description.setVisibility(described ? View.VISIBLE : View.GONE);
        TextView badge = findViewById(R.id.tokenBadge);
        int text = TokenLabels.badge(category);
        badge.setVisibility(text == 0 ? View.GONE : View.VISIBLE);
        if (text != 0) {
            badge.setText(text);
        }
    }

    // loadIconOnceKnown loads a token's icon once the wallet has its metadata, asking it every few
    // seconds until then, or says why it can't once its registry read is over or it's taken too
    // long.
    private static void loadIconOnceKnown(Activity screen, Settings settings, View layout, String category,
                                          Runnable done, long until) {
        Wallet wallet = Wallet.getInstance();
        if (screen.isDestroyed() || wallet == null || !wallet.isRunning()) {
            return;
        }
        Futures.addCallback(wallet.tokenMetadataAsync(Collections.singletonList(category), false),
                new FutureCallback<List<TokenMeta>>() {
                    @Override
                    public void onSuccess(List<TokenMeta> metadata) {
                        TokenLabels.update(metadata);
                        screen.runOnUiThread(() -> next(screen, settings, layout, category, done, until));
                    }

                    @Override
                    public void onFailure(Throwable t) {
                        screen.runOnUiThread(() -> next(screen, settings, layout, category, done, until));
                    }
                }, MoreExecutors.directExecutor());
    }

    private static void next(Activity screen, Settings settings, View layout, String category, Runnable done,
                             long until) {
        if (screen.isDestroyed()) {
            return;
        }
        TokenMeta token = TokenLabels.get(category);
        if (token != null && token.hasMetadata) {
            loadIcon(screen, settings, layout, category, done);
        } else if (token != null && token.registryFailed || SystemClock.elapsedRealtime() >= until) {
            Snackbar.make(layout, R.string.token_no_icon, Snackbar.LENGTH_LONG).show();
        } else {
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> loadIconOnceKnown(screen, settings, layout, category, done, until), ASK_INTERVAL_MS);
        }
    }

    /**
     * fetchOver returns whether the screen is done asking for what Fetch metadata finds: the read
     * is over, or it's taken longer than the screen waits.
     */
    static boolean fetchOver(long fetchedUntil, long now, boolean readOver) {
        return fetchedUntil != 0 && (readOver || now >= fetchedUntil);
    }

    /**
     * readOver returns whether a registry read has said what it found, after a change of what's
     * known of the token: metadata, or that the registry couldn't be read.
     */
    static boolean readOver(String category) {
        TokenMeta token = TokenLabels.get(category);
        return token != null && (token.hasMetadata || token.registryFailed);
    }

    /**
     * fetchMetadata has the wallet find a token's metadata, or find it again.
     */
    static void fetchMetadata(Activity screen, View layout, String category, Runnable asked) {
        Wallet wallet = Wallet.getInstance();
        if (wallet == null || !wallet.isRunning()) {
            Snackbar.make(layout, R.string.wallet_not_running, Snackbar.LENGTH_LONG).show();
            return;
        }
        Futures.addCallback(wallet.refreshTokenMetadataAsync(category),
                new FutureCallback<Api.RefreshTokenMetadataResponse>() {
                    @Override
                    public void onSuccess(Api.RefreshTokenMetadataResponse reply) {
                        screen.runOnUiThread(() -> {
                            Snackbar.make(layout, R.string.fetching_token_metadata, Snackbar.LENGTH_LONG).show();
                            asked.run();
                        });
                    }

                    @Override
                    public void onFailure(Throwable t) {
                        // Every gateway being paused or out isn't the token's fault, and passes.
                        int message = Wallet.gatewaysBusy(t) ? R.string.gateways_busy
                                : R.string.fetch_token_metadata_failed;
                        screen.runOnUiThread(() -> Snackbar.make(layout, message, Snackbar.LENGTH_LONG).show());
                    }
                }, MoreExecutors.directExecutor());
    }

    /**
     * loadIcon loads a token's icon and tells done on the UI thread if it did. Only the user asks
     * for this, or the setting that shows all icons, as the icon's host sees who asks.
     */
    static void loadIcon(Activity screen, Settings settings, View layout, String category, Runnable done) {
        Wallet wallet = Wallet.getInstance();
        TokenMeta token = TokenLabels.get(category);
        if (wallet == null || !wallet.isRunning()) {
            Snackbar.make(layout, R.string.wallet_not_running, Snackbar.LENGTH_LONG).show();
            return;
        }
        // A look-alike's images are made to mislead, so none are loaded, its NFTs' art too.
        if (token != null && token.lookAlike) {
            Snackbar.make(layout, R.string.token_icon_look_alike, Snackbar.LENGTH_LONG).show();
            return;
        }
        // The icon is named by the metadata, so that's fetched first, and then the icon.
        if (token == null || !token.hasMetadata) {
            long until = SystemClock.elapsedRealtime() + FETCH_WAIT_MS;
            fetchMetadata(screen, layout, category,
                    () -> loadIconOnceKnown(screen, settings, layout, category, done, until));
            return;
        }
        // The NFTs' art counts as the token's images, whatever becomes of the icon.
        boolean art = token != null && hasNftArt(token);
        if (art) {
            settings.addLoadedIcon(category);
        }
        if (art && token.iconUri.isEmpty()) {
            Snackbar.make(layout, R.string.token_no_icon, Snackbar.LENGTH_LONG).show();
            done.run();
            return;
        }
        if (token == null || token.iconUri.isEmpty()) {
            Snackbar.make(layout, R.string.token_no_icon, Snackbar.LENGTH_LONG).show();
            return;
        }
        // A collection still has its NFTs' art, so its icon missing is no failure of what was asked.
        int failed = art ? R.string.token_icon_unavailable : R.string.token_icon_failed;
        Futures.addCallback(wallet.tokenIconAsync(token.iconUri, true), new FutureCallback<byte[]>() {
            @Override
            public void onSuccess(byte[] data) {
                boolean saved = false;
                try {
                    saved = TokenIcons.save(screen, category, data, token.iconUri);
                } catch (RuntimeException | OutOfMemoryError e) {
                    e.printStackTrace();
                }
                boolean kept = saved;
                screen.runOnUiThread(() -> {
                    if (kept) {
                        settings.addLoadedIcon(category);
                        done.run();
                    } else {
                        Snackbar.make(layout, failed, Snackbar.LENGTH_LONG).show();
                        if (art) {
                            done.run();
                        }
                    }
                });
            }

            @Override
            public void onFailure(Throwable t) {
                int message = Wallet.gatewaysBusy(t) ? R.string.gateways_busy : failed;
                screen.runOnUiThread(() -> {
                    Snackbar.make(layout, message, Snackbar.LENGTH_LONG).show();
                    if (art) {
                        done.run();
                    }
                });
            }
        }, MoreExecutors.directExecutor());
    }

    // hasNftArt returns whether the token's NFTs have art of their own.
    private static boolean hasNftArt(TokenMeta token) {
        for (TokenMeta.NftType type : token.nftTypes) {
            if (!type.iconUri.isEmpty() || !type.imageUri.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (picking != null) {
            outState.putStringArrayList(STATE_PICKED, new ArrayList<>(picks.keys()));
        }
        outState.putBoolean(STATE_SENT, sent);
        pages.saveState(outState);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Wallet.addReadyListener(walletReady);
        attach();
        // Another screen may have learned more of the token, or loaded its images.
        redrawLabels();
        if (TokenIcons.version() != drawnIcons) {
            drawnIcons = TokenIcons.version();
            showIcon();
            if (nfts != null) {
                nfts.iconsChanged();
            }
        }
    }

    // redrawLabels redraws the rows if the labels changed since they were drawn, on any screen.
    private void redrawLabels() {
        long version = TokenLabels.version();
        if (version != drawnLabels) {
            drawnLabels = version;
            showLabels();
            if (history != null) {
                history.notifyItemRangeChanged(0, history.getItemCount());
            }
        }
    }

    @Override
    protected void onStop() {
        Wallet.removeReadyListener(walletReady);
        super.onStop();
    }

    // attach has the wallet tell this screen what changes while it's in front, and tell it again
    // now what it may have missed. A wallet that's still loading does so once it's ready.
    private void attach() {
        WalletStarter.restartIfGone(this);
        Wallet wallet = Wallet.getInstance();
        if (wallet != null && wallet.isRunning()) {
            wallet.setMainListener(listener);
            new Thread(() -> {
                try {
                    wallet.refresh(listener);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }, "wallet-refresh").start();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (nfts != null) {
            nfts.stop();
        }
        if (detailsPopup != null) {
            detailsPopup.dismiss();
        }
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.token, menu);
        // Picking NFTs to send, where the screen lists them.
        menu.findItem(R.id.selectNfts).setVisible(kind != Kind.FUNGIBLE);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int itemId = item.getItemId();
        if (itemId == android.R.id.home) {
            finish();
            return true;
        } else if (itemId == R.id.selectNfts) {
            if (picking == null) {
                startPicking();
            }
            return true;
        } else if (itemId == R.id.copyTokenId) {
            copyTokenId(this, layout, category);
            return true;
        } else if (itemId == R.id.fetchTokenMetadata) {
            fetched = true;
            fetchMetadata(this, layout, category, () -> {
                fetchedUntil = SystemClock.elapsedRealtime() + FETCH_WAIT_MS;
                askWallet();
            });
            return true;
        } else if (itemId == R.id.loadTokenIcon) {
            loadIcon(this, settings, layout, category, () -> {
                showIcon();
                if (nfts != null) {
                    nfts.askedByUser();
                }
            });
            return true;
        } else if (itemId == R.id.hideToken) {
            hide(this, settings, category);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // showToken shows how much the wallet holds of the token, among the token balances: its
    // fungible amount, its NFTs, or both, on a line of their own, and the BCH that its outputs
    // carry above the floor, if any. The collection's screen lists its NFTs, and has the token's
    // Activity on a tab of its own, as does the screen of a token held both ways. A screen of one
    // kind becomes the other's when what the wallet holds changes. The wallet holds none of a
    // token it has sent away.
    private void showToken(List<TokenBalance> tokens) {
        TokenBalance found = TokenBalance.find(tokens, category);
        TokenBalance token = found != null ? found
                : new TokenBalance(category, 0, 0, 0, Collections.emptyList());
        // After a send that left none of the token, the main screen's tokens are next, once, as
        // the wallet can tell of the token again while the screen closes.
        if (isFinishing()) {
            return;
        }
        if (sent && token.amount == 0 && token.nfts == 0) {
            MainActivity.openTokens(this);
            return;
        }
        if (becomes(token)) {
            return;
        }
        TextView amount = findViewById(R.id.tokenAmount);
        TextView nftLine = findViewById(R.id.tokenNfts);
        TextView bch = findViewById(R.id.tokenBch);
        String nftText = getResources().getQuantityString(R.plurals.token_nfts, token.nfts, token.nfts);
        held = token;
        if (kind != Kind.FUNGIBLE) {
            if (nftsReady) {
                nfts.setNfts(token.collection);
            }
            // Those picked that were sent elsewhere drop out, and the picking ends with the last.
            if (picks.keepHeld(token.collection) && picking != null) {
                picking.finish();
            } else {
                showPicks();
            }
        }
        updateSend();
        switch (kind) {
            case NFTS:
                // The rows are the collection, so how many there are is a detail, on the line a
                // token's NFTs have under its amount, as far below the badge as the amount is.
                amount.setVisibility(View.GONE);
                ((ViewGroup.MarginLayoutParams) nftLine.getLayoutParams()).topMargin =
                        ((ViewGroup.MarginLayoutParams) amount.getLayoutParams()).topMargin;
                nftLine.setText(nftText);
                nftLine.setVisibility(View.VISIBLE);
                bch.setVisibility(View.GONE);
                return;
            case BOTH:
                // The NFTs are on their tab, so how many there are is a line under the amount.
                amount.setText(TokenLabels.amount(category, token.amount));
                nftLine.setText(nftText);
                nftLine.setVisibility(View.VISIBLE);
                break;
            default:
                amount.setText(TokenLabels.amount(category, token.amount));
                nftLine.setVisibility(View.GONE);
        }
        bch.setText(getString(R.string.token_bch_held, new Amount(token.satoshisAboveFloor).toString()));
        bch.setVisibility(token.satoshisAboveFloor > 0 ? View.VISIBLE : View.GONE);
    }

    // becomes reopens the screen as the one for what the wallet now holds of the token, if it's
    // another kind: a token's held both ways once it holds both, or a collection's or a fungible
    // token's once the other is gone. It returns whether it did. One the wallet holds none of
    // stays as it is.
    private boolean becomes(TokenBalance token) {
        if (token.amount == 0 && token.nfts == 0) {
            return false;
        }
        Kind now = token.amount == 0 ? Kind.NFTS : token.nfts == 0 ? Kind.FUNGIBLE : Kind.BOTH;
        if (now == kind) {
            return false;
        }
        getIntent().putExtra(EXTRA_COLLECTION, now == Kind.NFTS);
        getIntent().putExtra(EXTRA_KIND, now.name());
        recreate();
        return true;
    }

    // Listener updates the screen with what the wallet tells it, on the UI thread, while the
    // screen is there; the wallet keeps it only until the main screen takes its notifications
    // back.
    private static final class Listener extends WalletEventListener {
        private final WeakReference<TokenActivity> screen;

        Listener(TokenActivity screen) {
            this.screen = new WeakReference<>(screen);
        }

        private void update(Consumer<TokenActivity> change) {
            TokenActivity activity = screen.get();
            if (activity != null) {
                activity.runOnUiThread(() -> change.accept(activity));
            }
        }

        @Override
        public void onBlock(int blockHeight, String blockHash) {
            update(activity -> {
                activity.settings.setLastBlockHeight(blockHeight);
                activity.settings.setLastBlockHash(blockHash);
                activity.blockHeight = blockHeight;
                if (activity.history != null) {
                    activity.history.setBlockHeight(blockHeight);
                }
                if (activity.detailsPopup != null) {
                    activity.detailsPopup.setBlockHeight(blockHeight);
                }
            });
        }

        @Override
        public void onTokenBalances(List<TokenBalance> tokens) {
            // The main screen saves them while it listens, which it isn't now.
            TokenActivity saving = screen.get();
            if (saving != null) {
                saving.settings.setLastTokens(tokens);
            }
            update(activity -> {
                activity.tokens = tokens;
                activity.showToken(tokens);
                activity.askWallet();
            });
        }

        @Override
        public void onGetTransactions(List<TransactionData> txs) {
            TokenActivity screen = this.screen.get();
            if (screen == null) {
                return;
            }
            // The main screen saves them while it listens, which it isn't now, and an NFT's screen
            // reads them.
            List<TransactionData> saved = TransactionStore.merge(screen, screen.network, txs).getData();
            List<TokenHistoryAdapter.Change> found = TokenHistoryAdapter.changes(saved, screen.category);
            update(activity -> {
                if (activity.history != null) {
                    activity.showChanges(found);
                }
                if (activity.detailsPopup != null) {
                    activity.detailsPopup.follow(saved, activity.blockHeight);
                }
            });
        }
    }
}
