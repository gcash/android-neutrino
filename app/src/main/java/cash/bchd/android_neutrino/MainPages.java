package cash.bchd.android_neutrino;

import android.os.Bundle;
import android.os.Parcelable;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.os.BundleCompat;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * MainPages makes the main screen's two pages, Activity and Tokens, which its tabs switch
 * between: each a list, which pull to refresh reads again. The pager doesn't keep its pages'
 * state for a recreated screen, so MainPages keeps where each list was scrolled to.
 */
final class MainPages extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    static final int ACTIVITY = 0;
    static final int TOKENS = 1;
    private static final int PAGES = 2;
    private static final String STATE_ROWS = "pageRows";

    private final RecyclerView.Adapter<?>[] lists;
    private final SwipeRefreshLayout.OnRefreshListener onRefresh;
    // Each page's list and pull to refresh, once the page is made.
    private final RecyclerView[] pageLists = new RecyclerView[PAGES];
    private final SwipeRefreshLayout[] refreshers = new SwipeRefreshLayout[PAGES];
    // Where the lists of a recreated screen were scrolled to, until its pages are made.
    private final List<SparseArray<Parcelable>> savedRows = new ArrayList<>();

    MainPages(RecyclerView.Adapter<?> activity, RecyclerView.Adapter<?> tokens,
              SwipeRefreshLayout.OnRefreshListener onRefresh, Bundle savedState) {
        lists = new RecyclerView.Adapter<?>[]{activity, tokens};
        this.onRefresh = onRefresh;
        for (int page = 0; page < PAGES; page++) {
            savedRows.add(savedState == null ? null
                    : BundleCompat.getSparseParcelableArray(savedState, STATE_ROWS + page, Parcelable.class));
            // As a token's lists, each keeps where it was scrolled to until it has rows to scroll.
            lists[page].setStateRestorationPolicy(
                    RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        }
    }

    void saveState(Bundle outState) {
        for (int page = 0; page < PAGES; page++) {
            SparseArray<Parcelable> state = savedRows.get(page);
            if (pageLists[page] != null) {
                state = new SparseArray<>();
                pageLists[page].saveHierarchyState(state);
            }
            if (state != null) {
                outState.putSparseParcelableArray(STATE_ROWS + page, state);
            }
        }
    }

    /**
     * rows returns the layout of a page's list, or null until the page is made.
     */
    LinearLayoutManager rows(int page) {
        return pageLists[page] == null ? null : (LinearLayoutManager) pageLists[page].getLayoutManager();
    }

    /**
     * stopRefreshing ends pull to refresh on both pages.
     */
    void stopRefreshing() {
        for (SwipeRefreshLayout refresher : refreshers) {
            if (refresher != null) {
                refresher.setRefreshing(false);
            }
        }
    }

    @Override
    public int getItemViewType(int position) {
        return position;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int page) {
        SwipeRefreshLayout refresher = (SwipeRefreshLayout) LayoutInflater.from(parent.getContext())
                .inflate(R.layout.main_page, parent, false);
        refresher.setOnRefreshListener(onRefresh);
        RecyclerView list = refresher.findViewById(R.id.pageList);
        list.setHasFixedSize(true);
        // Rows that come and go animate, while one that changes, as when its art arrives, just
        // updates, as a cross-fade flashes while scrolling.
        if (list.getItemAnimator() instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) list.getItemAnimator()).setSupportsChangeAnimations(false);
        }
        // With the application's context, as the screen's list had before it had pages, whose
        // theme draws the dividers lighter than the screen's.
        list.addItemDecoration(new DividerItemDecoration(parent.getContext().getApplicationContext(),
                DividerItemDecoration.VERTICAL));
        list.setLayoutManager(new LinearLayoutManager(parent.getContext()));
        list.setAdapter(lists[page]);
        if (savedRows.get(page) != null) {
            list.restoreHierarchyState(savedRows.get(page));
        }
        pageLists[page] = list;
        refreshers[page] = refresher;
        return new RecyclerView.ViewHolder(refresher) {
        };
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
    }

    @Override
    public int getItemCount() {
        return PAGES;
    }
}
