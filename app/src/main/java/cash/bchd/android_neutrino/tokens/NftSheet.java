package cash.bchd.android_neutrino.tokens;

import android.content.Context;
import android.widget.TextView;

import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.List;

import cash.bchd.android_neutrino.R;
import cash.bchd.android_neutrino.wallet.TokenNft;

/**
 * NftSheet shows, from the bottom of the screen, the NFTs a send sends, as the collection's rows
 * show them, with their Minting or Mutable labels. It's only to see them: what's sent is picked on
 * the collection's page. Back or a swipe down closes it.
 */
public final class NftSheet {

    private NftSheet() {
    }

    public static void show(Context context, String category, List<TokenNft> nfts) {
        BottomSheetDialog sheet = new BottomSheetDialog(context);
        sheet.setContentView(R.layout.nft_sheet);
        TextView title = sheet.findViewById(R.id.nftSheetTitle);
        RecyclerView list = sheet.findViewById(R.id.nftSheetList);
        if (title == null || list == null) {
            return;
        }
        title.setText(context.getResources().getQuantityString(R.plurals.nfts_being_sent, nfts.size(), nfts.size()));
        list.setLayoutManager(new LinearLayoutManager(context));
        // With the application's context, as the collection's list has.
        list.addItemDecoration(new DividerItemDecoration(context.getApplicationContext(), DividerItemDecoration.VERTICAL));
        list.setItemAnimator(null);
        NftAdapter rows = new NftAdapter(context, category, null);
        rows.setNfts(nfts);
        list.setAdapter(rows);
        sheet.setOnDismissListener(d -> rows.stop());
        sheet.show();
    }
}
