package cash.bchd.android_neutrino;

import android.os.Bundle;
import android.os.Parcelable;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;

import androidx.annotation.NonNull;
import androidx.core.os.BundleCompat;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * TokenPages makes the pages of a token's screen, which its tabs switch between as the main
 * screen's do: each a list, with a spinner until its rows are found. The pager doesn't keep its
 * pages' state for a recreated screen, so TokenPages keeps where each list was scrolled to.
 */
final class TokenPages extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final String STATE_ROWS = "tokenPageRows";

    private final List<RecyclerView.Adapter<?>> lists;
    // What each page's list needs besides its adapter, as how its rows animate.
    private final List<Consumer<RecyclerView>> setUps;
    private final boolean[] loading;
    // Each page's list and spinner, once the page is made.
    private final RecyclerView[] pageLists;
    private final ProgressBar[] spinners;
    // Where the lists of a recreated screen were scrolled to, until its pages are made.
    private final List<SparseArray<Parcelable>> savedRows = new ArrayList<>();

    TokenPages(List<RecyclerView.Adapter<?>> lists, List<Consumer<RecyclerView>> setUps, Bundle savedState) {
        this.lists = lists;
        this.setUps = setUps;
        int pages = lists.size();
        loading = new boolean[pages];
        pageLists = new RecyclerView[pages];
        spinners = new ProgressBar[pages];
        for (int page = 0; page < pages; page++) {
            savedRows.add(savedState == null ? null
                    : BundleCompat.getSparseParcelableArray(savedState, STATE_ROWS + page, Parcelable.class));
            // A list keeps where it was scrolled to until it has rows to scroll, as they're found
            // after its page is made.
            lists.get(page).setStateRestorationPolicy(
                    RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        }
    }

    void saveState(Bundle outState) {
        for (int page = 0; page < lists.size(); page++) {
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
     * setLoading shows or hides a page's spinner, now or once the page is made.
     */
    void setLoading(int page, boolean on) {
        loading[page] = on;
        if (spinners[page] != null) {
            spinners[page].setVisibility(on ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    public int getItemViewType(int position) {
        return position;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int page) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.token_page, parent, false);
        RecyclerView list = view.findViewById(R.id.pageList);
        // With the application's context, as the main screen's lists have.
        list.addItemDecoration(new DividerItemDecoration(parent.getContext().getApplicationContext(),
                DividerItemDecoration.VERTICAL));
        list.setLayoutManager(new LinearLayoutManager(parent.getContext()));
        setUps.get(page).accept(list);
        list.setAdapter(lists.get(page));
        if (savedRows.get(page) != null) {
            list.restoreHierarchyState(savedRows.get(page));
        }
        pageLists[page] = list;
        spinners[page] = view.findViewById(R.id.pageLoading);
        spinners[page].setVisibility(loading[page] ? View.VISIBLE : View.GONE);
        return new RecyclerView.ViewHolder(view) {
        };
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
    }

    @Override
    public int getItemCount() {
        return lists.size();
    }
}
