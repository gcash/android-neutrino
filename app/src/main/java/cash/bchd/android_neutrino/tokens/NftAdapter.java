package cash.bchd.android_neutrino.tokens;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import cash.bchd.android_neutrino.R;
import cash.bchd.android_neutrino.wallet.TokenNft;

/**
 * NftAdapter lists the NFTs of a token's collection, a row for each: its art, its name or its
 * commitment, shortened when it's long, or None in grey when it has none, as its own screen
 * says, and what it can do, Minting or Mutable, which an immutable NFT shows nothing for. With
 * the token's images on, it loads the art of the rows that show.
 */
public final class NftAdapter extends RecyclerView.Adapter<NftAdapter.Row> {

    /**
     * OnClick is told of the NFT whose row was tapped.
     */
    public interface OnClick {
        void onClick(TokenNft nft);
    }

    private final Context context;
    private final OnClick onClick;
    private final String category;
    private final int iconSize;
    private final NftArt loader;
    private List<TokenNft> nfts = Collections.emptyList();
    // A long press, which starts picking NFTs, or null for none.
    private OnClick onLongClick;
    // The NFTs picked, by their outputs, while NFTs are being picked, or null.
    private Set<String> picked;

    public static final class Row extends RecyclerView.ViewHolder {
        final CheckBox check;
        final ImageView icon;
        final TextView commitment;
        // The commitment's own color, which None's grey is undone to when the row is reused.
        final ColorStateList commitmentColor;
        final TextView capability;

        Row(View v) {
            super(v);
            check = v.findViewById(R.id.nftCheck);
            icon = v.findViewById(R.id.nftIcon);
            commitment = v.findViewById(R.id.nftCommitment);
            commitmentColor = commitment.getTextColors();
            capability = v.findViewById(R.id.nftCapability);
        }
    }

    /**
     * NftAdapter lists category's NFTs, telling onClick of a row tapped, or, with no onClick, as
     * rows only to see.
     */
    public NftAdapter(Context context, String category, OnClick onClick) {
        this.category = category;
        this.context = context;
        this.onClick = onClick;
        loader = new NftArt(context, (loadedCategory, commitment) -> artLoaded(commitment));
        iconSize = context.getResources().getDimensionPixelSize(R.dimen.token_row_icon);
    }

    /**
     * nfts returns the NFTs, in the order of their rows.
     */
    public List<TokenNft> nfts() {
        return nfts;
    }

    /**
     * setOnLongClick has a long press on a row tell onLongClick of its NFT.
     */
    public void setOnLongClick(OnClick onLongClick) {
        this.onLongClick = onLongClick;
    }

    /**
     * setPicked shows which NFTs are picked, by outpoint, with a check on each row, or, for null,
     * no checks, as NFTs aren't being picked.
     */
    public void setPicked(Set<String> picked) {
        this.picked = picked;
        notifyItemRangeChanged(0, nfts.size());
    }

    /**
     * askedByUser has the art load as the user's, who asked for the token's images, and redraws
     * the rows.
     */
    public void askedByUser() {
        loader.forUser(category);
        iconsChanged();
    }

    /**
     * iconsChanged redraws the rows with the images that were loaded.
     */
    public void iconsChanged() {
        loader.retry();
        notifyItemRangeChanged(0, nfts.size());
    }

    /**
     * stop ends the loading of art, as the screen is going.
     */
    public void stop() {
        loader.stop();
    }

    private void artLoaded(String commitment) {
        for (int i = 0; i < nfts.size(); i++) {
            if (nfts.get(i).commitment.equals(commitment)) {
                notifyItemChanged(i);
            }
        }
    }

    /**
     * setNfts shows the NFTs, adding, removing, moving and redrawing only the rows that changed.
     */
    public void setNfts(List<TokenNft> unsorted) {
        List<TokenNft> nfts = new ArrayList<>(unsorted);
        nfts.sort(this::compareNames);
        List<TokenNft> shown = this.nfts;
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return shown.size();
            }

            @Override
            public int getNewListSize() {
                return nfts.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPosition, int newPosition) {
                TokenNft before = shown.get(oldPosition);
                TokenNft after = nfts.get(newPosition);
                return before.txid.equals(after.txid) && before.index == after.index;
            }

