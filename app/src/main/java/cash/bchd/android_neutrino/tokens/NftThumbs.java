package cash.bchd.android_neutrino.tokens;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

import cash.bchd.android_neutrino.R;
import cash.bchd.android_neutrino.wallet.TokenNft;

/**
 * NftThumbs fills a row with the art of the NFTs being sent: at most SHOWN, then "+N" for the
 * rest, and "›", as a tap on the row lists them in full.
 */
public final class NftThumbs {

    public static final int SHOWN = 5;

    private final LinearLayout row;
    private final String category;
    private final int textColor;
    private final NftArt loader;
    private List<TokenNft> nfts = List.of();

    /**
     * NftThumbs fills row, its "+N" in textColor, and loads the art of the NFTs it shows, as
     * their rows do.
     */
    public NftThumbs(LinearLayout row, String category, int textColor) {
        this.row = row;
        this.category = category;
        this.textColor = textColor;
        loader = new NftArt(row.getContext(), (loadedCategory, commitment) -> show(nfts));
    }

    /**
     * shown returns how many of n NFTs a row shows the art of.
     */
    public static int shown(int n) {
        return Math.min(n, SHOWN);
    }

    /**
     * more returns how many of n NFTs a row's "+N" counts, or 0 for none.
     */
    public static int more(int n) {
        return n - shown(n);
    }

    /**
     * show fills the row with the art of the first of the NFTs, and "+N" for the rest.
     */
    public void show(List<TokenNft> nfts) {
        this.nfts = nfts;
        Context context = row.getContext();
        int size = context.getResources().getDimensionPixelSize(R.dimen.nft_thumb);
        int gap = context.getResources().getDimensionPixelSize(R.dimen.nft_thumb_gap);
        row.removeAllViews();
        row.setGravity(Gravity.CENTER);
        for (int i = 0; i < shown(nfts.size()); i++) {
            TokenNft nft = nfts.get(i);
            ImageView art = new ImageView(context);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
            params.setMarginEnd(gap);
            art.setLayoutParams(params);
            art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            TokenIcons.showNft(art, category, nft.commitment, size);
            loader.request(category, nft.commitment);
            row.addView(art);
        }
        int more = more(nfts.size());
        if (more > 0) {
            row.addView(label(context.getString(R.string.nfts_more, more), 16));
        }
        row.addView(label(context.getString(R.string.nfts_open), 20));
    }

    private TextView label(String text, int sp) {
        TextView label = new TextView(row.getContext());
        label.setText(text);
        label.setTextColor(textColor);
        label.setTextSize(sp);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMarginEnd(row.getContext().getResources().getDimensionPixelSize(R.dimen.nft_thumb_gap));
        label.setLayoutParams(params);
        return label;
    }

    /**
     * stop ends the loading of art, as the screen is going.
     */
    public void stop() {
        loader.stop();
    }
}
