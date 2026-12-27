package cash.bchd.android_neutrino;

import android.os.Bundle;
import android.os.Parcelable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;

import androidx.annotation.NonNull;
import androidx.core.os.BundleCompat;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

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
    private final LinearLayoutManager[] rows;
    private final ProgressBar[] spinners;
    // Where the lists of a recreated screen were scrolled to, until its pages are made.
    private final Parcelable[] savedRows;

    TokenPages(List<RecyclerView.Adapter<?>> lists, List<Consumer<RecyclerView>> setUps, Bundle savedState) {
        this.lists = lists;
        this.setUps = setUps;
        int pages = lists.size();
        loading = new boolean[pages];
        rows = new LinearLayoutManager[pages];
        spinners = new ProgressBar[pages];
        savedRows = new Parcelable[pages];
        if (savedState != null) {
            for (int page = 0; page < pages; page++) {
                savedRows[page] = BundleCompat.getParcelable(savedState, STATE_ROWS + page, Parcelable.class);
            }
        }
    }

    void saveState(Bundle outState) {
        for (int page = 0; page < lists.size(); page++) {
            Parcelable state = rows[page] != null ? rows[page].onSaveInstanceState() : savedRows[page];
            if (state != null) {
                outState.putParcelable(STATE_ROWS + page, state);
            }
        }
    }

    /**
     * rows returns the layout of a page's list, or null until the page is made.
     */
    LinearLayoutManager rows(int page) {
        return rows[page];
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
        LinearLayoutManager layout = new LinearLayoutManager(parent.getContext());
        if (savedRows[page] != null) {
            layout.onRestoreInstanceState(savedRows[page]);
            savedRows[page] = null;
        }
        list.setLayoutManager(layout);
        setUps.get(page).accept(list);
        list.setAdapter(lists.get(page));
        rows[page] = layout;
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