            @Override
            public boolean areContentsTheSame(int oldPosition, int newPosition) {
                return shown.get(oldPosition).equals(nfts.get(newPosition));
            }
        });
        this.nfts = nfts;
        diff.dispatchUpdatesTo(this);
    }

    /**
     * labelsChanged sorts and redraws the rows, as the wallet said more of the NFTs.
     */
    public void labelsChanged() {
        setNfts(nfts);
        notifyItemRangeChanged(0, nfts.size());
    }

    // compareNames puts the NFTs with names first, in the order of their names, and leaves the
    // rest as they came.
    private int compareNames(TokenNft a, TokenNft b) {
        String nameA = TokenLabels.nftName(category, a.commitment);
        String nameB = TokenLabels.nftName(category, b.commitment);
        if (nameA == null || nameB == null) {
            return Boolean.compare(nameA == null, nameB == null);
        }
        return compareNatural(nameA, nameB);
    }

    /**
     * compareNatural orders names as a person reads them, with a run of digits as its number, so
     * that Puffer #192 comes before Puffer #1144.
     */
    static int compareNatural(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            if (isDigit(a.charAt(i)) && isDigit(b.charAt(j))) {
                int endA = digitsEnd(a, i);
                int endB = digitsEnd(b, j);
                int order = new BigInteger(a.substring(i, endA)).compareTo(new BigInteger(b.substring(j, endB)));
                if (order != 0) {
                    return order;
                }
                i = endA;
                j = endB;
            } else {
                int order = Character.compare(Character.toLowerCase(a.charAt(i)), Character.toLowerCase(b.charAt(j)));
                if (order != 0) {
                    return order;
                }
                i++;
                j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int digitsEnd(String text, int start) {
        int end = start;
        while (end < text.length() && isDigit(text.charAt(end))) {
            end++;
        }
        return end;
    }

    @NonNull
    @Override
    public Row onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Row(LayoutInflater.from(parent.getContext()).inflate(R.layout.nft_row, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Row row, int position) {
        TokenNft nft = nfts.get(position);
        TokenIcons.showNft(row.icon, category, nft.commitment, iconSize);
        loader.request(category, nft.commitment);
        String name = TokenLabels.nftName(category, nft.commitment);
        row.commitment.setTextColor(row.commitmentColor);
        row.commitment.setContentDescription(null);
        if (name != null) {
            row.commitment.setTypeface(Typeface.DEFAULT);
            row.commitment.setText(name);
        } else if (nft.commitment.isEmpty()) {
            // None, in grey as it isn't a value, which TalkBack reads as no commitment.
            row.commitment.setTypeface(Typeface.DEFAULT);
            row.commitment.setText(R.string.nft_none);
            row.commitment.setTextColor(ContextCompat.getColor(context, R.color.grey));
            row.commitment.setContentDescription(context.getString(R.string.nft_no_commitment));
        } else {
            row.commitment.setTypeface(Typeface.MONOSPACE);
            row.commitment.setText(shortCommitment(nft.commitment));
        }
        switch (nft.capability) {
            case MINTING:
                row.capability.setText(R.string.nft_label_minting);
                break;
            case MUTABLE:
                row.capability.setText(R.string.nft_label_mutable);
                break;
            default:
                row.capability.setText(null);
        }
        boolean isPicked = picked != null && picked.contains(nft.outpoint());
        row.check.setVisibility(picked != null ? View.VISIBLE : View.GONE);
        row.check.setChecked(isPicked);
        // As the check is only to see, the row says whether it's picked, as TalkBack reads it,
        // and that a long press picks it.
        row.itemView.setSelected(isPicked);
        ViewCompat.setStateDescription(row.itemView, picked == null ? null
                : row.itemView.getContext().getString(isPicked ? R.string.nft_selected : R.string.nft_not_selected));
        String pickLabel = onLongClick != null && picked == null
                ? row.itemView.getContext().getString(R.string.select_nfts) : null;
        ViewCompat.replaceAccessibilityAction(row.itemView,
                AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK, pickLabel, null);
        // A list only to see, as a send's, has rows that do nothing when tapped.
        if (onClick != null) {
            row.itemView.setOnClickListener(v -> onClick.onClick(nft));
        } else {
            row.itemView.setOnClickListener(null);
            row.itemView.setClickable(false);
        }
        if (onLongClick != null) {
            row.itemView.setOnLongClickListener(v -> {
                onLongClick.onClick(nft);
                return true;
            });
        }
    }

    @Override
    public int getItemCount() {
        return nfts.size();
    }

    /**
     * shortCommitment leaves a commitment of up to 16 digits, 8 bytes, whole, which numbers a
     * collection's NFTs, and shortens a longer one to its first six and last four digits.
     */
    public static String shortCommitment(String commitment) {
        if (commitment.length() <= 16) {
            return commitment;
        }
        return commitment.substring(0, 6) + "…" + commitment.substring(commitment.length() - 4);
    }
}
